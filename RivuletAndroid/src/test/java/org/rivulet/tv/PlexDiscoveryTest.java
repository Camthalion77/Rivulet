// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.rivulet.tv;

import okhttp3.*;
import org.json.*;
import org.junit.Test;
import java.io.IOException;
import java.net.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import static org.junit.Assert.*;
import static org.rivulet.tv.Catalog.*;

public class PlexDiscoveryTest {
    private static final String IP="192.168.10.25";
    private static final String HOST="192-168-10-25.homeserver.plex.direct";
    private static final String DIRECT="https://"+HOST+":32400";
    private static final String LAN="http://"+IP+":32400";
    private static final String ID="{\"MediaContainer\":{\"machineIdentifier\":\"home\"}}";
    private static final String LIB="{\"MediaContainer\":{\"Directory\":[{\"title\":\"Movies\",\"key\":\"2\",\"type\":\"movie\"}]}}";

    private JSONObject endpoint(String url,boolean local,boolean relay) throws Exception {
        return new JSONObject().put("uri",url).put("local",local).put("relay",relay)
                .put("address",local?IP:"other.test").put("port",32400);
    }
    private JSONObject resource(JSONObject... links) throws Exception {
        return new JSONObject().put("name","Home Server").put("provides","player,server")
            .put("clientIdentifier","home").put("accessToken","server-key")
            .put("connections",new JSONArray(Arrays.asList(links)));
    }
    private PlexDiscovery parse(JSONObject r) {
        return PlexDiscovery.parse(new JSONArray().put(r)).get(0).resource;
    }
    private Server client(Interceptor interceptor) {
        return new Server("","old-key","http://playlist.test/list.m3u","device","",
            new OkHttpClient.Builder().followRedirects(false).addInterceptor(interceptor).build());
    }
    private Response reply(Request request,int code,String json) {
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(code).message("fixture").body(ResponseBody.create(json, MediaType.get("application/json"))).build();
    }
    private Response library(Request r) {
        if (r.url().encodedPath().equals("/identity")) {
            assertNull(r.header("X-Plex-Token"));
            return reply(r,200,ID);
        }
        assertEquals("server-key",r.header("X-Plex-Token"));
        return reply(r,200,r.url().encodedPath().equals("/library/sections")?LIB:"{\"MediaContainer\":{}}");
    }

    @Test public void approvedPinUsesServerKeyAndOneTileWithLocalTlsFirst() throws Exception {
        String list=new JSONArray().put(resource(endpoint("https://relay.test",false,true),
            endpoint("https://remote.test",false,false),endpoint(LAN,true,false),endpoint(DIRECT,true,false))).toString();
        Server client=client(chain->{
            Request r=chain.request();
            assertEquals("device",r.header("X-Plex-Client-Identifier"));
            if ("plex.tv".equals(r.url().host())) {
                if (r.url().encodedPath().startsWith("/api/v2/pins")) {
                    assertNull(r.header("X-Plex-Token"));
                    return reply(r,200,"{\"authToken\":\"account-key\"}");
                }
                assertEquals("/api/v2/resources",r.url().encodedPath());
                assertEquals("account-key",r.header("X-Plex-Token"));
                return reply(r,200,list);
            }
            assertEquals(HOST,r.url().host());
            assertTrue(r.isHttps());
            return library(r);
        });
        List<Item> items=client.servers(client.pin("41").getString("authToken"));
        assertEquals(1,items.size());
        assertEquals("Home Server",items.get(0).title);
        PlexDiscovery.Opened result=items.get(0).resource.open(client,null,()->true);
        assertEquals("Movies",result.rows.get(0).items.get(0).title);
        assertEquals(client.tv,result.server.tv);
        assertEquals(IP,result.server.http.dns().lookup(HOST).get(0).getHostAddress());
        assertEquals(DIRECT,result.server.base);
        assertEquals("server-key",result.server.token);
        assertEquals("old-key",client.token);
    }

    @Test public void inaccessibleLocalThenWrongMachineThenRemoteBeforeRelay() throws Exception {
        List<String> seen=new ArrayList<>();
        Server client=client(chain->{
            Request r=chain.request();
            String host=r.url().host();
            if (r.url().encodedPath().equals("/identity")) seen.add(host);
            if (host.equals("offline.test")) throw new SocketTimeoutException();
            if (host.equals("wrong.test")) {
                assertNull(r.header("X-Plex-Token"));
                return reply(r,200,ID.replace("home","different"));
            }
            assertEquals("remote.test",host);
            return library(r);
        });
        PlexDiscovery p=parse(resource(endpoint("https://relay.test",false,true),
            endpoint("https://remote.test",false,false),endpoint("https://offline.test",true,false),
            endpoint("https://offline.test/",true,false),endpoint("https://wrong.test",true,false)));
        assertEquals("https://remote.test",p.open(client,null,()->true).server.base);
        assertEquals(Arrays.asList("offline.test","wrong.test","remote.test"),seen);
    }

    @Test public void lanRequiresApprovalAndReusesPinKey() throws Exception {
        PlexDiscovery p=parse(resource(endpoint(LAN,true,false),endpoint("http://remote.test",false,false)));
        assertEquals(LAN,p.suggested());
        Server client=client(chain->{
            assertEquals(IP,chain.request().url().host());
            return library(chain.request());
        });
        assertThrows(PlexDiscovery.Problem.class,()->p.open(client,null,()->true));
        assertEquals(LAN,p.open(client,IP,()->true).server.base);
        assertEquals(LAN,p.localUrl(IP+":32400"));
        assertEquals(LAN,p.localUrl(LAN+"/"));
        for (String invalid:new String[]{"http://public.test","127.0.0.1","169.254.1.1","172.32.0.1",
                "192.168.001.1","192.168.1.1:65536",LAN+"/other",LAN+"?token=x","http://user@"+IP})
            assertThrows(IOException.class,()->p.localUrl(invalid));
        PlexDiscovery strict=parse(resource(endpoint(LAN,true,false)).put("httpsRequired",true));
        assertThrows(PlexDiscovery.Problem.class,()->strict.open(client,IP,()->true));
    }
    @Test public void localAddressCannotReceiveKeyOfAnotherMachine() throws Exception {
        PlexDiscovery p=parse(resource(endpoint(LAN,true,false)));
        Server client=client(chain->{
            assertNull(chain.request().header("X-Plex-Token"));
            return reply(chain.request(),200,ID.replace("home","another"));
        });
        PlexDiscovery.Problem e=assertThrows(PlexDiscovery.Problem.class,()->p.open(client,LAN,()->true));
        assertTrue(e.getMessage().contains("άλλον"));
    }
    @Test public void tlsBindingOnlyForMatchingPrivatePlexHost() {
        assertEquals(IP,PlexDiscovery.localBinding(DIRECT,IP));
        assertEquals("",PlexDiscovery.localBinding(DIRECT,"192.168.10.26"));
        assertEquals("",PlexDiscovery.localBinding(DIRECT.replace("https:","http:"),IP));
        assertEquals("",PlexDiscovery.localBinding(DIRECT.replace(".direct",".direct.test"),IP));
        assertEquals("",PlexDiscovery.localBinding("https://8-8-8-8.id.plex.direct","8.8.8.8"));
    }
    @Test public void rejectedAccessAndCancellationAreDistinct() throws Exception {
        PlexDiscovery p=parse(resource(endpoint(DIRECT,true,false)));
        Server client=client(chain->{
            Request r=chain.request();
            if (r.url().encodedPath().equals("/identity")) return library(r);
            return reply(r,403,"");
        });
        assertThrows(CancellationException.class,()->p.open(client,null,()->false));
        PlexDiscovery.Problem e=assertThrows(PlexDiscovery.Problem.class,()->p.open(client,null,()->true));
        assertTrue(e.getMessage().contains("πρόσβαση"));
    }
}
