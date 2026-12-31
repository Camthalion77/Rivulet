// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.rivulet.tv;

import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URI;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Catalog {
    static final class Item {
        final String title, kind;
        PlexDiscovery resource;
        String id="", summary="", info="", thumb="", art="", stream="", path="";
        long duration, offset;
        Item(String title,String kind) { this.title=title; this.kind=kind; }
        boolean folder() {
            return kind.equals("show") || kind.equals("season") || kind.equals("artist") ||
                    kind.equals("album") || kind.equals("library") || kind.equals("page");
        }
        boolean live() { return kind.equals("live"); }
    }
    static final class Row {
        final String name;
        final List<Item> items;
        Row(String name,List<Item> items) { this.name=name; this.items=items; }
    }
    static String encode(String raw) {
        try { return URLEncoder.encode(raw,"UTF-8").replace("+","%20"); }
        catch (Exception e) { throw new IllegalArgumentException(e); }
    }
    static boolean web(String raw) {
        try {
            URI u=URI.create(raw);
            return u.getHost()!=null && u.getRawUserInfo()==null && u.getRawFragment()==null &&
                ("https".equalsIgnoreCase(u.getScheme()) || "http".equalsIgnoreCase(u.getScheme()));
        } catch (RuntimeException e) { return false; }
    }
    static String part(String key) {
        if (!key.startsWith("/") || key.startsWith("//") || key.contains("#") || key.contains("\\")) return "";
        return key.contains("?") ? key : key.replaceFirst("(?i)%3f","?");
    }
    static String text(JSONObject obj,String key) { return obj.isNull(key) ? "" : obj.optString(key); }
    static JSONObject first(JSONObject obj,String key) {
        JSONArray array=obj.optJSONArray(key);
        JSONObject first=array==null ? null : array.optJSONObject(0);
        return first==null ? new JSONObject() : first;
    }
    static ArrayList<Item> plex(JSONObject data, boolean libraries) {
        ArrayList<Item> out=new ArrayList<>();
        JSONArray entries=data.optJSONArray(libraries ? "Directory" : "Metadata");
        for (int i=0;entries!=null && i<entries.length();i++) {
            JSONObject obj=entries.optJSONObject(i);
            if (obj==null) continue;
            String title=text(obj,"title"), id=text(obj,libraries ? "key" : "ratingKey"), type=text(obj,"type");
            if (title.isEmpty() || id.isEmpty() || type.equals("photo")) continue;
            if (type.equals("episode")) title=text(obj,"grandparentTitle")+"   "+obj.optInt("parentIndex")+"×"+obj.optInt("index")+"   "+title;
            Item item=new Item(title,libraries ? "library" : type);
            item.id=id;
            item.path=libraries ? "/library/sections/"+encode(id)+"/all" : "/library/metadata/"+encode(id)+"/children";
            item.summary=text(obj,"summary");
            item.info=type.equals("show") ? "Σειρά" : type.equals("episode") ? "Επεισόδιο" :
                    type.equals("movie") ? "Ταινία" : type.equals("season") ? "Κύκλος" : "Plex";
            for (String part : new String[]{text(obj,"year"),text(first(obj,"Genre"),"tag"),text(obj,"contentRating")})
                if (!part.isEmpty()) item.info+="   ·   "+part;
            item.offset=obj.optLong("viewOffset");
            item.duration=obj.optLong("duration");
            item.thumb=part(text(obj,"thumb"));
            item.art=part(text(obj,"art"));
            if (item.art.isEmpty()) item.art=part(text(obj,"grandparentArt"));
            if (item.art.isEmpty()) item.art=item.thumb;
            item.stream=part(text(first(first(obj,"Media"),"Part"),"key"));
            out.add(item);
        }
        return out;
    }
    static String attr(String s,String key) {
        Matcher m=Pattern.compile("(?i)"+key+"=\"([^\"]*)\"").matcher(s);
        return m.find() ? m.group(1) : "";
    }
    static List<Item> playlist(String body,String base) {
        List<Item> items=new ArrayList<>();
        String name="",logo="",group="";
        boolean extended=false;
        for (String raw:body.split("[\\r\\n]+")) {
            String s=raw.replace("\ufeff","").trim();
            if (s.startsWith("#EXTM3U")) extended=true;
            else if (s.startsWith("#EXT-X-")) {
                Item channel=new Item(URI.create(base).getHost(),"live");
                channel.stream=base;
                items.clear(); items.add(channel); return items;
            } else if (s.startsWith("#EXTINF:")) {
                group=attr(s,"group-title"); logo=attr(s,"tvg-logo"); name=attr(s,"tvg-name");
                boolean quoted=false;
                for (int i=0;i<s.length();i++) {
                    if (s.charAt(i)=='"') quoted=!quoted;
                    if (!quoted && s.charAt(i)==',') { name=s.substring(i+1).trim(); break; }
                }
            } else if (!s.isEmpty() && !s.startsWith("#")) {
                try {
                    String link=extended ? URI.create(base).resolve(s).toASCIIString() : s;
                    if (web(link)) {
                        Item item=new Item(name.isEmpty() ? "Κανάλι "+(items.size()+1) : name,"live");
                        item.stream=link; item.info=group; item.thumb=web(logo) ? logo : "";
                        items.add(item);
                    }
                } catch (IllegalArgumentException ignored) { }
                name=logo=group="";
            }
        }
        return items;
    }
}
