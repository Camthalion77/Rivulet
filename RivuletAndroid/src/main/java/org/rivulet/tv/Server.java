// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.rivulet.tv;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;
import static org.rivulet.tv.Catalog.*;

final class Server {
    final String base, token, tv, device;
    Server(String base,String token,String tv,String device) {
        this.base=base; this.token=token; this.tv=tv; this.device=device;
    }
    byte[] request(String url, String credential, boolean post) throws IOException {
        if (!web(url)) throw new IOException("Έλεγξε τη διεύθυνση.");
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(10000); c.setReadTimeout(18000);
        c.setUseCaches(false);
        if (credential!=null) {
            c.setRequestProperty("Accept","application/json");
            c.setRequestProperty("X-Plex-Product","Rivulet TV");
            c.setRequestProperty("X-Plex-Platform","Android");
            c.setRequestProperty("X-Plex-Client-Identifier",device);
            c.setRequestProperty("X-Plex-Device-Name","Android TV");
            if (!credential.isEmpty()) c.setRequestProperty("X-Plex-Token",credential);
        }
        if (post) c.setRequestMethod("POST");
        try {
            int status=c.getResponseCode();
            if (status<200 || status>=300) throw new IOException("HTTP "+status);
            try (InputStream input=c.getInputStream(); ByteArrayOutputStream body=new ByteArrayOutputStream()) {
                byte[] buffer=new byte[16384];
                for (int n;(n=input.read(buffer))!=-1;) {
                    if (body.size()+n>16*1024*1024) throw new IOException("Η απόκριση είναι πολύ μεγάλη.");
                    body.write(buffer,0,n);
                }
                return body.toByteArray();
            }
        } finally { c.disconnect(); }
    }
    String read(String url,String credential,boolean post) throws IOException {
        return new String(request(url,credential,post),"UTF-8");
    }
    JSONObject pin(String id) throws Exception {
        return new JSONObject(read("https://plex.tv/api/v2/pins"+(id.isEmpty() ? "" : "/"+encode(id)),"",id.isEmpty()));
    }
    List<Item> servers(String account) throws Exception {
        JSONArray list=new JSONArray(read("https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=0",account,false));
        List<Item> out=new ArrayList<>();
        for (int i=0;i<list.length();i++) {
            JSONObject s=list.getJSONObject(i);
            if (!Arrays.asList(s.optString("provides").split(",")).contains("server") || text(s,"accessToken").isEmpty()) continue;
            JSONArray endpoints=s.optJSONArray("connections");
            for (int j=0; endpoints!=null && j<endpoints.length();j++) {
                JSONObject ep=endpoints.getJSONObject(j);
                String uri=text(ep,"uri");
                if (!web(uri) || !uri.startsWith("https://") || ep.optBoolean("relay")) continue;
                Item item=new Item(s.optString("name")+(ep.optBoolean("local") ? " · Τοπικό" : " · Απομακρυσμένο"),"server");
                item.path=uri.replaceAll("/+$",""); item.id=text(s,"accessToken");
                item.info=new URL(uri).getHost(); out.add(item);
            }
        }
        return out;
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
