package de.heimkino.fernbedienung;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Sony HT-A9 über die Sony Audio Control API (JSON-RPC, Port 10000). */
final class SonyAudio {

    static final String IN_TV = "extInput:tv", IN_HDMI1 = "extInput:hdmi?port=1", IN_BT = "extInput:btAudio";

    static final class State {
        boolean on, muted, soundFieldAvailable;
        int volume = -1, sub = -1, rear = -1, avSync = -1;
        String input = "", soundField = "", night = "", voice = "", enhancer = "";
    }

    private final String base;

    SonyAudio(String host) { base = "http://" + host + ":10000/sony/"; }

    private JSONObject call(String service, String method, JSONObject param, String version) throws Exception {
        JSONObject body = new JSONObject();
        body.put("id", 1);
        body.put("method", method);
        JSONArray params = new JSONArray();
        if (param != null) params.put(param);
        body.put("params", params);
        body.put("version", version);
        HttpURLConnection c = (HttpURLConnection) new URL(base + service).openConnection();
        c.setConnectTimeout(3000);
        c.setReadTimeout(6000);
        c.setUseCaches(false);
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("Connection", "close");
        try {
            try (OutputStream o = c.getOutputStream()) { o.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            }
            JSONObject r = new JSONObject(new String(b.toByteArray(), StandardCharsets.UTF_8));
            if (r.has("error")) throw new IOException("HT-A9: " + r.get("error"));
            return r;
        } finally {
            c.disconnect();
        }
    }

    private static JSONObject obj(Object... kv) throws Exception {
        JSONObject o = new JSONObject();
        for (int i = 0; i < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]);
        return o;
    }

    void volumeStep(int steps) throws Exception {
        if (steps == 0) return;
        call("audio", "setAudioVolume", obj("volume", (steps > 0 ? "+" : "") + steps, "output", ""), "1.1");
    }

    void toggleMute() throws Exception {
        call("audio", "setAudioMute", obj("mute", "toggle", "output", ""), "1.1");
    }

    void power(boolean on) throws Exception {
        call("system", "setPowerStatus", obj("status", on ? "active" : "standby"), "1.1");
    }

    void input(String uri) throws Exception {
        call("avContent", "setPlayContent", obj("uri", uri, "output", ""), "1.2");
    }

    void sound(String target, String value) throws Exception {
        JSONArray s = new JSONArray();
        s.put(obj("target", target, "value", value));
        call("audio", "setSoundSettings", obj("settings", s), "1.1");
    }

    State state() throws Exception {
        State st = new State();
        JSONObject p = call("system", "getPowerStatus", null, "1.1").getJSONArray("result").getJSONObject(0);
        st.on = "active".equals(p.optString("status"));
        if (!st.on) return st;
        try {
            JSONObject v = call("audio", "getVolumeInformation", obj("output", ""), "1.1")
                    .getJSONArray("result").getJSONArray(0).getJSONObject(0);
            st.volume = v.optInt("volume", -1);
            st.muted = "on".equals(v.optString("mute"));
        } catch (Exception ignored) {}
        try {
            JSONObject c = call("avContent", "getPlayingContentInfo", obj("output", ""), "1.2")
                    .getJSONArray("result").getJSONArray(0).getJSONObject(0);
            st.input = c.optString("source", c.optString("uri"));
        } catch (Exception ignored) {}
        try {
            JSONArray a = call("audio", "getSoundSettings", obj("target", ""), "1.1")
                    .getJSONArray("result").getJSONArray(0);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String cur = o.optString("currentValue");
                switch (o.optString("target")) {
                    case "soundField": st.soundField = cur; st.soundFieldAvailable = o.optBoolean("isAvailable"); break;
                    case "nightMode": st.night = cur; break;
                    case "voice": st.voice = cur; break;
                    case "soundEnhancer": st.enhancer = cur; break;
                    case "subwooferLevel": st.sub = parseInt(cur); break;
                    case "rearspeakerLevel": st.rear = parseInt(cur); break;
                    case "avSyncMs": st.avSync = parseInt(cur); break;
                    default: break;
                }
            }
        } catch (Exception ignored) {}
        return st;
    }

    private static int parseInt(String s) {
        try { return (int) Math.round(Double.parseDouble(s)); } catch (Exception e) { return -1; }
    }
}
