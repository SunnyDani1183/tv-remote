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
                if (name.startsWith("tun") || name.startsWith("rmnet") || name.startsWith("dummy")) continue;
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

    static boolean portOpen(String ip, int port, int timeoutMs) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(ip, port), timeoutMs);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Alle Adressen im Netz, bei denen einer der Ports offen ist. Ergebnis: {ip, port}. */
    static List<String[]> scan(String prefix, int[] ports, int timeoutMs) {
        ExecutorService ex = Executors.newFixedThreadPool(64);
        List<Future<String[]>> fs = new ArrayList<>();
        for (int i = 1; i <= 254; i++) {
            final String ip = prefix + i;
            for (final int port : ports) fs.add(ex.submit(() -> portOpen(ip, port, timeoutMs) ? new String[]{ip, String.valueOf(port)} : null));
        }
        List<String[]> r = new ArrayList<>();
        for (Future<String[]> f : fs) {
            try { String[] v = f.get(); if (v != null) r.add(v); } catch (Exception ignored) {}
        }
        ex.shutdownNow();
        return r;
    }
}
