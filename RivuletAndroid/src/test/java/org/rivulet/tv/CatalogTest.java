package org.rivulet.tv;
import org.junit.Test;
import org.json.*;
import java.util.List;
import static org.junit.Assert.*;
import static org.rivulet.tv.Catalog.*;

public class CatalogTest {
    @Test public void playlistResolvesRelativeLinksAndSkipsFiles() {
        String list="\ufeff#EXTM3U\r\n#EXTINF:-1 group-title=\"Ελλάδα, HD\",ΕΡΤ 1\r\nlive.m3u8\r\nfile:///etc/hosts\n";
        List<Item> result=playlist(list,"http://example.test/tv/list.m3u");
        assertEquals(1,result.size());
        assertEquals("ΕΡΤ 1",result.get(0).title);
        assertEquals("http://example.test/tv/live.m3u8",result.get(0).stream);
    }
    @Test public void hlsIsOneChannel() {
        String base="https://example.test/one.m3u8";
        List<Item> result=playlist("#EXTM3U\n#EXT-X-TARGETDURATION:5\n1.ts\n2.ts",base);
        assertEquals(1,result.size()); assertEquals(base,result.get(0).stream);
        assertEquals(base,new Server("https://server.test","secret","","id").stream(result.get(0),"session",false));
    }
    @Test public void plexPartPreservesQueryAndServerSession() throws Exception {
        JSONObject raw=new JSONObject().put("type","episode").put("ratingKey",42).put("title","Pilot").put("viewOffset",1234)
            .put("grandparentTitle","Series").put("parentIndex",1).put("index",2).put("Media",new JSONArray().put(new JSONObject()
            .put("Part",new JSONArray().put(new JSONObject().put("key","/file.mp4%3Ffmt=4")))));
        Item item=plex(new JSONObject().put("Metadata",new JSONArray().put(raw)),false).get(0);
        assertTrue(item.title.contains("1×2")); assertEquals(1234,item.offset);
        Server server=new Server("https://server.test","token &","","id");
        assertTrue(server.stream(item,"sid",false).startsWith("https://server.test/file.mp4?fmt=4&X-Plex-Token=token%20%26"));
        assertTrue(server.stream(item,"sid",true).contains("start.m3u8"));
        assertEquals("",part("//other.test"));
        assertFalse(web("file:///etc/passwd"));
    }
    @Test public void libraryIsAFolder() throws Exception {
        JSONObject json=new JSONObject("{\"Directory\":[{\"title\":\"Κινηματογράφος\",\"key\":\"2\",\"type\":\"movie\"}]}");
        Item item=plex(json,true).get(0);
        assertTrue(item.folder()); assertEquals("/library/sections/2/all",item.path);
    }
}
