// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.rivulet.tv;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.*;
import static org.rivulet.tv.Catalog.*;

final class Server {
    private static final OkHttpClient DEFAULT=new OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false)
            .connectTimeout(10,TimeUnit.SECONDS).readTimeout(18,TimeUnit.SECONDS).build();
    final String base, token, tv, device, lan;
    final OkHttpClient http, network;
    Server(String base,String token,String tv,String device) {
        this(base,token,tv,device,"");
    }
    Server(String base,String token,String tv,String device,String lan) {
        this(base,token,tv,device,lan,DEFAULT);
    }
    Server(String base,String token,String tv,String device,String lan,OkHttpClient network) {
        this.base=base; this.token=token; this.tv=tv; this.device=device;
        this.network=network;
        this.lan=PlexDiscovery.localBinding(base,lan);
        if (this.lan.isEmpty()) http=network;
        else {
            // Connect to the LAN address from the same signed-in Plex resource.
            // Keep the original URL, SNI, certificate checks and hostname verifier.
            String host=URI.create(base).getHost();
            http=network.newBuilder().dns(name->host.equalsIgnoreCase(name)
                ? Collections.singletonList(InetAddress.getByName(this.lan))
                : Dns.SYSTEM.lookup(name)).build();
        }
    }
    static final class Status extends IOException {
        final int code;
        Status(int code) { super("HTTP "+code); this.code=code; }
    }
    byte[] request(String url,String credential,boolean post) throws IOException {
        return request(url,credential,post,http);
    }
    private byte[] request(String url,String credential,boolean post,OkHttpClient transport) throws IOException {
        if (!web(url)) throw new IOException("Έλεγξε τη διεύθυνση.");
        Request.Builder request=new Request.Builder().url(url);
        if (credential!=null) {
            request.header("Accept","application/json")
                .header("X-Plex-Product","Rivulet TV")
                .header("X-Plex-Platform","Android")
                .header("X-Plex-Client-Identifier",device)
                .header("X-Plex-Device-Name","Android TV");
            if (!credential.isEmpty()) request.header("X-Plex-Token",credential);
        }
        if (post) request.post(RequestBody.create(new byte[0],null));
        try (Response response=transport.newCall(request.build()).execute()) {
            if (!response.isSuccessful()) throw new Status(response.code());
            if (response.body()==null) throw new IOException("Empty response");
            try (InputStream input=response.body().byteStream(); ByteArrayOutputStream body=new ByteArrayOutputStream()) {
                byte[] buffer=new byte[16384];
                for (int n;(n=input.read(buffer))!=-1;) {
                    if (body.size()+n>16*1024*1024) throw new IOException("Η απόκριση είναι πολύ μεγάλη.");
                    body.write(buffer,0,n);
                }
                return body.toByteArray();
            }
        }
    }
    String identity() throws Exception {
        OkHttpClient probe=http.newBuilder().callTimeout(4,TimeUnit.SECONDS)
            .connectTimeout(2500,TimeUnit.MILLISECONDS).retryOnConnectionFailure(false).build();
        byte[] raw=request(base+"/identity","",false,probe);
        return new JSONObject(new String(raw,"UTF-8")).getJSONObject("MediaContainer").getString("machineIdentifier");
    }
    String read(String url,String credential,boolean post) throws IOException {
        return new String(request(url,credential,post),"UTF-8");
    }
    JSONObject pin(String id) throws Exception {
        return new JSONObject(read("https://plex.tv/api/v2/pins"+(id.isEmpty() ? "" : "/"+encode(id)),"",id.isEmpty()));
    }
    List<Item> servers(String account) throws Exception {
        String list=read("https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1&includeIPv6=1",account,false);
        return PlexDiscovery.parse(new JSONArray(list));
    }
    JSONObject get(String path) throws Exception {
        if (part(path).isEmpty()) throw new IOException();
        return new JSONObject(read(base+path,token,false)).getJSONObject("MediaContainer");
    }
    List<Row> home() throws Exception {
        List<Row> out=new ArrayList<>();
        if (!base.isEmpty()) {
            List<Item> sections=plex(get("/library/sections"),true);
            String[] paths={"/hubs/continueWatching","/library/recentlyAdded"};
            String[] names={"Συνέχισε την παρακολούθηση","Πρόσφατες προσθήκες"};
            for (int i=0;i<paths.length;i++) {
                try {
                    List<Item> items=plex(get(paths[i]+"?X-Plex-Container-Start=0&X-Plex-Container-Size=25"),false);
                    if (!items.isEmpty()) out.add(new Row(names[i],items));
                } catch (Exception ignored) { /* Older PMS may not offer both shelves. */ }
            }
            if (!sections.isEmpty()) out.add(new Row("Βιβλιοθήκες",sections));
        } else if (!tv.isEmpty()) return channels();
        return out;
    }
    List<Row> browse(Item parent) throws Exception {
        long start=parent.offset;
        String path=parent.path+(parent.path.contains("?")?"&":"?")+"X-Plex-Container-Start="+start+"&X-Plex-Container-Size=60";
        JSONObject data=get(path);
        List<Item> items=plex(data,false);
        List<Row> rows=new ArrayList<>();
        for (int i=0;i<items.size();i+=10)
            rows.add(new Row(parent.title+"   ·   "+(start+i+1)+"–"+(start+Math.min(i+10,items.size())),
                    items.subList(i,Math.min(i+10,items.size()))));
        JSONArray raw=data.optJSONArray("Metadata");
        if (raw!=null && raw.length()>0 && start+raw.length()<data.optLong("totalSize")) {
            Item page=new Item("Επόμενη σελίδα  ›","page");
            page.path=parent.path; page.offset=start+raw.length();
            rows.add(new Row("Περισσότερα",Collections.singletonList(page)));
        }
        return rows;
    }
    List<Row> channels() throws Exception {
        Map<String,List<Item>> groups=new LinkedHashMap<>();
        for (Item item:playlist(read(tv,null,false),tv)) {
            String key=item.info.isEmpty() ? "Ζωντανή TV" : item.info;
            if (!groups.containsKey(key)) groups.put(key,new ArrayList<>());
            groups.get(key).add(item);
        }
        List<Row> rows=new ArrayList<>();
        for (Map.Entry<String,List<Item>> entry:groups.entrySet()) rows.add(new Row(entry.getKey(),entry.getValue()));
        return rows;
    }
    byte[] art(String path,boolean large) throws Exception {
        if (web(path)) return request(path,null,false);
        if (part(path).isEmpty()) throw new IOException();
        int size=large?1600:480;
        return request(base+"/photo/:/transcode?width="+size+"&height="+size+"&url="+encode(path),token,false);
    }
    String stream(Item item,String session,boolean fallback) {
        if (item.live()) return item.stream;
        String keys="X-Plex-Token="+encode(token)+"&X-Plex-Client-Identifier="+encode(device)
                +"&X-Plex-Session-Identifier="+encode(session)+"&X-Plex-Platform=Android&X-Plex-Product=Rivulet%20TV";
        if (!fallback && !item.stream.isEmpty()) return base+item.stream+(item.stream.contains("?")?"&":"?")+keys;
        return base+"/video/:/transcode/universal/start.m3u8?"+keys+"&session="+encode(session)
                +"&path="+encode("/library/metadata/"+item.id)+"&mediaIndex=0&partIndex=0&protocol=hls"
                +"&directPlay=0&directStream=0&videoCodec=h264&audioCodec=aac&maxVideoBitrate=12000"
                +"&videoResolution=1920x1080&segmentFormat=mpegts&context=streaming&subtitles=burn"
                +"&X-Plex-Client-Profile-Extra="+encode("add-transcode-target(type=videoProfile&context=streaming&protocol=hls&container=mpegts&videoCodec=h264&audioCodec=aac)");
    }
    void progress(Item item,String session,long time,String state) {
        if (item.live() || item.id.isEmpty()) return;
        try {
            request(base+"/:/timeline?ratingKey="+encode(item.id)+"&key="+encode("/library/metadata/"+item.id)
                +"&identifier=com.plexapp.plugins.library&state="+state+"&time="+time+"&duration="+item.duration
                +"&X-Plex-Session-Identifier="+encode(session),token,true);
        } catch (Exception ignored) { }
    }
}
