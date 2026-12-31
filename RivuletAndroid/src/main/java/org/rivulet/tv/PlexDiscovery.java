// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.rivulet.tv;

import java.io.IOException;
import java.net.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import org.json.JSONArray;
import org.json.JSONObject;
import static org.rivulet.tv.Catalog.*;

/** A single Plex server can publish several interfaces. Keep its credentials
 * separate from both the account credential and the other servers. */
final class PlexDiscovery {
    final String name, machine, key;
    final boolean requiresTls;
    private final Map<String,String> secure=new LinkedHashMap<>();
    private final Set<String> hints=new LinkedHashSet<>();

    private PlexDiscovery(JSONObject resource) {
        name=text(resource,"name");
        machine=text(resource,"clientIdentifier");
        key=text(resource,"accessToken");
        requiresTls=flag(resource,"httpsRequired");
    }
    private static boolean flag(JSONObject o,String k) {
        return o.optBoolean(k) || "1".equals(text(o,k));
    }
    static List<Item> parse(JSONArray resources) {
        List<Item> items=new ArrayList<>();
        for (int i=0;i<resources.length();i++) {
            JSONObject obj=resources.optJSONObject(i);
            if (obj==null || !Arrays.asList(text(obj,"provides").split("\\s*,\\s*")).contains("server")) continue;
            PlexDiscovery p=new PlexDiscovery(obj);
            if (p.key.isEmpty() || p.machine.isEmpty()) continue;
            JSONArray endpoints=obj.optJSONArray("connections");
            // Local TLS, other direct TLS, then Plex Relay. Never silently downgrade.
            for (int rank=0;rank<3;rank++) {
                for (int j=0;endpoints!=null && j<endpoints.length();j++) {
                    JSONObject ep=endpoints.optJSONObject(j);
                    if (ep==null) continue;
                    int priority=flag(ep,"relay")?2:flag(ep,"local")?0:1;
                    if (rank==priority) p.add(ep,priority==0);
                }
            }
            Item item=new Item(p.name.isEmpty()?"Plex Media Server":p.name,"server");
            item.resource=p;
            item.info="Plex Media Server";
            item.summary="Το PIN εγκρίθηκε. Πάτησε OK για σύνδεση.";
            items.add(item);
        }
        return items;
    }
    private void add(JSONObject ep,boolean local) {
        String uri=text(ep,"uri").trim().replaceAll("/+$","");
        String address=text(ep,"address").trim();
        boolean valid=web(uri) && !uri.contains("?");
        int port=ep.optInt("port",0);
        if (valid) {
            URI u=URI.create(uri);
            if (u.getPort()>65535 || u.getPort()==0) return;
            if (port==0) port=u.getPort();
            if (address.isEmpty()) address=u.getHost();
            if ("https".equalsIgnoreCase(u.getScheme()) && !secure.containsKey(uri))
                secure.put(uri,local?localBinding(uri,address):"");
        }
        if (local && privateIp(address) && port>0 && port<=65535 && !requiresTls)
            hints.add("http://"+address+":"+port);
    }

    static boolean privateIp(String ip) {
        String[] parts=ip.split("\\.",-1);
        if (parts.length!=4) return false;
        for (String part:parts)
            if (!part.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(part)>255) return false;
        int a=Integer.parseInt(parts[0]),b=Integer.parseInt(parts[1]);
        return a==10 || a==172 && b>=16 && b<=31 || a==192 && b==168;
    }
    static String localBinding(String base,String ip) {
        if (!privateIp(ip) || !web(base)) return "";
        URI u=URI.create(base);
        String host=u.getHost().toLowerCase(Locale.ROOT);
        String prefix=ip.replace('.','-')+".";
        if (!"https".equalsIgnoreCase(u.getScheme()) || !host.startsWith(prefix)) return "";
        return host.substring(prefix.length()).matches("[a-z0-9-]+\\.plex\\.direct") ? ip : "";
    }
    String suggested() {
        for (String hint:hints) if (hint.startsWith("http://192.168.")) return hint;
        return hints.isEmpty()?"":hints.iterator().next();
    }
    // Called on a worker only after the user has explicitly selected local HTTP.
    // Resolve a LAN name once and use that same private IPv4 address for all calls.
    String localUrl(String raw) throws IOException {
        if (requiresTls) throw new IOException("HTTPS required");
        String url=raw.trim().replaceAll("/+$","");
        if (!url.contains("://")) url="http://"+url;
        if (!web(url)) throw new IOException("Invalid address");
        URI u=URI.create(url);
        int port=u.getPort()==-1?32400:u.getPort();
        if (!"http".equalsIgnoreCase(u.getScheme()) || !u.getRawPath().isEmpty() ||
                u.getRawQuery()!=null || port<=0 || port>65535) throw new IOException("Invalid local URL");
        String host=u.getHost().toLowerCase(Locale.ROOT);
        if (host.endsWith(".lan") || host.endsWith(".local") || host.endsWith(".home.arpa")) {
            for (InetAddress a:InetAddress.getAllByName(host))
                if (privateIp(a.getHostAddress())) { host=a.getHostAddress(); break; }
        }
        if (!privateIp(host)) throw new IOException("Not a private LAN address");
        return "http://"+host+":"+port;
    }

    interface Active { boolean get(); }
    static final class Opened {
        final Server server;
        final List<Row> rows;
        Opened(Server server,List<Row> rows) { this.server=server; this.rows=rows; }
    }
    static final class Problem extends IOException {
        Problem(String message) { super(message); }
    }
    Opened open(Server current,String approvedLan,Active active) throws Problem {
        Map<String,String> routes=secure;
        if (approvedLan!=null) {
            try { routes=Collections.singletonMap(localUrl(approvedLan),""); }
            catch (IOException e) { throw new Problem("Έλεγξε την τοπική IP και τη θύρα του Plex."); }
        }
        boolean wrongHost=false,denied=false,empty=false;
        for (Map.Entry<String,String> entry:routes.entrySet()) {
            if (!active.get()) throw new CancellationException();
            Server candidate=new Server(entry.getKey(),key,current.tv,current.device,entry.getValue(),current.network);
            try {
                // Check the machine without credentials, particularly on hosts
                // with Docker interfaces or outdated address advertisements.
                if (!machine.equals(candidate.identity())) { wrongHost=true; continue; }
                if (!active.get()) throw new CancellationException();
                List<Row> rows=candidate.home();
                if (rows.isEmpty()) { empty=true; continue; }
                return new Opened(candidate,rows);
            } catch (CancellationException e) { throw e; }
              catch (Server.Status e) { if (e.code==401 || e.code==403) denied=true; }
              catch (Exception ignored) { /* Try the next address for this server. */ }
        }
        if (empty) throw new Problem("Ο Plex απάντησε αλλά δεν έδωσε βιβλιοθήκες σε αυτό το προφίλ.");
        if (denied) throw new Problem("Ο Plex αρνήθηκε την πρόσβαση. Έλεγξε τον λογαριασμό και τα δικαιώματα.");
        if (wrongHost) throw new Problem("Η διεύθυνση αντιστοιχεί σε άλλον διακομιστή Plex.");
        if (approvedLan!=null) throw new Problem("Ο Plex δεν απάντησε στην τοπική διεύθυνση.");
        throw new Problem("Δεν βρέθηκε λειτουργική σύνδεση HTTPS με τον διακομιστή.");
    }
}
