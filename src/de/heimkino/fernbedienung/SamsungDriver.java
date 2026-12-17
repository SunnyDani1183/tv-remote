package de.heimkino.fernbedienung;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

/**
 * Samsung Tizen (ab 2016) über die lokale Remote-WebSocket-API.
 * Steuerung: wss://IP:8002/api/v2/channels/samsung.remote.control?name=<base64>&token=<token>.
 * Beim ersten Verbinden fragt der Fernseher, ob die App ihn steuern darf; danach liefert er einen Token,
 * mit dem es ohne Nachfrage geht (pro Adresse gespeichert, wie der LG-Schlüssel).
 * Geräte-Infos (MAC, PowerState) und App-Start über die REST-Schnittstelle auf Port 8001.
 * Nicht an einem echten Samsung getestet (kein Testgerät).
 */
final class SamsungDriver implements TvDriver {
    private static final String NAME = Base64.getEncoder().encodeToString("TV Remote".getBytes(StandardCharsets.UTF_8));

    private final String host;
    private final String token;
    private volatile WebSocket ws;
    private volatile boolean running;
    private volatile boolean standby;
    private volatile List<String> macs = new ArrayList<>();
    private boolean playing = true;

    SamsungDriver(String host, String token) {
        this.host = host;
        this.token = token == null ? "" : token;
    }

    @Override public String kind() { return "Samsung Tizen"; }
    @Override public String host() { return host; }
    @Override public boolean isConnected() { return running; }

    @Override public void disconnect() {
        running = false;
        WebSocket s = ws;
        if (s != null) s.close();
    }

    @Override public void run(Listener l) throws Exception {
        Map<String, Object> info = deviceInfo();   // wirft, wenn der Fernseher nicht erreichbar ist
        readInfo(info, l);

        String q = "?name=" + URLEncoder.encode(NAME, "UTF-8");
        WebSocket s;
        try {
            s = WebSocket.connect("wss://" + host + ":8002/api/v2/channels/samsung.remote.control" + q
                    + (token.isEmpty() ? "" : "&token=" + URLEncoder.encode(token, "UTF-8")), 4000);
        } catch (Exception e) {
            s = WebSocket.connect("ws://" + host + ":8001/api/v2/channels/samsung.remote.control" + q, 4000);   // ältere Geräte ohne Token
        }
        ws = s;
        // Auf ms.channel.connect warten. Kommt es nicht sofort, zeigt der Fernseher die Abfrage „Zulassen“.
        String newToken = null;
        boolean prompted = false;
        long deadline = System.currentTimeMillis() + 60000;
        try {
            s.setReadTimeout(1500);
            while (true) {
                if (System.currentTimeMillis() > deadline) throw new IOException("Keine Bestätigung am Fernseher");
                String txt;
                try {
                    txt = s.readText();
                } catch (SocketTimeoutException te) {
                    if (!prompted) { prompted = true; l.onPairingPrompt(); s.setReadTimeout(5000); }
                    continue;
                }
                Map<String, Object> m = Json.obj(Json.parse(txt));
                String ev = Json.str(m, "event");
                if ("ms.channel.connect".equals(ev)) { newToken = Json.str(Json.obj(m.get("data")), "token"); break; }
                if ("ms.channel.unauthorized".equals(ev)) throw new IOException("Samsung lehnt ab (am Fernseher nicht zugelassen)");
                if ("ms.channel.timeOut".equals(ev)) throw new IOException("Keine Bestätigung am Fernseher");
            }
            s.setReadTimeout(0);
        } catch (Exception e) {
            s.close();
            throw e;
        }

        running = true;
        if (newToken != null && !newToken.isEmpty()) l.onPaired(newToken);
        l.onConnected();
        l.onPowerState(!standby);
        if (!macs.isEmpty()) l.onMacs(macs);

        // Zustand regelmäßig per REST abfragen: Standby erkennen und tote Verbindungen trennen
        CountDownLatch done = new CountDownLatch(1);
        final WebSocket sock = s;
        Thread poll = new Thread(() -> {
            int fails = 0;
            while (running && done.getCount() > 0) {
                try { Thread.sleep(5000); } catch (InterruptedException e) { return; }
                try {
                    boolean was = standby;
                    readInfo(deviceInfo(), null);
                    fails = 0;
                    if (was != standby) l.onPowerState(!standby);
                } catch (Exception e) {
                    if (++fails >= 2) { disconnect(); return; }
                }
            }
        }, "samsung-poll");
        poll.setDaemon(true);
        poll.start();

        try {
            while (true) sock.readText();   // Nachrichten des Fernsehers werden nicht gebraucht
        } catch (Exception ignored) {
        } finally {
            running = false;
            done.countDown();
            poll.interrupt();
            sock.close();
        }
    }

    private Map<String, Object> deviceInfo() throws Exception {
        return Json.obj(Json.parse(DeviceFinder.http("http://" + host + ":8001/api/v2/", null)));
    }

    /** PowerState („on“/„standby“, ab 2018) und MAC aus /api/v2/ übernehmen. */
    private void readInfo(Map<String, Object> info, Listener l) {
        Map<String, Object> dev = Json.obj(info.get("device"));
        standby = "standby".equalsIgnoreCase(Json.str(dev, "PowerState"));
        String mac = Json.str(dev, "wifiMac").toLowerCase();
        if (mac.matches("([0-9a-f]{2}[:-]){5}[0-9a-f]{2}")) {
            List<String> l2 = new ArrayList<>();
            l2.add(mac);
            macs = l2;
        }
    }

    @Override public void key(int code) throws Exception {
        if (code == KEY_POWER) { power(); return; }
        if (code == KEY_PLAY_PAUSE) { send(playing ? "KEY_PAUSE" : "KEY_PLAY"); playing = !playing; return; }
        String k = keyName(code);
        if (k != null) send(k);
    }

    /** An/aus: Im Netz-Standby nimmt der Fernseher KEY_POWER an; reicht das nicht, per Wake-on-LAN wecken. */
    private void power() throws Exception {
        if (standby) {
            send("KEY_POWER");
            Thread.sleep(2500);
            try { readInfo(deviceInfo(), null); } catch (Exception ignored) {}
            if (standby && !macs.isEmpty()) NetScan.wakeOnLan(macs, host);
        } else {
            send("KEY_POWER");
            Thread.sleep(300);
            disconnect();   // wie beim LG: nach dem Ausschalten neu verbinden, der Zustand kommt dann per REST
        }
    }

    private void send(String samsungKey) throws IOException {
        WebSocket s = ws;
        if (s == null || !running) throw new IOException("Samsung nicht verbunden");
        s.sendText(Json.write(Json.map("method", "ms.remote.control", "params", Json.map(
                "Cmd", "Click", "DataOfCmd", samsungKey, "Option", "false", "TypeOfRemote", "SendRemoteKey"))));
    }

    static String keyName(int code) {
        switch (code) {
            case KEY_UP: return "KEY_UP";
            case KEY_DOWN: return "KEY_DOWN";
            case KEY_LEFT: return "KEY_LEFT";
            case KEY_RIGHT: return "KEY_RIGHT";
            case KEY_OK: return "KEY_ENTER";
            case KEY_BACK: return "KEY_RETURN";
            case KEY_HOME: return "KEY_HOME";
            case KEY_MENU: return "KEY_MENU";
            case KEY_INFO: return "KEY_INFO";
            case KEY_SETTINGS: return "KEY_TOOLS";
            case KEY_INPUT: return "KEY_SOURCE";
            case KEY_VOL_UP: return "KEY_VOLUP";
            case KEY_VOL_DOWN: return "KEY_VOLDOWN";
            case KEY_MUTE: return "KEY_MUTE";
            case KEY_CH_UP: return "KEY_CHUP";
            case KEY_CH_DOWN: return "KEY_CHDOWN";
            case KEY_POWER: return "KEY_POWER";
            default: return null;
        }
    }

    /** Tizen-App-IDs; bei mehreren wird die erste gestartet, die der Fernseher kennt. */
    static String[] appIds(String app) {
        switch (app) {
            case APP_NETFLIX: return new String[]{"3201907018807", "11101200001"};
            case APP_PRIME: return new String[]{"3201910019365", "3201512006785"};
            case APP_YOUTUBE: return new String[]{"111299001912"};
            case APP_DISNEY: return new String[]{"3201901017640"};
            default: return new String[]{app};
        }
    }

    @Override public void app(String app) throws Exception {
        String[] ids = appIds(app);
        // 1. REST-Schnittstelle (POST startet die App, 404 = nicht installiert)
        for (String id : ids) {
            try { DeviceFinder.http("http://" + host + ":8001/api/v2/applications/" + id, ""); return; }
            catch (Exception ignored) {}
        }
        // 2. Neuere Modelle sperren REST teilweise: Start über den WebSocket
        WebSocket s = ws;
        if (s == null || !running) throw new IOException("Samsung nicht verbunden");
        s.sendText(Json.write(Json.map("method", "ms.channel.emit", "params", Json.map(
                "event", "ed.apps.launch", "to", "host",
                "data", Json.map("appId", ids[0], "action_type", "DEEP_LINK")))));
    }

    /** Bei genau einem Samsung im Netz (offener Port 8002) dessen Adresse. */
    @Override public String findTv(String oldHost) {
        String prefix = NetScan.prefixOf(oldHost);
        if (prefix == null) return null;
        List<String[]> hits = NetScan.scan(prefix, new int[]{8002}, 600);
        hits.removeIf(h -> h[0].equals(oldHost));
        return hits.size() == 1 ? hits.get(0)[0] : null;
    }
}
