package de.heimkino.fernbedienung;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * LG webOS (SSAP über WebSocket, Port 3001 TLS bzw. 3000).
 * Ablauf: verbinden → „register“ (beim ersten Mal muss man am Fernseher „Zulassen“ drücken, danach
 * gibt es einen client-key, mit dem es ohne Nachfrage geht) → Anfragen per URI.
 * Tasten wie Steuerkreuz/OK/Zurück laufen über einen zweiten WebSocket („pointer input socket“).
 */
public final class WebOsClient {

    public interface Listener {
        /** Erste Kopplung: Der Fernseher zeigt eine Anfrage, die man mit der TV-Fernbedienung bestätigen muss. */
        void onPairingPrompt();
        void onConnected(String clientKey);
        void onDisconnected(String reason);
        void onVolume(int volume, boolean muted);
    }

    private final String host;
    private WebSocket ws, pointer;
    private Thread reader;
    private volatile boolean running;
    private final AtomicInteger ids = new AtomicInteger();
    private final Map<String, LinkedBlockingQueue<Map<String, Object>>> pending = new ConcurrentHashMap<>();
    private volatile boolean muted;
    private volatile int volume = -1;

    public WebOsClient(String host) { this.host = host; }

    public String host() { return host; }
    public boolean isConnected() { return running; }
    public boolean isMuted() { return muted; }
    public int volume() { return volume; }

    /** Verbindet und meldet sich an. Blockiert bis zur Anmeldung (bei Erstkopplung bis zu 60 s). */
    public void connect(String clientKey, Listener l) throws Exception {
        WebSocket s;
        try {
            s = WebSocket.connect("wss://" + host + ":3001/", 4000);
        } catch (Exception e) {
            s = WebSocket.connect("ws://" + host + ":3000/", 4000);   // ältere Geräte
        }
        ws = s;
        Map<String, Object> payload = manifest();
        if (clientKey != null && !clientKey.isEmpty()) payload.put("client-key", clientKey);
        ws.sendText(Json.write(Json.map("type", "register", "id", "register_0", "payload", payload)));
        // Auf „registered“ warten; dazwischen kann „response“ mit pairingType PROMPT kommen
        long deadline = System.currentTimeMillis() + 60000;
        String key = null;
        while (System.currentTimeMillis() < deadline) {
            Map<String, Object> m = Json.obj(Json.parse(ws.readText()));
            String type = Json.str(m, "type");
            if ("registered".equals(type)) { key = Json.str(Json.obj(m.get("payload")), "client-key"); break; }
            if ("response".equals(type) && "PROMPT".equals(Json.str(Json.obj(m.get("payload")), "pairingType"))) l.onPairingPrompt();
            if ("error".equals(type)) { ws.close(); throw new IOException("LG lehnt ab: " + Json.str(m, "error")); }
        }
        if (key == null) { ws.close(); throw new IOException("Keine Bestätigung am Fernseher"); }
        running = true;
        final WebSocket sock = ws;
        reader = new Thread(() -> readLoop(sock, l), "webos-reader");
        reader.setDaemon(true);
        reader.start();
        l.onConnected(key);
        try { subscribe("ssap://audio/getVolume", null); } catch (Exception ignored) {}
    }

    private void readLoop(WebSocket sock, Listener l) {
        String reason = "getrennt";
        try {
            while (true) {
                Map<String, Object> m = Json.obj(Json.parse(sock.readText()));
                String id = Json.str(m, "id");
                Map<String, Object> p = Json.obj(m.get("payload"));
                if (id.startsWith("sub_vol")) {
                    // webOS 5 liefert volumeStatus, ältere Geräte volume/muted direkt
                    Map<String, Object> vs = p.containsKey("volumeStatus") ? Json.obj(p.get("volumeStatus")) : p;
                    if (vs.get("volume") instanceof Number) volume = ((Number) vs.get("volume")).intValue();
                    Object mu = vs.containsKey("muteStatus") ? vs.get("muteStatus") : vs.get("muted");
                    if (mu instanceof Boolean) muted = (Boolean) mu;
                    l.onVolume(volume, muted);
                    continue;
                }
                LinkedBlockingQueue<Map<String, Object>> q = pending.get(id);
                if (q != null) q.offer(m);
            }
        } catch (Exception e) {
            reason = String.valueOf(e.getMessage());
        } finally {
            running = false;
            closePointer();
            l.onDisconnected(reason);
        }
    }

    private void subscribe(String uri, Map<String, Object> payload) throws IOException {
        Map<String, Object> msg = Json.map("type", "subscribe", "id", "sub_vol_" + ids.incrementAndGet(), "uri", uri);
        if (payload != null) msg.put("payload", payload);
        ws.sendText(Json.write(msg));
    }

    /** Anfrage senden und auf Antwort warten. Liefert die payload. */
    public Map<String, Object> request(String uri, Map<String, Object> payload) throws Exception {
        if (!running) throw new IOException("LG nicht verbunden");
        String id = "req_" + ids.incrementAndGet();
        LinkedBlockingQueue<Map<String, Object>> q = new LinkedBlockingQueue<>();
        pending.put(id, q);
        try {
            Map<String, Object> msg = Json.map("type", "request", "id", id, "uri", uri);
            if (payload != null) msg.put("payload", payload);
            ws.sendText(Json.write(msg));
            Map<String, Object> r = q.poll(6, TimeUnit.SECONDS);
            if (r == null) {
                disconnect();   // Verbindung ist tot (z. B. LG ausgeschaltet ohne sauberes Trennen)
                throw new IOException("Keine Antwort vom LG");
            }
            if ("error".equals(Json.str(r, "type"))) throw new IOException("LG: " + Json.str(r, "error"));
            return Json.obj(r.get("payload"));
        } finally {
            pending.remove(id);
        }
    }

    /** Taste über den Pointer-Socket, Namen wie UP, DOWN, LEFT, RIGHT, ENTER, BACK, HOME, MENU, INFO, RED … */
    public synchronized void button(String name) throws Exception {
        if (pointer == null) {
            String path = Json.str(request("ssap://com.webos.service.networkinput/getPointerInputSocket", null), "socketPath");
            if (path.isEmpty()) throw new IOException("LG liefert keinen Tasten-Kanal");
            pointer = WebSocket.connect(path, 4000);
            final WebSocket p = pointer;
            Thread t = new Thread(() -> {   // Antworten des Pointer-Sockets verwerfen, Schließen erkennen
                try { while (true) p.readText(); } catch (Exception e) { synchronized (WebOsClient.this) { if (pointer == p) pointer = null; } }
            }, "webos-pointer");
            t.setDaemon(true);
            t.start();
        }
        pointer.sendText("type:button\nname:" + name + "\n\n");
    }

    private synchronized void closePointer() {
        if (pointer != null) { pointer.close(); pointer = null; }
    }

    /** MAC-Adressen (LAN und WLAN) des Fernsehers, für das Einschalten per Wake-on-LAN. */
    public java.util.List<String> macAddresses() throws Exception {
        Map<String, Object> p = request("ssap://com.webos.service.connectionmanager/getinfo", null);
        java.util.List<String> r = new java.util.ArrayList<>();
        for (String k : new String[]{"wiredInfo", "wifiInfo"}) {
            String mac = Json.str(Json.obj(p.get(k)), "macAddress");
            if (mac.matches("([0-9a-fA-F]{2}[:-]){5}[0-9a-fA-F]{2}")) r.add(mac.toLowerCase());
        }
        return r;
    }

    /** App im Vordergrund, z. B. com.webos.app.livetv oder com.webos.app.homeconnect (Eingangs-Menü). */
    public String foregroundApp() throws Exception {
        return Json.str(request("ssap://com.webos.applicationManager/getForegroundAppInfo", null), "appId");
    }

    public void volumeUp() throws Exception { request("ssap://audio/volumeUp", null); }
    public void volumeDown() throws Exception { request("ssap://audio/volumeDown", null); }
    public void toggleMute() throws Exception { request("ssap://audio/setMute", Json.map("mute", !muted)); }
    public void powerOff() throws Exception { request("ssap://system/turnOff", null); }
    public void launch(String appId) throws Exception { request("ssap://system.launcher/launch", Json.map("id", appId)); }
    public void toast(String text) throws Exception { request("ssap://system.notifications/createToast", Json.map("message", text)); }
    public void channelUp() throws Exception { request("ssap://tv/channelUp", null); }
    public void channelDown() throws Exception { request("ssap://tv/channelDown", null); }
    public void switchInput(String inputId) throws Exception { request("ssap://tv/switchInput", Json.map("inputId", inputId)); }

    public void disconnect() {
        running = false;
        closePointer();
        if (ws != null) ws.close();
    }

    // ------------------------------------------------------------------ Anmelde-Manifest

    private static final List<Object> PERMISSIONS = Arrays.asList(
            "LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CLOSE", "TEST_OPEN", "TEST_PROTECTED",
            "CONTROL_AUDIO", "CONTROL_DISPLAY", "CONTROL_INPUT_JOYSTICK", "CONTROL_INPUT_MEDIA_RECORDING",
            "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_INPUT_TV", "CONTROL_POWER", "READ_APP_STATUS",
            "READ_CURRENT_CHANNEL", "READ_INPUT_DEVICE_LIST", "READ_NETWORK_STATE", "READ_RUNNING_APPS",
            "READ_TV_CHANNEL_LIST", "WRITE_NOTIFICATION_TOAST", "READ_POWER_STATE", "READ_COUNTRY_INFO",
            "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD", "READ_INSTALLED_APPS", "READ_SETTINGS");

    /** Das öffentlich bekannte Test-Manifest (wie es auch andere Open-Source-Fernbedienungen nutzen). */
    private static Map<String, Object> manifest() {
        Map<String, Object> signed = Json.map(
                "created", "20140509",
                "appId", "com.lge.test",
                "vendorId", "com.lge",
                "localizedAppNames", Json.map("", "LG Remote App", "ko-KR", "리모컨 앱", "zxx-XX", "ЛГ Rэмotэ AПП"),
                "localizedVendorNames", Json.map("", "LG Electronics"),
                "permissions", Arrays.asList("TEST_SECURE", "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD",
                        "READ_INSTALLED_APPS", "READ_LGE_SDX", "READ_NOTIFICATIONS", "SEARCH", "WRITE_SETTINGS",
                        "WRITE_NOTIFICATION_ALERT", "CONTROL_POWER", "READ_CURRENT_CHANNEL", "READ_RUNNING_APPS",
                        "READ_UPDATE_INFO", "UPDATE_FROM_REMOTE_APP", "READ_LGE_TV_INPUT_EVENTS", "READ_TV_CURRENT_TIME"),
                "serial", "2f930e2d2cfe083771f68e4fe7bb07");
        Map<String, Object> manifest = Json.map(
                "manifestVersion", 1,
                "appVersion", "1.1",
                "signed", signed,
                "permissions", PERMISSIONS,
                "signatures", Arrays.asList(Json.map("signatureVersion", 1, "signature",
                        "eyJhbGdvcml0aG0iOiJSU0EtU0hBMjU2Iiwia2V5SWQiOiJ0ZXN0LXNpZ25pbmctY2VydCIsInNpZ25hdHVyZVZlcnNpb24iOjF9"
                        + ".hrVRgjCwXVvE2OOSpDZ58hR+59aFNwYDyjQgKk3auukd7pcegmE2CzPCa0bJ0ZsRAcKkCTJrWo5iDzNhMBWRyaMOv5zWSrthlf7G128qvIlpMT0YNY+n/FaOHE73uLrS/g7swl3/qH/BGFG2Hu4RlL48eb3lLKqTt2xKHdCs6Cd4RMfJPYnzgvI4BNrFUKsjkcu+WD4OO2A27Pq1n50cMchmcaXadJhGrOqH5YmHdOCj5NSHzJYrsW0HPlpuAx/ECMeIZYDh6RMqaFM2DXzdKX9NmmyqzJ3o/0lkk/N97gfVRLW5hA29yeAwaCViZNCP8iC9aO0q9fQojoa7NQnAtw==")));
        return Json.map("forcePairing", false, "pairingType", "PROMPT", "manifest", manifest);
    }
}
