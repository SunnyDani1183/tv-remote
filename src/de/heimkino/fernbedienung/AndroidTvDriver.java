package de.heimkino.fernbedienung;

import java.io.InputStream;

/** Google TV / Android TV über das Remote Protocol v2. */
final class AndroidTvDriver implements TvDriver {
    private final AtvClient atv;
    private volatile Boolean screenOn;   // null = unbekannt

    AndroidTvDriver(String host, InputStream p12, char[] pw) throws Exception {
        atv = new AtvClient(host, p12, pw);
    }

    AtvClient client() { return atv; }

    @Override public String kind() { return "Google TV"; }
    @Override public String host() { return atv.host(); }
    @Override public boolean isConnected() { return atv.isConnected(); }
    @Override public void disconnect() { atv.disconnect(); }
    @Override public String findTv(String oldHost) { return atv.findTv(oldHost); }

    @Override public void run(Listener l) throws Exception {
        try {
            atv.runRemote(new AtvClient.Listener() {
                public void onConnected() { l.onConnected(); }
                public void onDisconnected(String reason) {}
                public void onPowerState(boolean on) { screenOn = on; l.onPowerState(on); }
                public void onVolume(int level, int max, boolean muted) { l.onVolume(level, muted); }
            });
        } catch (AtvClient.NotPairedException e) {
            throw new NotPairedException(e);
        }
    }

    @Override public void key(int keyCode) throws Exception {
        if (keyCode == KEY_POWER && Boolean.FALSE.equals(screenOn)) {
            // Viele Google-TV-Geräte (z. B. TCL) ignorieren POWER im Standby, ein App-Start weckt sie aber.
            // Danach HOME, damit man auf der Startseite landet. (Am TCL getestet.)
            atv.launchApp("https://www.youtube.com");
            for (int i = 0; i < 12 && !Boolean.TRUE.equals(screenOn); i++) Thread.sleep(500);
            Thread.sleep(1500);
            atv.sendKey(KEY_HOME);
            return;
        }
        atv.sendKey(keyCode);
    }

    @Override public void app(String app) throws Exception {
        String link;
        switch (app) {
            case APP_NETFLIX: link = "https://www.netflix.com/title"; break;
            case APP_PRIME: link = "https://app.primevideo.com"; break;
            case APP_YOUTUBE: link = "https://www.youtube.com"; break;
            case APP_DISNEY: link = "https://www.disneyplus.com"; break;
            default: link = app;
        }
        atv.launchApp(link);
    }
}
