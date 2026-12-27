package de.heimkino.fernbedienung;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Hilfen zum Durchsuchen des Heimnetzes (/24). */
final class NetScan {
    private NetScan() {}

    /** „192.168.0.“ aus der eigenen WLAN-Adresse, oder null. */
    static String ownPrefix() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName();
                if (name.startsWith("tun") || name.startsWith("rmnet") || name.startsWith("dummy")
                        || name.startsWith("p2p") || name.startsWith("ap") || name.startsWith("swlan")) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                        String ip = a.getHostAddress();
                        return ip.substring(0, ip.lastIndexOf('.') + 1);
                    }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** Das Heimnetz, in dem gesucht wird. */
    static final class Net {
        /** Zu durchsuchende /24-Bereiche, z. B. „192.168.0.“. */
        final List<String> prefixes = new ArrayList<>();
        /** Das Netz laut Android, z. B. „192.168.0.0/23“. */
        String network = "";
        /** Durchsucht wird, z. B. „192.168.0.0/23“ oder nur „192.168.4.0/24“. */
        String searched = "";
        /** Das Netz ist größer als /22, durchsucht wird nur das /24 der eigenen Adresse. */
        boolean reduced;
        /** Bindet die Suche ans WLAN/LAN, oder null (Netz nur geraten). */
        Link link;
        /** Für diese App ist gerade ein VPN aktiv. */
        boolean vpn;
    }

    /** Verbindungen fest über ein bestimmtes Netz (ohne Android-Klassen, damit die PC-Tests weiter laufen). */
    interface Link {
        void bind(Socket s) throws IOException;
        java.net.URLConnection open(java.net.URL u) throws IOException;
    }

    /** Ob Android das Binden erlaubt (manche VPNs verbieten es). */
    static boolean canBind(Link link) {
        try (Socket s = new Socket()) {
            link.bind(s);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static Link linkOf(android.net.Network n) {
        return new Link() {
            public void bind(Socket s) throws IOException { n.bindSocket(s); }
            public java.net.URLConnection open(java.net.URL u) throws IOException { return n.openConnection(u); }
        };
    }

    /**
     * Das WLAN- bzw. LAN-Netz über den ConnectivityManager (Adresse und Präfixlänge aus den LinkProperties).
     * Wi-Fi Direct (p2p), Hotspot, Mobilfunk und VPN zählen nicht. Rückfall: erste private IPv4-Adresse, /24.
     */
    static Net homeNet(android.content.Context ctx) {
        boolean vpn = false;
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) ctx.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            List<android.net.Network> nets = new ArrayList<>();
            if (cm.getActiveNetwork() != null) nets.add(cm.getActiveNetwork());
            for (android.net.Network n : cm.getAllNetworks()) if (!nets.contains(n)) nets.add(n);
            android.net.NetworkCapabilities active = cm.getActiveNetwork() == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
            vpn = active != null && active.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN);
            for (android.net.Network n : nets) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc == null || nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) continue;
                if (!nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                        && !nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)) continue;
                android.net.LinkProperties lp = cm.getLinkProperties(n);
                if (lp == null) continue;
                for (android.net.LinkAddress la : lp.getLinkAddresses()) {
                    InetAddress a = la.getAddress();
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                        Net r = netOf(a.getHostAddress(), la.getPrefixLength());
                        r.link = linkOf(n);
                        r.vpn = vpn;
                        return r;
                    }
                }
            }
        } catch (Exception ignored) {}
        String p = ownPrefix();
        if (p == null) return null;
        Net r = netOf(p + "1", 24);
        r.vpn = vpn;
        return r;
    }

    /** Bereiche für Adresse und Präfixlänge: bis /22 alles, bei größeren Netzen nur das eigene /24. */
    static Net netOf(String ip, int prefixLen) {
        String[] o = ip.split("\\.");
        int addr = (Integer.parseInt(o[0]) << 24) | (Integer.parseInt(o[1]) << 16) | (Integer.parseInt(o[2]) << 8) | Integer.parseInt(o[3]);
        Net n = new Net();
        int len = Math.max(0, Math.min(32, prefixLen));
        int mask = len == 0 ? 0 : (int) (0xFFFFFFFFL << (32 - len));
        n.network = dotted(addr & mask) + "/" + len;
        int own24 = addr & 0xFFFFFF00;
        if (len >= 24) {
            n.prefixes.add(prefix24(own24));
            n.searched = dotted(own24) + "/24";
        } else if (len >= 22) {
            int base = addr & mask;
            for (int i = 0; i < (1 << (24 - len)); i++) n.prefixes.add(prefix24(base + (i << 8)));
            n.searched = n.network;
        } else {
            n.prefixes.add(prefix24(own24));
            n.searched = dotted(own24) + "/24";
            n.reduced = true;
        }
        return n;
    }

    private static String dotted(int a) {
        return ((a >>> 24) & 255) + "." + ((a >>> 16) & 255) + "." + ((a >>> 8) & 255) + "." + (a & 255);
    }

    private static String prefix24(int a) {
        return ((a >>> 24) & 255) + "." + ((a >>> 16) & 255) + "." + ((a >>> 8) & 255) + ".";
    }

    static String prefixOf(String ip) {
        int dot = ip == null ? -1 : ip.lastIndexOf('.');
        return dot < 0 ? null : ip.substring(0, dot + 1);
    }

    /** Wake-on-LAN: Magic Packet an alle MACs, als Broadcast ins eigene /24-Netz. */
    static void wakeOnLan(List<String> macs, String anyIpInNet) {
        String prefix = prefixOf(anyIpInNet);
        try (java.net.DatagramSocket s = new java.net.DatagramSocket()) {
            s.setBroadcast(true);
            for (int round = 0; round < 3; round++) {
                for (String mac : macs) {
                    String hex = mac.replace(":", "").replace("-", "");
                    if (hex.length() != 12) continue;
                    byte[] m = new byte[6];
                    for (int i = 0; i < 6; i++) m[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
                    byte[] p = new byte[6 + 16 * 6];
                    for (int i = 0; i < 6; i++) p[i] = (byte) 0xFF;
                    for (int i = 0; i < 16; i++) System.arraycopy(m, 0, p, 6 + i * 6, 6);
                    for (String target : new String[]{"255.255.255.255", prefix == null ? null : prefix + "255"}) {
                        if (target == null) continue;
                        for (int port : new int[]{9, 7}) {
                            try { s.send(new java.net.DatagramPacket(p, p.length, InetAddress.getByName(target), port)); }
                            catch (IOException ignored) {}
                        }
                    }
                }
                Thread.sleep(300);
            }
        } catch (Exception ignored) {}
    }

    static boolean portOpen(String ip, int port, int timeoutMs, Link link) {
        try (Socket s = new Socket()) {
            if (link != null) link.bind(s);
            s.connect(new InetSocketAddress(ip, port), timeoutMs);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Alle Adressen im Netz, bei denen einer der Ports offen ist. Ergebnis: {ip, port}. */
    static List<String[]> scan(String prefix, int[] ports, int timeoutMs) {
        return scan(Collections.singletonList(prefix), ports, timeoutMs);
    }

    /** Wie oben, über mehrere /24-Bereiche (z. B. bei einem /23- oder /22-Netz). */
    static List<String[]> scan(List<String> prefixes, int[] ports, int timeoutMs) {
        return scan(prefixes, ports, timeoutMs, null, Collections.emptySet());
    }

    /** Wie oben, über das Netz link (null = Standard) und ohne die Adressen in skip. */
    static List<String[]> scan(List<String> prefixes, int[] ports, int timeoutMs, Link link, java.util.Set<String> skip) {
        ExecutorService ex = Executors.newFixedThreadPool(prefixes.size() > 1 || timeoutMs > 1000 ? 128 : 64);
        List<Future<String[]>> fs = new ArrayList<>();
        for (String prefix : prefixes) for (int i = 0; i <= 255; i++) {
            if (prefixes.size() == 1 && (i == 0 || i == 255)) continue;   // Netz- und Broadcast-Adresse im /24
            final String ip = prefix + i;
            if (skip.contains(ip)) continue;
            for (final int port : ports) fs.add(ex.submit(() -> portOpen(ip, port, timeoutMs, link) ? new String[]{ip, String.valueOf(port)} : null));
        }
        List<String[]> r = new ArrayList<>();
        for (Future<String[]> f : fs) {
            try { String[] v = f.get(); if (v != null) r.add(v); } catch (Exception ignored) {}
        }
        ex.shutdownNow();
        return r;
    }
}
