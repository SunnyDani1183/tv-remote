package de.heimkino.fernbedienung;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.videolan.libvlc.Dialog;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Live-TV: spielt einen Sender direkt vom Receiver ab, ohne den Fernseher umzuschalten.
 * Benutzt libVLC, weil Handys oft weder MPEG-2 (SD-Sender) noch MP2/AC3-Ton selbst abspielen können.
 */
public class PlayerActivity extends Activity {

    static final String EXTRA_URL = "url", EXTRA_NAME = "name", EXTRA_INFO = "info", EXTRA_RX_IP = "rx_ip";

    private static final int BTN = 0xFF252932, TXT = 0xFFECEFF4, SUB = 0xFFB8C0CC, ACCENT = 0xFF4F8CFF;
    /** So lange darf es dauern, bis Bild oder Ton kommt. */
    private static final int START_TIMEOUT_MS = 20000;
    /** So lange darf ein laufendes Bild stehen bleiben, bevor neu verbunden wird. */
    private static final int STALL_MS = 12000;
    private static final int MAX_RETRIES = 3;
    /** Puffer: im WLAN kurz (schneller Start), über VPN oder Mobilfunk größer gegen Ruckeln. */
    private static final int BUFFER_HOME_MS = 1500, BUFFER_AWAY_MS = 6000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    /** stop() und release() können kurz blockieren, deshalb nie in der Oberfläche. */
    private final ExecutorService vlcIo = Executors.newSingleThreadExecutor();

    private LibVLC vlc;
    private MediaPlayer player;
    private VLCVideoLayout video;
    private LinearLayout bar, errorBox;
    private TextView errorText;
    private ProgressBar spinner;
    private AudioManager audio;
    private AudioFocusRequest focus;

    private String url;
    private boolean started, playing, loginSent, loginFailed;
    private int retries;
    private long playingSince;

    private final Runnable hideBar = () -> showBar(false);
    private final Runnable retryLater = this::play;
    private final Runnable watchdog = this::onSilence;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        url = getIntent().getStringExtra(EXTRA_URL);
        if (url == null) { finish(); return; }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        audio = getSystemService(AudioManager.class);
        setContentView(buildRoot());
        WindowInsetsController ic = getWindow().getInsetsController();
        if (ic != null) {
            ic.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            ic.hide(WindowInsets.Type.systemBars());
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (url == null) return;
        started = true;
        retries = 0;
        openPlayer();
        play();
        showBar(true);
    }

    /** Beim Verlassen immer ganz trennen, sonst bleibt der Tuner im Receiver belegt. */
    @Override
    protected void onStop() {
        super.onStop();
        if (!started) return;
        started = false;
        ui.removeCallbacksAndMessages(null);
        closePlayer();
        if (focus != null) audio.abandonAudioFocusRequest(focus);
        focus = null;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        vlcIo.shutdown(); // bereits Eingereihtes (stop/release) läuft noch zu Ende
    }

    // ------------------------------------------------------------------ Wiedergabe

    private void openPlayer() {
        if (player != null) return;
        try {
            vlc = new LibVLC(this, new ArrayList<>(Arrays.asList("--http-reconnect")));
            Dialog.setCallbacks(vlc, new Login());
            player = new MediaPlayer(vlc);
            // Mit Untertitel-Fläche wie in der VLC-App
            player.attachViews(video, null, true, false);
            player.setEventListener(this::onEvent);
        } catch (Throwable t) { // auch UnsatisfiedLinkError auf Geräten ohne passende Bibliothek
            closePlayer();
        }
    }

    private void closePlayer() {
        final MediaPlayer p = player;
        final LibVLC v = vlc;
        player = null;
        vlc = null;
        if (p != null) {
            p.setEventListener(null);
            p.detachViews();
        }
        if (v != null) Dialog.setCallbacks(v, null);
        vlcIo.execute(() -> {
            if (p != null) { p.stop(); p.release(); }
            if (v != null) v.release();
        });
    }

    private void play() {
        ui.removeCallbacks(retryLater);
        if (!started) return;
        final MediaPlayer p = player;
        if (p == null) {
            showError(T.t("Der Player läuft auf diesem Handy nicht."));
            return;
        }
        playing = loginSent = loginFailed = false;
        errorBox.setVisibility(View.GONE);
        spinner.setVisibility(View.VISIBLE);
        requestFocus();
        final LibVLC v = vlc;
        final int buffer = viaVpnOrMobile() ? BUFFER_AWAY_MS : BUFFER_HOME_MS;
        vlcIo.execute(() -> {
            p.stop();
            Media m = new Media(v, Uri.parse(url));
            m.addOption(":network-caching=" + buffer);
            // Mit Hardware-Decoder blieb das Bild auf dem Pixel 10 Pro schwarz (Ton lief), Ursache offen
            m.setHWDecoderEnabled(false, false);
            p.setMedia(m);
            m.release();
            p.play();
        });
        armWatchdog(START_TIMEOUT_MS);
    }

    private boolean viaVpnOrMobile() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        NetworkCapabilities c = cm.getNetworkCapabilities(cm.getActiveNetwork());
        return c != null && (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                || c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR));
    }

    private void onEvent(MediaPlayer.Event e) {
        if (!started) return;
        switch (e.type) {
            case MediaPlayer.Event.TimeChanged: // kommt laufend, solange Bild oder Ton weiterläuft
                if (!playing) {
                    playing = true;
                    playingSince = android.os.SystemClock.elapsedRealtime();
                    spinner.setVisibility(View.GONE);
                }
                // Lief es eine Weile stabil, zählen frühere Abbrüche nicht mehr
                if (android.os.SystemClock.elapsedRealtime() - playingSince > 30000) retries = 0;
                armWatchdog(STALL_MS);
                break;
            case MediaPlayer.Event.Buffering:
                if (playing) spinner.setVisibility(e.getBuffering() < 100f ? View.VISIBLE : View.GONE);
                break;
            case MediaPlayer.Event.EncounteredError:
            case MediaPlayer.Event.EndReached:
                onSilence();
                break;
            default:
                break;
        }
    }

    private void armWatchdog(int ms) {
        ui.removeCallbacks(watchdog);
        ui.postDelayed(watchdog, ms);
    }

    /** Verbindung weg oder es kommt nichts: Lief es schon, von selbst neu verbinden, sonst Meldung zeigen. */
    private void onSilence() {
        ui.removeCallbacks(watchdog);
        ui.removeCallbacks(retryLater);
        if (!started) return;
        if (playing && retries < MAX_RETRIES) {
            retries++;
            playing = false;
            spinner.setVisibility(View.VISIBLE);
            ui.postDelayed(retryLater, 1500);
            return;
        }
        stopPlayback();
        showError(loginFailed
                ? T.t("Der Receiver verlangt eine Anmeldung. Bitte Benutzer und Passwort unter ⚙ prüfen.")
                : T.t("Kein Empfang. Mögliche Gründe:\n• Receiver aus oder nicht erreichbar (unterwegs: WireGuard an?)\n• kein freier Tuner, z. B. wegen einer Aufnahme\n• Sender verschlüsselt oder gerade ohne Programm"));
    }

    private void stopPlayback() {
        final MediaPlayer p = player;
        if (p != null) vlcIo.execute(p::stop);
    }

    private void showError(String s) {
        spinner.setVisibility(View.GONE);
        errorText.setText(s);
        errorBox.setVisibility(View.VISIBLE);
        showBar(true);
    }

    /** Musik anderer Apps anhalten; bei Anruf stumm, danach wieder laut. */
    private void requestFocus() {
        if (focus != null) return;
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(change -> {
                    MediaPlayer p = player;
                    if (p == null) return;
                    if (change == AudioManager.AUDIOFOCUS_GAIN) p.setVolume(100);
                    else if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) p.setVolume(0);
                }, ui)
                .build();
        audio.requestAudioFocus(focus);
    }

    /** Verlangt der Receiver beim Streamen eine Anmeldung, die gespeicherte schicken (nie in die Adresse schreiben). */
    private final class Login implements Dialog.Callbacks {
        @Override public void onDisplay(Dialog.LoginDialog d) {
            String ip = getIntent().getStringExtra(EXTRA_RX_IP);
            String[] cred = MainActivity.rxAuth(getSharedPreferences("einstellungen", MODE_PRIVATE), ip == null ? "" : ip);
            if (loginSent || cred[0].isEmpty()) {
                loginFailed = true;
                d.dismiss();
                return;
            }
            loginSent = true;
            d.postLogin(cred[0], cred[1], false);
        }
        @Override public void onDisplay(Dialog.ErrorMessage d) {}
        @Override public void onDisplay(Dialog.QuestionDialog d) { d.dismiss(); }
        @Override public void onDisplay(Dialog.ProgressDialog d) {}
        @Override public void onCanceled(Dialog d) {}
        @Override public void onProgressUpdate(Dialog.ProgressDialog d) {}
    }

    // ------------------------------------------------------------------ Oberfläche

    private View buildRoot() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        video = new VLCVideoLayout(this);
        root.addView(video, new FrameLayout.LayoutParams(-1, -1));

        // Durchsichtige Fläche über dem Bild: Tippen blendet die Leiste ein und aus
        View touch = new View(this);
        touch.setOnClickListener(v -> showBar(bar.getVisibility() != View.VISIBLE));
        root.addView(touch, new FrameLayout.LayoutParams(-1, -1));

        spinner = new ProgressBar(this);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        root.addView(spinner, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));

        errorBox = new LinearLayout(this);
        errorBox.setOrientation(LinearLayout.VERTICAL);
        errorBox.setGravity(Gravity.CENTER_HORIZONTAL);
        errorBox.setPadding(dp(24), dp(16), dp(24), dp(16));
        errorText = text("", 15, TXT);
        errorBox.addView(errorText, new LinearLayout.LayoutParams(-2, -2));
        TextView again = text(T.t("Nochmal versuchen"), 15, TXT);
        again.setGravity(Gravity.CENTER);
        again.setPadding(dp(20), 0, dp(20), 0);
        again.setBackground(ripple(BTN, dp(16)));
        again.setOnClickListener(v -> { retries = 0; play(); });
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-2, dp(48));
        al.topMargin = dp(16);
        errorBox.addView(again, al);
        errorBox.setVisibility(View.GONE);
        root.addView(errorBox, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xB0101216);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(getIntent().getStringExtra(EXTRA_NAME), 18, TXT);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(name);
        String info = getIntent().getStringExtra(EXTRA_INFO);
        if (info != null && !info.isEmpty()) {
            TextView now = text(info, 13, SUB);
            now.setSingleLine(true);
            now.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(now);
        }
        bar.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView close = text("✕", 22, TXT);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription(T.t("Schließen"));
        close.setBackground(ripple(0x00000000, dp(24)));
        close.setOnClickListener(v -> finish());
        bar.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        bar.setPadding(dp(16), dp(8), dp(8), dp(8));
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            bar.setPadding(i.left + dp(16), i.top + dp(8), i.right + dp(8), dp(8));
            return WindowInsets.CONSUMED;
        });
        return root;
    }

    private void showBar(boolean on) {
        ui.removeCallbacks(hideBar);
        bar.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on && errorBox.getVisibility() != View.VISIBLE) ui.postDelayed(hideBar, 4000);
    }

    private TextView text(String s, float sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private RippleDrawable ripple(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), round(color, radius), round(0xFFFFFFFF, radius));
    }

    private static GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
