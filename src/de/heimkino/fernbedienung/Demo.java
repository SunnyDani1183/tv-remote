package de.heimkino.fernbedienung;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;

/**
 * Demo-Modus: simulierte Geräte (Fernseher, Enigma2-Receiver mit EPG, Soundbar, Timer-Dienst),
 * damit man die App ohne eigene Geräte ausprobieren kann (Tester, Store-Prüfung, Screenshots).
 * Alle Sender und Sendungen sind frei erfunden.
 */
final class Demo {
    private Demo() {}

    // Gemeinsamer Zustand, damit „Alles aus“ und der Fernseher zusammenpassen
    static volatile boolean tvOn = true, tvMuted = false, rxStandby = false, sbOn = true;
    static volatile int tvVolume = 18;
    private static volatile TvDriver.Listener tvListener;

    private static final String[] CHANNELS = {"Eins Demo HD", "Zwei Demo HD", "Sport Arena", "Nachrichten 24",
            "Kino Plus", "Doku Welt", "Musik Live", "Kinder Kanal", "Serien Max", "Reise TV"};
    private static final int[] COLORS = {0xFF2F6FDE, 0xFFE0703A, 0xFF2FA36B, 0xFFC0392B, 0xFF8E44AD,
            0xFF16A085, 0xFFD35400, 0xFFF1C40F, 0xFF34495E, 0xFF1ABC9C};

    private static String[][] titles() {
        return T.de() ? new String[][]{
                {"Tagesmagazin", "Quiz am Abend", "Krimi: Der stille Hafen", "Spätnachrichten", "Talk um Zehn"},
                {"Heute aktuell", "Die große Show", "Kommissarin Berg", "Wetter", "Natur im Norden"},
                {"Fußball live", "Sport kompakt", "Handball: Topspiel", "Tennis-Highlights", "Motorsport"},
                {"Nachrichten", "Wirtschaft heute", "Reportage", "Wetter", "Interview"},
                {"Die letzte Reise", "Abenteuer im Eis", "Komödie: Zu Gast", "Thriller: Nachtzug", "Liebe in Paris"},
                {"Wunder der Tiefsee", "Bauwerke der Welt", "Alpen im Winter", "Leben der Wölfe", "Raumfahrt"},
                {"Charts", "Konzert am Abend", "Musik-Quiz", "Neue Hits", "Klassik"},
                {"Zeichentrick", "Wissen für Kinder", "Abenteuer-Serie", "Bastelzeit", "Sandmann"},
                {"Serie: Die Nachbarn", "Serie: Notaufnahme", "Serie: Das Café", "Sitcom", "Serie: Küstenwache"},
                {"Inseln des Südens", "Städtereise Rom", "Mit dem Zug durch Europa", "Wandern", "Küchen der Welt"}}
                : new String[][]{
                {"Daily Magazine", "Evening Quiz", "Crime: The Quiet Harbour", "Late News", "Talk at Ten"},
                {"Today", "The Big Show", "Inspector Berg", "Weather", "Nature in the North"},
                {"Football Live", "Sport Compact", "Handball: Top Match", "Tennis Highlights", "Motorsport"},
                {"News", "Business Today", "Report", "Weather", "Interview"},
                {"The Last Journey", "Adventure on Ice", "Comedy: The Guest", "Thriller: Night Train", "Love in Paris"},
                {"Wonders of the Deep Sea", "Buildings of the World", "Alps in Winter", "Life of Wolves", "Space Flight"},
                {"Charts", "Evening Concert", "Music Quiz", "New Hits", "Classical"},
                {"Cartoons", "Science for Kids", "Adventure Series", "Craft Time", "Bedtime Story"},
                {"Series: The Neighbours", "Series: Emergency Room", "Series: The Café", "Sitcom", "Series: Coast Guard"},
                {"Southern Islands", "City Trip Rome", "By Train Across Europe", "Hiking", "Kitchens of the World"}};
    }

    // ------------------------------------------------------------------ Fernseher

    static final class Tv implements TvDriver {
        private final CountDownLatch done = new CountDownLatch(1);
        private volatile boolean connected;

        @Override public String kind() { return "Demo"; }
        @Override public String host() { return "demo"; }
        @Override public boolean isConnected() { return connected; }
        @Override public String findTv(String oldHost) { return null; }
        @Override public void app(String app) {}

        @Override public void run(Listener l) throws Exception {
            tvListener = l;
            connected = true;
            l.onConnected();
            l.onPowerState(tvOn);
            l.onVolume(tvVolume, tvMuted);
            done.await();
            connected = false;
        }

        @Override public void key(int code) {
            Listener l = tvListener;
            switch (code) {
                case KEY_POWER: tvOn = !tvOn; if (l != null) l.onPowerState(tvOn); break;
                case KEY_VOL_UP: tvVolume = Math.min(100, tvVolume + 1); if (l != null) l.onVolume(tvVolume, tvMuted); break;
                case KEY_VOL_DOWN: tvVolume = Math.max(0, tvVolume - 1); if (l != null) l.onVolume(tvVolume, tvMuted); break;
                case KEY_MUTE: tvMuted = !tvMuted; if (l != null) l.onVolume(tvVolume, tvMuted); break;
                default: break;
            }
        }

        @Override public void disconnect() { done.countDown(); }
    }

    // ------------------------------------------------------------------ Receiver mit Senderliste, EPG und Aufnahmen

    static final class Receiver extends OpenWebif {
        private String current = "demo:0";
        private final List<OpenWebif.Timer> timers = new ArrayList<>();

        Receiver() { super("demo"); }

        private static int index(String ref) {
            try { return Integer.parseInt(ref.substring(ref.lastIndexOf(':') + 1).replaceAll("\\D", "")); }
            catch (Exception e) { return 0; }
        }

        @Override void key(int code) {
            int i = index(current);
            if (code == CH_UP) current = "demo:" + ((i + 1) % CHANNELS.length);
            else if (code == CH_DOWN) current = "demo:" + ((i + CHANNELS.length - 1) % CHANNELS.length);
        }

        @Override void togglePower() { rxStandby = !rxStandby; }

        @Override void zap(String ref) { current = ref; rxStandby = false; }

        @Override Current current() {
            Current c = new Current();
            c.standby = rxStandby;
            if (!rxStandby) {
                c.ref = current;
                c.name = CHANNELS[index(current)];
                OpenWebif.Event now = nowOn(index(current));
                c.title = now == null ? "" : now.title;
            }
            return c;
        }

        @Override List<String[]> bouquets() {
            List<String[]> r = new ArrayList<>();
            r.add(new String[]{"demo:fav", T.t("Favoriten (Demo)")});
            return r;
        }

        @Override List<Channel> channels(String bouquetRef) {
            List<Channel> r = new ArrayList<>();
            long now = System.currentTimeMillis() / 1000;
            for (int i = 0; i < CHANNELS.length; i++) {
                Channel c = new Channel("demo:" + i, CHANNELS[i]);
                List<OpenWebif.Event> ev = epg("demo:" + i);
                for (int k = 0; k < ev.size(); k++) {
                    OpenWebif.Event e = ev.get(k);
                    if (now >= e.begin && now < e.end()) {
                        c.now = e.title; c.nowBegin = e.begin; c.nowDur = e.dur;
                        if (k + 1 < ev.size()) { c.next = ev.get(k + 1).title; c.nextBegin = ev.get(k + 1).begin; }
                        break;
                    }
                }
                r.add(c);
            }
            return r;
        }

        private OpenWebif.Event nowOn(int i) {
            long now = System.currentTimeMillis() / 1000;
            for (OpenWebif.Event e : epg("demo:" + i)) if (now >= e.begin && now < e.end()) return e;
            return null;
        }

        /** Programm für 7 Tage ab heute 0 Uhr, pro Sender immer gleich (fester Zufalls-Startwert). */
        @Override List<Event> epg(String ref) {
            int ch = index(ref);
            String[] pool = titles()[ch % CHANNELS.length];
            Calendar c = Calendar.getInstance();
            c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
            long t = c.getTimeInMillis() / 1000;
            long end = t + 7 * 24 * 3600;
            Random rnd = new Random(1000 + ch);
            int[] lengths = {15, 30, 45, 60, 90, 105};
            List<Event> r = new ArrayList<>();
            int n = 0;
            while (t < end) {
                Event e = new Event();
                e.id = ch * 100000 + n++;
                e.ref = "demo:" + ch;
                String title;
                do { title = pool[rnd.nextInt(pool.length)]; } while (!r.isEmpty() && title.equals(r.get(r.size() - 1).title));
                e.title = title;   // nie zweimal dieselbe Sendung hintereinander
                e.shortdesc = T.de() ? "Demo-Sendung" : "Demo programme";
                e.longdesc = T.de() ? "Diese Sendung ist frei erfunden und gehört zum Demo-Modus der App."
                        : "This programme is made up and part of the app's demo mode.";
                e.genre = "";
                e.begin = t;
                e.dur = lengths[rnd.nextInt(lengths.length)] * 60;
                t += e.dur;
                r.add(e);
            }
            return r;
        }

        @Override synchronized List<Timer> timers() { return new ArrayList<>(timers); }

        @Override synchronized String addTimer(Event e) {
            Timer t = new Timer();
            t.ref = e.ref; t.name = e.title; t.begin = e.begin; t.end = e.end(); t.eit = e.id;
            timers.add(t);
            return "ok";
        }

        @Override synchronized void deleteTimer(Timer t) { timers.removeIf(x -> x.eit == t.eit); }

        /** Senderlogos: farbige Kachel mit Kürzel, selbst gezeichnet. */
        @Override byte[] getBytes(String path) throws IOException {
            int i = index(path.replace(".png", ""));
            Bitmap b = Bitmap.createBitmap(220, 132, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(COLORS[i % COLORS.length]);
            cv.drawRoundRect(new RectF(8, 10, 212, 122), 22, 22, p);
            p.setColor(Color.WHITE);
            p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            p.setTextSize(56);
            p.setTextAlign(Paint.Align.CENTER);
            String[] w = CHANNELS[i % CHANNELS.length].split(" ");
            String abbr = (w[0].substring(0, 1) + (w.length > 1 ? w[1].substring(0, 1) : "")).toUpperCase();
            cv.drawText(abbr, 110, 86, p);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
            return out.toByteArray();
        }
    }

    // ------------------------------------------------------------------ Soundbar

    static final class Soundbar extends SonyAudio {
        private int volume = 22, sub = 6, rear = 8, avSync = 0;
        private boolean muted;
        private String input = IN_TV, field = "cinemaStudio", night = "off", voice = "on", enhancer = "on";

        Soundbar() { super("demo"); }

        @Override synchronized void volumeStep(int steps) { volume = Math.max(0, Math.min(100, volume + steps)); }
        @Override synchronized void toggleMute() { muted = !muted; }
        @Override void power(boolean on) { sbOn = on; }
        @Override synchronized void input(String uri) { input = uri; }

        @Override synchronized void sound(String target, String value) {
            switch (target) {
                case "soundField": field = value; break;
                case "nightMode": night = value; break;
                case "voice": voice = value; break;
                case "soundEnhancer": enhancer = value; break;
                case "subwooferLevel": sub = Integer.parseInt(value); break;
                case "rearspeakerLevel": rear = Integer.parseInt(value); break;
                case "avSyncMs": avSync = Integer.parseInt(value); break;
                default: break;
            }
        }

        @Override synchronized State state() {
            State s = new State();
            s.on = sbOn;
            if (!sbOn) return s;
            s.volume = volume; s.muted = muted; s.input = input;
            s.soundField = field; s.soundFieldAvailable = true;
            s.night = night; s.voice = voice; s.enhancer = enhancer;
            s.sub = sub; s.rear = rear; s.avSync = avSync;
            return s;
        }
    }

    // ------------------------------------------------------------------ Timer-Dienst

    static final class Pi extends HeimkinoPi {
        private static volatile long offAt;   // Sekunden, 0 = kein Timer

        Pi() { super("demo"); }

        private Status now() {
            long t = System.currentTimeMillis() / 1000;
            if (offAt > 0 && t >= offAt) { offAt = 0; switchAllOff(); }
            Status s = new Status();
            s.offAt = offAt;
            if (offAt > 0) {
                s.offAtText = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(new java.util.Date(offAt * 1000));
                s.remainingS = (int) (offAt - t);
            }
            return s;
        }

        @Override Status status() { return now(); }
        @Override Status timerMinutes(int m) { offAt = System.currentTimeMillis() / 1000 + m * 60L; return now(); }

        @Override Status timerAt(int h, int m) {
            Calendar c = Calendar.getInstance();
            c.set(Calendar.HOUR_OF_DAY, h); c.set(Calendar.MINUTE, m); c.set(Calendar.SECOND, 0);
            if (c.getTimeInMillis() <= System.currentTimeMillis()) c.add(Calendar.DAY_OF_MONTH, 1);
            offAt = c.getTimeInMillis() / 1000;
            return now();
        }

        @Override Status stop() { offAt = 0; return now(); }
        @Override void allOff() { offAt = 0; switchAllOff(); }

        private static void switchAllOff() {
            tvOn = false; rxStandby = true; sbOn = false;
            TvDriver.Listener l = tvListener;
            if (l != null) l.onPowerState(false);
        }
    }
}
