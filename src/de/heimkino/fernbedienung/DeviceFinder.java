package de.heimkino.fernbedienung;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sucht unterstützte Geräte im Heimnetz:
 * Fernseher (Google TV: Port 6466, LG webOS: Port 3001, Samsung Tizen: Port 8001 mit /api/v2/), Enigma2-Receiver (OpenWebif auf Port 80),
 * Sony-Soundbars (Audio Control API auf Port 10000) und den optionalen Heimkino-Dienst (Pi).
 */
final class DeviceFinder {

    static final String TV = "tv", RECEIVER = "receiver", SOUNDBAR = "soundbar", PI = "pi";

    static final class Found {
        final String category, type, ip, name;
        /** Receiver mit Passwortschutz (OpenWebif antwortet mit 401). */
        final boolean needsAuth;
        Found(String category, String type, String ip, String name) { this(category, type, ip, name, false); }
        Found(String category, String type, String ip, String name, boolean needsAuth) {
            this.category = category; this.type = type; this.ip = ip; this.name = unescape(name); this.needsAuth = needsAuth;
        }
    }

    private DeviceFinder() {}

    /**
     * Löst HTML-Entities in Gerätenamen auf: Samsung liefert z. B. „65&amp;quot; Neo QLED“ statt „65" Neo QLED“.
     * Ohne Android-Klassen, damit die PC-Tests die Suche weiter nutzen können.
     */
    static String unescape(String s) {
        if (s == null || s.indexOf('&') < 0) return s;
        Matcher m = Pattern.compile("&(#x[0-9a-fA-F]+|#[0-9]+|quot|apos|amp|lt|gt|nbsp);").matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String e = m.group(1), r;
            if (e.startsWith("#x")) r = new String(Character.toChars(Integer.parseInt(e.substring(2), 16)));
            else if (e.startsWith("#")) r = new String(Character.toChars(Integer.parseInt(e.substring(1))));
            else switch (e) {
                case "quot": r = "\""; break;
                case "apos": r = "'"; break;
                case "amp": r = "&"; break;
                case "lt": r = "<"; break;
                case "gt": r = ">"; break;
                default: r = " ";
            }
            m.appendReplacement(out, Matcher.quoteReplacement(r));
        }
        m.appendTail(out);
        return out.toString();
    }

    static List<Found> find(String prefix) { return find(java.util.Collections.singletonList(prefix)); }

    /** Durchsucht eine oder mehrere /24-Bereiche („192.168.0.“, „192.168.1.“ …). */
    static List<Found> find(List<String> prefixes) { return find(prefixes, null, new ArrayList<>()); }

    /**
     * Wie oben, über das Netz link (null = Standard). Zweiter Durchgang mit mehr Wartezeit für langsame Geräte;
     * notes bekommt Hinweise zu Adressen, die dabei geantwortet haben, aber nicht erkannt wurden.
     */
    static List<Found> find(List<String> prefixes, NetScan.Link link, List<String> notes) {
        int[] all = {6466, 3001, 8001, 80, 10000};
        List<Found> r = identifyAll(NetScan.scan(prefixes, all, 500, link, new HashSet<>()), link, null);
        Set<String> known = new HashSet<>();
        for (Found f : r) known.add(f.ip);
        // In großen Netzen nur die Fernseher, sonst dauert es zu lange
        int[] again = prefixes.size() == 1 ? all : new int[]{6466, 3001, 8001};
        r.addAll(identifyAll(NetScan.scan(prefixes, again, 1500, link, known), link, notes));
        return r;
    }

    private static List<Found> identifyAll(List<String[]> open, NetScan.Link link, List<String> notes) {
        ExecutorService ex = Executors.newFixedThreadPool(16);
        List<Future<Found>> fs = new ArrayList<>();
        for (String[] hit : open) fs.add(ex.submit(() -> identify(hit[0], Integer.parseInt(hit[1]), link, notes)));
        List<Found> r = new ArrayList<>();
        for (Future<Found> f : fs) {
            try { Found d = f.get(); if (d != null) r.add(d); } catch (Exception ignored) {}
        }
        ex.shutdownNow();
        return r;
    }

    /** Hinweis für die Anzeige merken (notes darf null sein). */
    private static void note(List<String> notes, String ip, int port, String why) {
        if (notes == null || port != 8001) return;   // Port 10000 nutzen auch viele fremde Geräte
        synchronized (notes) { notes.add(T.f("%1$s: Port %2$d offen, aber nicht erkannt (%3$s)", ip, port, why)); }
    }

    private static Found identify(String ip, int port) { return identify(ip, port, null, null); }

    private static Found identify(String ip, int port, NetScan.Link link, List<String> notes) {
        try {
            switch (port) {
                case 6466: {
                    String name = "Google TV";
                    try {
                        Matcher m = Pattern.compile("<friendlyName>([^<]+)</friendlyName>")
                                .matcher(http("http://" + ip + ":8008/ssdp/device-desc.xml", null, link));
                        if (m.find()) name = m.group(1).trim();
                    } catch (Exception ignored) {}
                    return new Found(TV, "androidtv", ip, name + " (Google TV)");
                }
                case 3001:
                    return new Found(TV, "webos", ip, T.t("LG-Fernseher") + " (webOS)");
                case 8001: {
                    // Samsung Tizen: /api/v2/ liefert Geräte-Infos (Port 8002 ist dieselbe API mit TLS)
                    Map<String, Object> info = Json.obj(Json.parse(http("http://" + ip + ":8001/api/v2/", null, link)));
                    Map<String, Object> dev = Json.obj(info.get("device"));
                    String os = Json.str(dev, "OS") + " " + Json.str(info, "type") + " " + Json.str(dev, "type");
                    if (dev.isEmpty() || !os.toLowerCase().matches(".*(tizen|samsung).*")) {
                        note(notes, ip, port, T.t("andere Antwort"));
                        return null;
                    }
                    String n = Json.str(dev, "name").replace("[TV]", "").trim();
                    if (n.isEmpty()) n = Json.str(dev, "modelName").trim();
                    return new Found(TV, "tizen", ip, (n.isEmpty() ? T.t("Samsung-Fernseher") : n) + " (Tizen)");
                }
                case 80: {
                    // OpenWebif mit Passwort: 401 mit „WWW-Authenticate: Basic realm="OpenWebif"“ (Server: TwistedWeb)
                    try {
                        HttpURLConnection c = open("http://" + ip + "/api/about", link);
                        c.setConnectTimeout(1500);
                        c.setReadTimeout(2500);
                        c.setRequestProperty("Connection", "close");
                        try {
                            if (c.getResponseCode() == 401) {
                                String wa = String.valueOf(c.getHeaderField("WWW-Authenticate")).toLowerCase();
                                String server = String.valueOf(c.getHeaderField("Server")).toLowerCase();
                                if (wa.startsWith("basic") && (wa.contains("openwebif") || server.contains("twisted")))
                                    return new Found(RECEIVER, "enigma2", ip,
                                            T.t("Enigma2-Receiver") + " (" + T.t("Passwort nötig") + ")", true);
                                return null;
                            }
                        } finally {
                            c.disconnect();
                        }
                    } catch (Exception ignored) {}
                    try {
                        Map<String, Object> about = Json.obj(Json.parse(http("http://" + ip + "/api/about", null, link)));
                        Map<String, Object> info = Json.obj(about.get("info"));
                        if (!info.isEmpty()) {
                            String n = (Json.str(info, "brand") + " " + Json.str(info, "model")).trim();
                            return new Found(RECEIVER, "enigma2", ip, (n.isEmpty() ? T.t("Enigma2-Receiver") : n) + " (Enigma2)");
                        }
                    } catch (Exception ignored) {}
                    try {
                        Map<String, Object> st = Json.obj(Json.parse(http("http://" + ip + "/heimkino/status", null, link)));
                        if (st.containsKey("off_at")) return new Found(PI, "heimkino", ip, T.t("Heimkino-Dienst (Timer, Alexa)"));
                    } catch (Exception ignored) {}
                    return null;
                }
                case 10000: {
                    String body = Json.write(Json.map("id", 1, "method", "getSystemInformation", "params", new ArrayList<>(), "version", "1.4"));
                    Map<String, Object> r = Json.obj(Json.parse(http("http://" + ip + ":10000/sony/system", body, link)));
                    Object res = r.get("result");
                    if (res instanceof List && !((List<?>) res).isEmpty()) {
                        String model = Json.str(Json.obj(((List<?>) res).get(0)), "model");
                        return new Found(SOUNDBAR, "sony", ip, "Sony " + (model.isEmpty() ? "Soundbar" : model));
                    }
                    return null;
                }
                default:
                    return null;
            }
        } catch (Exception e) {
            note(notes, ip, port, e.getClass().getSimpleName());
            return null;
        }
    }

    private static HttpURLConnection open(String url, NetScan.Link link) throws Exception {
        URL u = new URL(url);
        return (HttpURLConnection) (link == null ? u.openConnection() : link.open(u));
    }

    static String http(String url, String postJson) throws Exception { return http(url, postJson, null); }

    private static String http(String url, String postJson, NetScan.Link link) throws Exception {
        HttpURLConnection c = open(url, link);
        c.setConnectTimeout(1500);
        c.setReadTimeout(2500);
        c.setRequestProperty("Connection", "close");
        if (postJson != null) {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            try (OutputStream o = c.getOutputStream()) { o.write(postJson.getBytes(StandardCharsets.UTF_8)); }
        }
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0 && b.size() < 200000) b.write(buf, 0, n);
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }
}
