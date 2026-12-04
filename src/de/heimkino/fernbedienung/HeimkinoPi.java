package de.heimkino.fernbedienung;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Heimkino-Dienst auf dem Pi: Ausschalt-Timer und „Alles aus“. */
final class HeimkinoPi {

    static final class Status {
        long offAt;          // 0 = kein Timer
        String offAtText = "";
        int remainingS;
    }

    private final String base;

    HeimkinoPi(String host) { base = "http://" + host + "/heimkino/"; }

    private JSONObject req(String path, boolean post) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        c.setConnectTimeout(3000);
        c.setReadTimeout(6000);
        c.setUseCaches(false);
        c.setRequestProperty("Connection", "close");
        if (post) {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(0);
        }
        try {
            int code = c.getResponseCode();
            InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            if (in != null) try (InputStream s = in) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = s.read(buf)) > 0) b.write(buf, 0, n);
            }
            JSONObject j = new JSONObject(new String(b.toByteArray(), StandardCharsets.UTF_8));
            if (code >= 400) throw new IOException(j.optString("error", "HTTP " + code));
            return j;
        } finally {
            c.disconnect();
        }
    }

    private static Status parse(JSONObject j) {
        Status s = new Status();
        s.offAt = j.isNull("off_at") ? 0 : (long) j.optDouble("off_at", 0);
        s.offAtText = j.isNull("off_at_text") ? "" : j.optString("off_at_text");
        s.remainingS = j.isNull("remaining_s") ? 0 : j.optInt("remaining_s");
        return s;
    }

    Status status() throws Exception { return parse(req("status", false)); }

    Status timerMinutes(int m) throws Exception { return parse(req("timer?minuten=" + m, true)); }

    Status timerAt(int h, int m) throws Exception {
        return parse(req(String.format(java.util.Locale.ROOT, "timer?um=%02d:%02d", h, m), true));
    }

    Status stop() throws Exception { return parse(req("timer/stopp", true)); }

    void allOff() throws Exception { req("aus", true); }
}
