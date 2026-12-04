package de.heimkino.fernbedienung;

import java.util.List;
import java.util.concurrent.CountDownLatch;

/** LG webOS über SSAP (WebOsClient). */
final class WebOsDriver implements TvDriver {
    private final WebOsClient lg;
    private final String key;
    private boolean playing = true;

    WebOsDriver(String host, String clientKey) {
        lg = new WebOsClient(host);
        key = clientKey;
    }

    @Override public String kind() { return "LG webOS"; }
    @Override public String host() { return lg.host(); }
    @Override public boolean isConnected() { return lg.isConnected(); }
    @Override public void disconnect() { lg.disconnect(); }

    @Override public void run(Listener l) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        lg.connect(key, new WebOsClient.Listener() {
            public void onPairingPrompt() { l.onPairingPrompt(); }
            public void onConnected(String newKey) {
                l.onPaired(newKey);
                l.onConnected();
                l.onPowerState(true);   // erreichbar = Bildschirm an (im Standby ist ein LG nicht im Netz)
                new Thread(() -> {
                    try { l.onMacs(lg.macAddresses()); } catch (Exception ignored) {}
                }, "webos-mac").start();
            }
            public void onDisconnected(String reason) { done.countDown(); }
            public void onVolume(int volume, boolean muted) { l.onVolume(volume, muted); }
        });
        done.await();
    }

    @Override public void key(int code) throws Exception {
        switch (code) {
            case KEY_VOL_UP: lg.volumeUp(); return;
            case KEY_VOL_DOWN: lg.volumeDown(); return;
            case KEY_MUTE: lg.toggleMute(); return;
            case KEY_POWER:
                // Einschalten geht beim LG nur per Wake-on-LAN (macht die App, wenn er nicht verbunden ist).
                // Der LG schließt die Verbindung beim Ausschalten nicht sauber → selbst trennen.
                try { lg.powerOff(); } finally { Thread.sleep(300); lg.disconnect(); }
                return;
            case KEY_CH_UP: lg.channelUp(); return;
            case KEY_CH_DOWN: lg.channelDown(); return;
            case KEY_PLAY_PAUSE: lg.button(playing ? "PAUSE" : "PLAY"); playing = !playing; return;
            case KEY_BACK: {
                // Das Eingangs-Menü (Home Dashboard) reagiert nicht auf BACK, nur auf EXIT (am LG getestet)
                String fg = "";
                try { fg = lg.foregroundApp(); } catch (Exception ignored) {}
                lg.button("com.webos.app.homeconnect".equals(fg) ? "EXIT" : "BACK");
                return;
            }
            default:
                String b = button(code);
                if (b != null) lg.button(b);
        }
    }

    private static String button(int code) {
        switch (code) {
            case KEY_UP: return "UP";
            case KEY_DOWN: return "DOWN";
            case KEY_LEFT: return "LEFT";
            case KEY_RIGHT: return "RIGHT";
            case KEY_OK: return "ENTER";
            case KEY_BACK: return "BACK";
            case KEY_HOME: return "HOME";
            case KEY_MENU: return "MENU";
            case KEY_INFO: return "INFO";
            case KEY_SETTINGS: return "QMENU";
            case KEY_INPUT: return "INPUT_HUB";
            default: return null;
        }
    }

    @Override public void app(String app) throws Exception {
        String id;
        switch (app) {
            case APP_NETFLIX: id = "netflix"; break;
            case APP_PRIME: id = "amazon"; break;
            case APP_YOUTUBE: id = "youtube.leanback.v4"; break;
            case APP_DISNEY: id = "com.disney.disneyplus-prod"; break;
            default: id = app;
        }
        lg.launch(id);
    }

    /** Bei genau einem LG im Netz (offener Port 3001) dessen Adresse. */
    @Override public String findTv(String oldHost) {
        String prefix = NetScan.prefixOf(oldHost);
        if (prefix == null) return null;
        List<String[]> hits = NetScan.scan(prefix, new int[]{3001}, 600);
        hits.removeIf(h -> h[0].equals(oldHost));
        return hits.size() == 1 ? hits.get(0)[0] : null;
    }
}
