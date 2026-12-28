package de.heimkino.fernbedienung;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Zugriff auf den Enigma2-Receiver (SF8008) über die OpenWebif-API. */
class OpenWebif {

    // Enigma2-Tastencodes (Linux input codes)
    static final int UP = 103, DOWN = 108, LEFT = 105, RIGHT = 106, OK = 352, EXIT = 174, MENU = 139,
            EPG = 365, INFO = 358, CH_UP = 402, CH_DOWN = 403, RED = 398, GREEN = 399, YELLOW = 400,
            BLUE = 401, TEXT = 388, AUDIO = 392, SUBTITLE = 370, PVR = 393, RECORD = 167, STOP = 128,
            PLAYPAUSE = 164, REWIND = 168, FASTFORWARD = 208, TV = 377;

    static int digit(int d) { return d == 0 ? 11 : d + 1; }

    static final class Channel {
        final String ref, name;
        String now = "", next = "";
        long nowBegin, nextBegin;
        int nowDur;
        Channel(String ref, String name) { this.ref = ref; this.name = name; }
    }

    /** Eine Sendung aus dem EPG. Zeiten in Sekunden seit 1970. */
    static final class Event {
        int id;
        String ref = "", title = "", shortdesc = "", longdesc = "", genre = "";
        long begin;
        int dur;
        long end() { return begin + dur; }
    }

    /** Geplante Aufnahme. */
    static final class Timer {
        String ref = "", name = "";
        long begin, end;
        int eit;
    }

    static final class Current {
        boolean standby;
        String name = "", title = "", ref = "";
    }

    /** Der Receiver verlangt eine Anmeldung (HTTP 401): Benutzer/Passwort fehlen oder sind falsch. */
    static final class AuthException extends IOException {
        AuthException() { super("HTTP 401"); }
    }

    private final String base;
    private final String auth;   // Wert für „Authorization“ oder null

    OpenWebif(String host) { this(host, "", ""); }

    /** Mit Anmeldung (OpenWebif mit Passwortschutz); leerer Benutzer = ohne. */
    OpenWebif(String host, String user, String password) {
        base = "http://" + host;
        auth = basicAuth(user, password);
    }

    static String basicAuth(String user, String password) {
        if (user == null || user.isEmpty()) return null;
        return "Basic " + java.util.Base64.getEncoder().encodeToString(
                (user + ":" + (password == null ? "" : password)).getBytes(StandardCharsets.UTF_8));
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    byte[] getBytes(String path) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        c.setConnectTimeout(3000);
        c.setReadTimeout(8000);
        c.setUseCaches(false);
        // Keine Wiederverwendung: Der Receiver schließt ruhende Verbindungen still,
        // eine wiederverwendete tote Verbindung bremst den nächsten Befehl um Sekunden.
        c.setRequestProperty("Connection", "close");
        if (auth != null) c.setRequestProperty("Authorization", auth);
        try {
            if (c.getResponseCode() == 401) throw new AuthException();
        } catch (IOException e) {
            c.disconnect();
            throw e;
        }
        try (InputStream in = c.getInputStream()) {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            return b.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    private JSONObject get(String path) throws Exception {
        return new JSONObject(new String(getBytes(path), StandardCharsets.UTF_8));
    }

    void key(int code) throws Exception { get("/api/remotecontrol?command=" + code); }

    void togglePower() throws Exception { get("/api/powerstate?newstate=0"); }

    void zap(String ref) throws Exception {
        if (get("/api/powerstate").optBoolean("instandby")) get("/api/powerstate?newstate=4");
        get("/api/zap?sRef=" + enc(ref));
    }

    /** Sendungstitel. Fehlen die Programmdaten, meldet OpenWebif je nach Version „N/A“ oder „None“: dann leer. */
    private static String title(JSONObject o) {
        String t = o.optString("title").trim();
        return "N/A".equals(t) || "None".equals(t) ? "" : t;
    }

    Current current() throws Exception {
        Current r = new Current();
        r.standby = get("/api/powerstate").optBoolean("instandby");
        if (!r.standby) {
            JSONObject j = get("/api/getcurrent");
            JSONObject info = j.optJSONObject("info");
            JSONObject now = j.optJSONObject("now");
            if (info != null) { r.name = info.optString("name"); r.ref = info.optString("ref"); }
            if (now != null) r.title = title(now);
        }
        return r;
    }

    /** Liste von {Referenz, Name}. */
    List<String[]> bouquets() throws Exception {
        JSONArray a = get("/api/bouquets").getJSONArray("bouquets");
        List<String[]> r = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONArray b = a.getJSONArray(i);
            r.add(new String[]{b.getString(0), b.getString(1)});
        }
        return r;
    }

    List<Channel> channels(String bouquetRef) throws Exception {
        JSONArray s = get("/api/getservices?sRef=" + enc(bouquetRef)).optJSONArray("services");
        List<Channel> r = new ArrayList<>();
        Map<String, Channel> byRef = new HashMap<>();
        if (s != null) for (int i = 0; i < s.length(); i++) {
            JSONObject o = s.getJSONObject(i);
            String ref = o.optString("servicereference");
            if (ref.startsWith("1:64:") || ref.isEmpty()) continue; // Trennzeilen
            Channel c = new Channel(ref, o.optString("servicename"));
            r.add(c);
            byRef.put(ref, c);
        }
        try {
            // Jetzt & Danach: pro Sender kommen zwei Einträge hintereinander
            JSONArray ev = get("/api/epgnownext?bRef=" + enc(bouquetRef)).optJSONArray("events");
            if (ev != null) for (int i = 0; i < ev.length(); i++) {
                JSONObject e = ev.getJSONObject(i);
                Channel c = byRef.get(e.optString("sref"));
                String title = title(e);
                if (c == null || title.isEmpty()) continue;
                long begin = e.optLong("begin_timestamp");
                if (c.now.isEmpty()) {
                    c.now = title; c.nowBegin = begin; c.nowDur = e.optInt("duration_sec");
                } else if (c.next.isEmpty() && begin > c.nowBegin) {
                    c.next = title; c.nextBegin = begin;
                }
            }
        } catch (Exception ignored) { /* EPG ist optional */ }
        return r;
    }

    List<Event> epg(String ref) throws Exception {
        JSONArray a = get("/api/epgservice?sRef=" + enc(ref)).optJSONArray("events");
        List<Event> r = new ArrayList<>();
        if (a != null) for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            Event e = new Event();
            e.id = o.optInt("id");
            e.ref = o.optString("sref", ref);
            e.title = title(o);
            e.shortdesc = o.optString("shortdesc");
            e.longdesc = o.optString("longdesc");
            e.genre = o.optString("genre");
            e.begin = o.optLong("begin_timestamp");
            e.dur = o.optInt("duration_sec");
            if (!e.title.isEmpty()) r.add(e);
        }
        return r;
    }

    List<Timer> timers() throws Exception {
        JSONArray a = get("/api/timerlist").optJSONArray("timers");
        List<Timer> r = new ArrayList<>();
        if (a != null) for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            Timer t = new Timer();
            t.ref = o.optString("serviceref");
            t.name = o.optString("name");
            t.begin = o.optLong("begin");
            t.end = o.optLong("end");
            t.eit = o.optInt("eit");
            r.add(t);
        }
        return r;
    }

    /** Legt eine Aufnahme für die Sendung an. Liefert die Meldung des Receivers. */
    String addTimer(Event e) throws Exception {
        JSONObject r = get("/api/timeraddbyeventid?sRef=" + enc(e.ref) + "&eventid=" + e.id);
        if (!r.optBoolean("result")) throw new Exception(r.optString("message", "Aufnahme konnte nicht angelegt werden"));
        return r.optString("message");
    }

    void deleteTimer(Timer t) throws Exception {
        JSONObject r = get("/api/timerdelete?sRef=" + enc(t.ref) + "&begin=" + t.begin + "&end=" + t.end);
        if (!r.optBoolean("result")) throw new Exception(r.optString("message", "Aufnahme konnte nicht gelöscht werden"));
    }

    /** Adresse des Live-Streams (Enigma2-Streamserver, Port 8001). Ohne Anmeldedaten. */
    static String streamUrl(String host, String ref) {
        return "http://" + host.replaceFirst(":\\d+$", "") + ":8001/"
                + enc(ref).replace("%3A", ":").replace("+", "%20");
    }

    static String piconPath(String ref) {
        String r = ref;
        while (r.endsWith(":")) r = r.substring(0, r.length() - 1);
        int cut = nthIndex(r, ':', 10); // nur die ersten 10 Felder
        if (cut > 0) r = r.substring(0, cut);
        return "/picon/" + r.replace(':', '_') + ".png";
    }

    private static int nthIndex(String s, char c, int n) {
        int idx = -1;
        for (int i = 0; i < n; i++) { idx = s.indexOf(c, idx + 1); if (idx < 0) return -1; }
        return idx;
    }
}
