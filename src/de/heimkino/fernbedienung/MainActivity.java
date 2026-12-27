package de.heimkino.fernbedienung;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int BG = 0xFF101216, CARD = 0xFF1A1D24, BTN = 0xFF252932, ACCENT = 0xFF4F8CFF,
            TXT = 0xFFECEFF4, SUB = 0xFF8E97A6, OK_GREEN = 0xFF3DD68C, WARN = 0xFFF5B83D, ERR = 0xFFE5484D;

    private SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService tvIo = Executors.newSingleThreadExecutor();
    private final ExecutorService net = Executors.newFixedThreadPool(4);
    /** Eigene Leitung für Receiver-Befehle, damit sie nie hinter Logos/Listen warten. */
    private final ExecutorService rxCmd = Executors.newSingleThreadExecutor();

    private volatile TvDriver tv;
    private String tvHost, tvType;
    private AlertDialog lgPrompt;
    private volatile OpenWebif rx;
    private volatile SonyAudio sony;
    private volatile HeimkinoPi pi;
    private HeimkinoPi.Status piStatus;
    private boolean piOk;
    private TextView timerHead, timerInfo;
    private LinearLayout timerHeadRow;
    private SonyAudio.State sonyState;
    private boolean sonyOk;
    /** Eigene Leitung für die Soundbar; Lautstärkeschritte werden zusammengefasst. */
    private final ExecutorService sonyCmd = Executors.newSingleThreadExecutor();
    private final java.util.concurrent.atomic.AtomicInteger pendingVol = new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicBoolean volBusy = new java.util.concurrent.atomic.AtomicBoolean();
    private final Runnable sonyRefresh = this::refreshSony;
    private TextView sbDot, sbStatus, sbVolume, sbFieldHint, sbNight, sbVoice, sbEnh, sbSub, sbRear, sbSync;
    private final Map<String, TextView> sbInputs = new HashMap<>(), sbFields = new HashMap<>();
    private boolean started, tvThreadAlive, pairingShown;
    private boolean tvOn = true, tvMuted;
    private volatile long lastScan;

    private TextView tvStatus, rxStatus, tvDot, rxDot;
    private FrameLayout content;
    private final View[] pages = new View[4];
    private final TextView[] tabs = new TextView[4];

    private boolean navToReceiver;
    private TextView segTv, segRx, navA, navB, navC;

    private Spinner bouquetSpinner;
    private List<String[]> bouquets = new ArrayList<>();
    private final List<OpenWebif.Channel> channels = new ArrayList<>();
    private ChannelAdapter channelAdapter;
    private TextView channelHint;
    private String currentRef = "";
    private final Map<String, Bitmap> picons = new HashMap<>();
    private final Set<String> piconMiss = new HashSet<>();

    private final Runnable rxPoll = new Runnable() {
        @Override public void run() {
            refreshReceiver();
            refreshSony();
            refreshChannelsIfStale();
            refreshPi();
            if (started) ui.postDelayed(this, 10000);
        }
    };
    private final Runnable reconnect = this::connectTv;

    // ------------------------------------------------------------------ Lebenszyklus

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("einstellungen", MODE_PRIVATE);
        createDevices();
        getWindow().getDecorView().setBackgroundColor(BG);
        WindowInsetsController ic = getWindow().getInsetsController();
        if (ic != null) ic.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        setContentView(buildRoot());
        showPage(prefs.getInt("tab", 0));
        migrateTvList();
        migrateRooms();
        applyConfig();
        if (!prefs.getBoolean("setup_done", false)) ui.post(() -> showDeviceSetup(true));
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        connectTv();
        ui.post(rxPoll);
        if (bouquets.isEmpty() && hasRx()) loadBouquets();
    }

    @Override
    protected void onStop() {
        super.onStop();
        started = false;
        ui.removeCallbacks(rxPoll);
        ui.removeCallbacks(reconnect);
        TvDriver t = tv;
        if (t != null) tvIo.execute(t::disconnect);
    }

    // ------------------------------------------------------------------ Fernseher

    private void connectTv() {
        if (!started || tvThreadAlive) return;
        tvThreadAlive = true;
        final String type = demo() ? "demo" : prefs.getString("tv_type", "");
        final String host = demo() ? "demo" : prefs.getString("tv_ip", "");
        if (type.isEmpty() || host.isEmpty()) {
            tvThreadAlive = false;
            setStatus(tvDot, tvStatus, SUB, T.t("Fernseher: nicht eingerichtet (⚙)"));
            return;
        }
        setStatus(tvDot, tvStatus, WARN, T.t("Fernseher: verbinde …"));
        new Thread(() -> {
            try {
                if (tv == null || !host.equals(tvHost) || !type.equals(tvType)) {
                    tv = "demo".equals(type) ? new Demo.Tv()
                            : "webos".equals(type) ? new WebOsDriver(host, prefs.getString(keyPref(type) + host, ""))
                            : "tizen".equals(type) ? new SamsungDriver(host, prefs.getString(keyPref(type) + host, ""))
                            : new AndroidTvDriver(host, ClientCert.open(getFilesDir()), ClientCert.PW);
                    tvHost = host;
                    tvType = type;
                }
                tv.run(new TvDriver.Listener() {
                    public void onConnected() { ui.post(() -> { closeLgPrompt(); updateTvStatus(); }); }
                    public void onPowerState(boolean on) { ui.post(() -> { tvOn = on; updateTvStatus(); }); }
                    public void onVolume(int level, boolean muted) { ui.post(() -> { tvMuted = muted; updateTvStatus(); }); }
                    public void onPairingPrompt() { ui.post(MainActivity.this::showLgPrompt); }
                    public void onPaired(String key) { prefs.edit().putString(keyPref(type) + host, key).apply(); }
                    public void onMacs(List<String> macs) {
                        if (!macs.isEmpty()) prefs.edit().putString("tv_macs_" + host, android.text.TextUtils.join(",", macs)).apply();
                    }
                });
                ui.post(() -> {
                    tvThreadAlive = false;
                    if (!started) return;
                    setStatus(tvDot, tvStatus, WARN, T.t("Fernseher: getrennt"));
                    ui.postDelayed(reconnect, 1500);
                });
            } catch (TvDriver.NotPairedException e) {
                ui.post(() -> {
                    tvThreadAlive = false;
                    setStatus(tvDot, tvStatus, ERR, T.t("Fernseher: nicht gekoppelt"));
                    if (started) showPairDialog();
                });
            } catch (Exception e) {
                ui.post(this::closeLgPrompt);
                // Adresse antwortet nicht: Fernseher im Netz suchen (höchstens einmal pro Minute)
                TvDriver c = tv;
                long now = System.currentTimeMillis();
                if (c != null && started && now - lastScan > 60000) {
                    lastScan = now;
                    ui.post(() -> setStatus(tvDot, tvStatus, WARN, T.t("Fernseher: suche im Netz …")));
                    String found = c.findTv(host);
                    if (found != null) {
                        moveTvIp(host, found);
                        ui.post(() -> {
                            tvThreadAlive = false;
                            toast(T.t("Fernseher gefunden unter ") + found);
                            connectTv();
                        });
                        return;
                    }
                }
                ui.post(() -> {
                    tvThreadAlive = false;
                    if (!started) return;
                    setStatus(tvDot, tvStatus, ERR, T.t("Fernseher: nicht erreichbar (aus?)"));
                    ui.postDelayed(reconnect, 5000);
                });
            }
        }, "tv-remote").start();
    }

    private void updateTvStatus() {
        TvDriver t = tv;
        if (t == null || !t.isConnected()) return;
        String s = T.t("Fernseher: verbunden · ") + (tvOn ? T.t("an") : T.t("Standby")) + (tvMuted ? T.t(" · stumm") : "");
        setStatus(tvDot, tvStatus, tvOn ? OK_GREEN : WARN, s);
    }

    /** LG: Hinweis, solange der Fernseher auf die Bestätigung wartet. */
    private void showLgPrompt() {
        closeLgPrompt();
        lgPrompt = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(T.t("Am Fernseher bestätigen"))
                .setMessage(T.t("Der Fernseher fragt, ob diese App ihn steuern darf. Bitte mit der TV-Fernbedienung „Zulassen“ wählen."))
                .setNegativeButton(T.t("Schließen"), null)
                .show();
    }

    private void closeLgPrompt() {
        if (lgPrompt != null) { lgPrompt.dismiss(); lgPrompt = null; }
    }

    /** Prefs-Präfix für den gespeicherten Schlüssel pro Adresse: LG client-key bzw. Samsung-Token. */
    private static String keyPref(String type) { return "tizen".equals(type) ? "samsung_token_" : "webos_key_"; }

    /** „Neu koppeln“: Google TV per Code, LG/Samsung durch Löschen des Schlüssels (fragt dann neu). */
    private void repairTv() {
        String type = prefs.getString("tv_type", "");
        if ("webos".equals(type) || "tizen".equals(type)) {
            prefs.edit().remove(keyPref(type) + prefs.getString("tv_ip", "")).apply();
            TvDriver t = tv;
            tv = null;
            if (t != null) tvIo.execute(t::disconnect);
            ui.removeCallbacks(reconnect);
            ui.postDelayed(reconnect, 800);
        } else {
            showPairDialog();
        }
    }

    private void tvKey(int code) {
        TvDriver t = tv;
        if ((t == null || !t.isConnected()) && code == TvDriver.KEY_POWER) {
            // Fernseher aus und nicht im Netz: per Wake-on-LAN wecken (MACs merkt sich die App beim Verbinden)
            final String host = prefs.getString("tv_ip", "");
            final String macs = prefs.getString("tv_macs_" + host, "");
            if (!macs.isEmpty()) {
                toast(T.t("Fernseher wird eingeschaltet …"));
                net.execute(() -> NetScan.wakeOnLan(java.util.Arrays.asList(macs.split(",")), host));
                ui.removeCallbacks(reconnect);
                ui.postDelayed(reconnect, 6000);
                return;
            }
        }
        if (t == null || !t.isConnected()) {
            toast(T.t("Fernseher ist nicht verbunden"));
            ui.removeCallbacks(reconnect);
            connectTv();
            return;
        }
        tvIo.execute(() -> {
            try { t.key(code); } catch (Exception e) { ui.post(() -> toast(T.t("Senden fehlgeschlagen"))); }
        });
    }

    private void tvApp(String app) {
        TvDriver t = tv;
        if (t == null || !t.isConnected()) { toast(T.t("Fernseher ist nicht verbunden")); return; }
        tvIo.execute(() -> {
            try { t.app(app); } catch (Exception e) { ui.post(() -> toast(T.t("App-Start fehlgeschlagen"))); }
        });
    }

    private void showPairDialog() {
        if (pairingShown || !(tv instanceof AndroidTvDriver)) return;
        pairingShown = true;
        final AtvClient client = ((AndroidTvDriver) tv).client();
        final AtvClient.Pairing[] pairing = new AtvClient.Pairing[1];

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        TextView msg = new TextView(this);
        msg.setText(T.t("Verbindung zum Fernseher wird aufgebaut …"));
        msg.setTextColor(SUB);
        msg.setTextSize(15);
        EditText code = new EditText(this);
        code.setHint(T.t("Code"));
        code.setTextSize(26);
        code.setGravity(Gravity.CENTER);
        code.setLetterSpacing(0.25f);
        code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        code.setFilters(new InputFilter[]{new InputFilter.AllCaps(), new InputFilter.LengthFilter(6)});
        code.setEnabled(false);
        box.addView(msg);
        box.addView(code);

        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(T.t("Mit dem Fernseher koppeln"))
                .setView(box)
                .setPositiveButton(T.t("Koppeln"), null)
                .setNegativeButton(T.t("Abbrechen"), null)
                .create();
        d.setOnDismissListener(x -> {
            pairingShown = false;
            AtvClient.Pairing p = pairing[0];
            if (p != null) net.execute(p::close);
        });
        d.setOnShowListener(x -> {
            Button ok = d.getButton(AlertDialog.BUTTON_POSITIVE);
            ok.setEnabled(false);
            ok.setOnClickListener(v -> {
                String c = code.getText().toString();
                ok.setEnabled(false);
                msg.setText(T.t("Kopple …"));
                net.execute(() -> {
                    try {
                        pairing[0].finish(c);
                        ui.post(() -> {
                            toast(T.t("Gekoppelt"));
                            d.dismiss();
                            connectTv();
                        });
                    } catch (Exception e) {
                        String m = e.getMessage() == null ? "" : e.getMessage();
                        if (m.startsWith(T.t("Der Code"))) {   // falscher oder unvollständiger Code: nochmal eingeben
                            ui.post(() -> { msg.setText(m); ok.setEnabled(true); });
                            return;
                        }
                        // Verbindung weg (der Fernseher wartet nur etwa eine Minute): neuen Code anfordern
                        try {
                            AtvClient.Pairing old = pairing[0];
                            if (old != null) old.close();
                            pairing[0] = client.startPairing(Build.MODEL + T.t(" Fernbedienung"));
                            ui.post(() -> {
                                msg.setText(T.t("Die Zeit war abgelaufen. Der Fernseher zeigt jetzt einen NEUEN Code:"));
                                code.setText("");
                                ok.setEnabled(true);
                            });
                        } catch (Exception e2) {
                            ui.post(() -> { msg.setText(T.t("Fernseher nicht erreichbar. Ist er eingeschaltet?")); ok.setEnabled(true); });
                        }
                    }
                });
            });
            net.execute(() -> {
                try {
                    pairing[0] = client.startPairing(Build.MODEL + T.t(" Fernbedienung"));
                    ui.post(() -> {
                        msg.setText(T.t("Der Fernseher zeigt jetzt einen 6-stelligen Code. Bitte hier eingeben:"));
                        code.setEnabled(true);
                        code.requestFocus();
                        ok.setEnabled(true);
                    });
                } catch (Exception e) {
                    ui.post(() -> msg.setText(T.t("Fernseher nicht erreichbar. Ist er eingeschaltet und im WLAN?")));
                }
            });
        });
        d.show();
    }

    // ------------------------------------------------------------------ Receiver

    private void rxKey(int code) {
        final OpenWebif r = rx;
        rxCmd.execute(() -> {
            try { r.key(code); } catch (Exception e) { ui.post(() -> toast(T.t("Receiver nicht erreichbar"))); }
        });
    }

    private void rxPower() {
        final OpenWebif r = rx;
        rxCmd.execute(() -> {
            try {
                r.togglePower();
                Thread.sleep(1200);
            } catch (Exception e) {
                ui.post(() -> toast(T.t("Receiver nicht erreichbar")));
            }
            ui.post(this::refreshReceiver);
        });
    }

    private void refreshReceiver() {
        if (!hasRx()) return;
        final OpenWebif r = rx;
        net.execute(() -> {
            try {
                OpenWebif.Current c = r.current();
                ui.post(() -> {
                    if (c.standby) {
                        setStatus(rxDot, rxStatus, WARN, T.t("Receiver: Standby"));
                    } else {
                        String s = "Receiver: " + (c.name.isEmpty() ? T.t("an") : c.name) + (c.title.isEmpty() ? "" : " · " + c.title);
                        setStatus(rxDot, rxStatus, OK_GREEN, s);
                    }
                    String ref = c.standby ? "" : c.ref;
                    if (!ref.equals(currentRef)) {
                        currentRef = ref;
                        if (channelAdapter != null) channelAdapter.notifyDataSetChanged();
                    }
                });
            } catch (OpenWebif.AuthException e) {
                ui.post(() -> setStatus(rxDot, rxStatus, ERR, T.t("Receiver: Passwort falsch oder fehlt (⚙)")));
            } catch (Exception e) {
                ui.post(() -> setStatus(rxDot, rxStatus, ERR, T.t("Receiver: nicht erreichbar")));
            }
        });
    }

    private void loadBouquets() {
        if (!hasRx()) return;
        final OpenWebif r = rx;
        channelHint.setText(T.t("Lade Senderlisten …"));
        net.execute(() -> {
            try {
                List<String[]> list = r.bouquets();
                ui.post(() -> {
                    bouquets = list;
                    List<String> names = new ArrayList<>();
                    for (String[] bq : list) names.add(bq[1].trim());
                    bouquetSpinner.setAdapter(new DarkAdapter(names));
                    String saved = prefs.getString("bouquet", null);
                    int sel = -1;
                    for (int i = 0; i < list.size(); i++) if (list.get(i)[0].equals(saved)) sel = i;
                    if (sel < 0) for (int i = 0; i < list.size(); i++) {
                        String n = list.get(i)[1].trim();
                        if (!n.startsWith("=") && !n.startsWith("-")) { sel = i; break; }
                    }
                    if (sel < 0) sel = 0;
                    if (!list.isEmpty()) {
                        bouquetSpinner.setSelection(sel);
                        loadChannels(list.get(sel)[0]);
                    }
                });
            } catch (Exception e) {
                ui.post(() -> channelHint.setText(T.t("Receiver nicht erreichbar – oben auf ↻ tippen, um es erneut zu versuchen.")));
            }
        });
    }

    private long channelsLoadedAt;

    /** Lädt „Jetzt & Danach“ neu, wenn die Senderliste sichtbar und älter als eine Minute ist. */
    private void refreshChannelsIfStale() {
        if (pages[1].getVisibility() != View.VISIBLE || bouquets.isEmpty()) return;
        if (System.currentTimeMillis() - channelsLoadedAt < 60000) return;
        int pos = bouquetSpinner.getSelectedItemPosition();
        if (pos >= 0 && pos < bouquets.size()) loadChannels(bouquets.get(pos)[0], true);
    }

    private void loadChannels(String bouquetRef) { loadChannels(bouquetRef, false); }

    private void loadChannels(String bouquetRef, boolean silent) {
        final OpenWebif r = rx;
        channelsLoadedAt = System.currentTimeMillis();
        if (!silent) {
            channelHint.setText(T.t("Lade Sender …"));
            channelHint.setVisibility(View.VISIBLE);
        }
        net.execute(() -> {
            try {
                List<OpenWebif.Channel> list = r.channels(bouquetRef);
                ui.post(() -> {
                    channels.clear();
                    channels.addAll(list);
                    channelAdapter.notifyDataSetChanged();
                    channelHint.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
                    channelHint.setText(T.t("Diese Liste ist leer."));
                });
            } catch (Exception e) {
                ui.post(() -> channelHint.setText(T.t("Sender konnten nicht geladen werden.")));
            }
        });
    }

    private void zap(OpenWebif.Channel c) {
        final OpenWebif r = rx;
        currentRef = c.ref;
        channelAdapter.notifyDataSetChanged();
        rxCmd.execute(() -> {
            try {
                r.zap(c.ref);
                ui.post(() -> { toast(c.name); refreshReceiver(); });
            } catch (Exception e) {
                ui.post(() -> toast(T.t("Umschalten fehlgeschlagen")));
            }
        });
    }

    /** „Live ansehen“: Sender auf dem Handy abspielen. Der Receiver schaltet dabei nicht um. */
    private void watchLive(OpenWebif.Channel c) {
        if (demo()) { toast(T.t("Live-TV gibt es im Demo-Modus nicht.")); return; }
        String ip = prefs.getString("rx_ip", "");
        startActivity(new android.content.Intent(this, PlayerActivity.class)
                .putExtra(PlayerActivity.EXTRA_URL, OpenWebif.streamUrl(ip, c.ref))
                .putExtra(PlayerActivity.EXTRA_NAME, c.name)
                .putExtra(PlayerActivity.EXTRA_INFO, c.now)
                .putExtra(PlayerActivity.EXTRA_RX_IP, ip));
    }

    private void loadPicon(ImageView iv, String ref) {
        iv.setTag(ref);
        Bitmap cached = picons.get(ref);
        if (cached != null) { iv.setImageBitmap(cached); return; }
        iv.setImageDrawable(null);
        if (piconMiss.contains(ref)) return;
        piconMiss.add(ref); // verhindert doppelte Anfragen; bei Erfolg wieder entfernt
        final OpenWebif r = rx;
        net.execute(() -> {
            Bitmap bm = null;
            try {
                byte[] d = r.getBytes(OpenWebif.piconPath(ref));
                bm = BitmapFactory.decodeByteArray(d, 0, d.length);
            } catch (Exception ignored) {}
            final Bitmap res = bm;
            ui.post(() -> {
                if (res == null) return;
                piconMiss.remove(ref);
                picons.put(ref, res);
                if (ref.equals(iv.getTag())) iv.setImageBitmap(res);
            });
        });
    }

    // ------------------------------------------------------------------ Ausschalt-Timer (Pi)

    private interface PiCall { HeimkinoPi.Status run(HeimkinoPi p) throws Exception; }

    private void piDo(PiCall call, String okText) {
        final HeimkinoPi p = pi;
        net.execute(() -> {
            try {
                HeimkinoPi.Status s = call.run(p);
                ui.post(() -> {
                    piStatus = s;
                    piOk = true;
                    updateTimerViews();
                    if (okText != null) toast(okText);
                });
            } catch (Exception e) {
                ui.post(() -> toast(T.t("Heimkino-Dienst auf dem Pi nicht erreichbar")));
            }
        });
    }

    private void piTimer(int minutes) {
        piDo(p -> p.timerMinutes(minutes), null);
    }

    private void pickTimerTime() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.add(java.util.Calendar.HOUR_OF_DAY, 1);
        new android.app.TimePickerDialog(this, android.R.style.Theme_DeviceDefault_Dialog_Alert,
                (v, h, m) -> piDo(p -> p.timerAt(h, m), null),
                c.get(java.util.Calendar.HOUR_OF_DAY), 0, true).show();
    }

    private void confirmAllOff() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(T.t("Alles ausschalten?"))
                .setMessage(T.t("Fernseher, Receiver und Soundbar werden jetzt ausgeschaltet."))
                .setPositiveButton(T.t("Ausschalten"), (d, w) -> piDo(p -> { p.allOff(); return p.status(); },
                        T.t("Wird ausgeschaltet …")))
                .setNegativeButton(T.t("Abbrechen"), null)
                .show();
    }

    private void refreshPi() {
        if (!hasPi()) { piStatus = null; piOk = false; if (timerHeadRow != null) timerHeadRow.setVisibility(View.GONE); return; }
        final HeimkinoPi p = pi;
        net.execute(() -> {
            try {
                HeimkinoPi.Status s = p.status();
                ui.post(() -> { piStatus = s; piOk = true; updateTimerViews(); });
            } catch (Exception e) {
                ui.post(() -> { piStatus = null; piOk = false; updateTimerViews(); });
            }
        });
    }

    private void updateTimerViews() {
        HeimkinoPi.Status s = piStatus;
        boolean active = s != null && s.offAt > 0;
        String text;
        if (!piOk) text = T.t("Heimkino-Dienst auf dem Pi nicht erreichbar");
        else if (!active) text = T.t("Kein Timer gesetzt");
        else text = T.f("Alles geht aus um %1$s · noch %2$d Min.", s.offAtText, Math.max(1, (s.remainingS + 59) / 60));
        if (timerInfo != null) {
            timerInfo.setText(text);
            timerInfo.setTextColor(active ? WARN : SUB);
        }
        timerHeadRow.setVisibility(active ? View.VISIBLE : View.GONE);
        if (active) timerHead.setText(T.t("Timer: alles aus um ") + s.offAtText);
    }

    // ------------------------------------------------------------------ EPG

    private static final java.util.Locale DE = java.util.Locale.GERMANY;

    private static String clock(long sec) {
        return new java.text.SimpleDateFormat("HH:mm", DE).format(new java.util.Date(sec * 1000));
    }

    private static String dayLabel(long sec) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        int today = c.get(java.util.Calendar.YEAR) * 1000 + c.get(java.util.Calendar.DAY_OF_YEAR);
        c.setTimeInMillis(sec * 1000);
        int day = c.get(java.util.Calendar.YEAR) * 1000 + c.get(java.util.Calendar.DAY_OF_YEAR);
        String date = T.de() ? new java.text.SimpleDateFormat("EEEE, d. MMMM", DE).format(c.getTime())
                : new java.text.SimpleDateFormat("EEEE, MMMM d", java.util.Locale.ENGLISH).format(c.getTime());
        if (day == today) return T.t("Heute · ") + date;
        if (day == today + 1) return T.t("Morgen · ") + date;
        return date;
    }

    private static String plain(String s) {
        if (s == null) return "";
        // Entities wie &quot; auflösen, Zeilenumbrüche dabei erhalten
        String html = s.replace("\n", "<br>");
        return android.text.Html.fromHtml(html, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim();
    }

    /** Programm eines Senders als Vollbild: Tage als Überschriften, Sendungen darunter. */
    private void showEpg(OpenWebif.Channel ch) {
        android.app.Dialog d = new android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(16), dp(12), dp(8), dp(8));
        ImageView logo = new ImageView(this);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(dp(72), dp(42));
        ll.rightMargin = dp(12);
        head.addView(logo, ll);
        loadPicon(logo, ch.ref);
        TextView title = text(ch.name, 20, TXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setSingleLine(true);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView close = text("✕", 22, SUB);
        close.setGravity(Gravity.CENTER);
        close.setBackground(ripple(0x00000000, dp(24)));
        close.setOnClickListener(v -> d.dismiss());
        head.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
        root.addView(head);

        TextView hint = text(T.t("Lade Programm …"), 14, SUB);
        hint.setPadding(dp(18), dp(12), dp(18), dp(12));
        root.addView(hint);

        final List<Object> items = new ArrayList<>(); // String = Tagesüberschrift, Event = Sendung
        final Set<Integer> recorded = new HashSet<>();
        final List<OpenWebif.Timer> timers = new ArrayList<>();
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        list.setClipToPadding(false);
        list.setPadding(dp(12), 0, dp(12), dp(16));
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return items.size(); }
            @Override public Object getItem(int i) { return items.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public int getViewTypeCount() { return 2; }
            @Override public int getItemViewType(int i) { return items.get(i) instanceof String ? 0 : 1; }
            @Override public boolean isEnabled(int i) { return items.get(i) instanceof OpenWebif.Event; }

            @Override public View getView(int pos, View convert, ViewGroup parent) {
                Object it = items.get(pos);
                if (it instanceof String) {
                    TextView h = convert instanceof TextView ? (TextView) convert : text("", 13, ACCENT);
                    h.setText(((String) it).toUpperCase(DE));
                    h.setLetterSpacing(0.06f);
                    h.setTypeface(Typeface.DEFAULT_BOLD);
                    h.setPadding(dp(6), dp(18), dp(6), dp(6));
                    return h;
                }
                OpenWebif.Event e = (OpenWebif.Event) it;
                LinearLayout row;
                if (convert instanceof LinearLayout) {
                    row = (LinearLayout) convert;
                } else {
                    row = new LinearLayout(MainActivity.this);
                    row.setPadding(dp(12), dp(10), dp(12), dp(10));
                    TextView time = text("", 15, TXT);
                    time.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                    row.addView(time, new LinearLayout.LayoutParams(dp(58), -2));
                    LinearLayout col = new LinearLayout(MainActivity.this);
                    col.setOrientation(LinearLayout.VERTICAL);
                    TextView t = text("", 15, TXT);
                    TextView sub = text("", 12, SUB);
                    sub.setMaxLines(2);
                    sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    col.addView(t);
                    col.addView(sub);
                    row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
                }
                TextView time = (TextView) row.getChildAt(0);
                LinearLayout col = (LinearLayout) row.getChildAt(1);
                TextView t = (TextView) col.getChildAt(0);
                TextView sub = (TextView) col.getChildAt(1);
                long now = System.currentTimeMillis() / 1000;
                boolean running = now >= e.begin && now < e.end();
                boolean rec = recorded.contains(e.id);
                time.setText(clock(e.begin));
                time.setTextColor(running ? ACCENT : TXT);
                t.setText((rec ? "● " : "") + e.title);
                t.setTextColor(rec ? ERR : TXT);
                String info = e.shortdesc.isEmpty() ? "" : plain(e.shortdesc);
                String len = running
                        ? T.f("%1$d Min. · läuft, noch %2$d Min.", e.dur / 60, Math.max(1, (e.end() - now) / 60))
                        : (e.dur / 60) + T.t(" Min.");
                sub.setText(info.isEmpty() ? len : info + " · " + len);
                row.setBackground(new android.graphics.drawable.InsetDrawable(
                        ripple(running ? 0xFF1E2A44 : CARD, dp(12)), 0, dp(2), 0, dp(2)));
                row.setPadding(dp(14), dp(10), dp(12), dp(10)); // setBackground überschreibt den Abstand
                return row;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((a, v, pos, id) -> {
            Object it = items.get(pos);
            if (it instanceof OpenWebif.Event)
                showEventDetails(ch, (OpenWebif.Event) it, timers, () -> reloadTimers(timers, recorded, adapter));
        });
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));
        d.setContentView(root);
        if (d.getWindow() != null) {
            d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            d.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(BG));
        }
        d.show();

        final OpenWebif r = rx;
        net.execute(() -> {
            try {
                List<OpenWebif.Event> ev = r.epg(ch.ref);
                List<OpenWebif.Timer> tl = new ArrayList<>();
                try { tl = r.timers(); } catch (Exception ignored) {}
                final List<OpenWebif.Timer> tlf = tl;
                ui.post(() -> {
                    items.clear();
                    long now = System.currentTimeMillis() / 1000;
                    String lastDay = null;
                    int firstRunning = -1;
                    for (OpenWebif.Event e : ev) {
                        if (e.end() <= now) continue; // Vergangenes ausblenden
                        String day = dayLabel(e.begin);
                        if (!day.equals(lastDay)) { items.add(day); lastDay = day; }
                        if (firstRunning < 0) firstRunning = items.size();
                        items.add(e);
                    }
                    timers.clear();
                    timers.addAll(tlf);
                    recorded.clear();
                    for (OpenWebif.Timer t : tlf) recorded.add(t.eit);
                    hint.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                    hint.setText(T.t("Für diesen Sender gibt es keine Programmdaten."));
                    adapter.notifyDataSetChanged();
                });
            } catch (Exception e) {
                ui.post(() -> hint.setText(T.t("Programm konnte nicht geladen werden.")));
            }
        });
    }

    private void reloadTimers(List<OpenWebif.Timer> timers, Set<Integer> recorded, BaseAdapter adapter) {
        final OpenWebif r = rx;
        net.execute(() -> {
            try {
                List<OpenWebif.Timer> tl = r.timers();
                ui.post(() -> {
                    timers.clear();
                    timers.addAll(tl);
                    recorded.clear();
                    for (OpenWebif.Timer t : tl) recorded.add(t.eit);
                    adapter.notifyDataSetChanged();
                });
            } catch (Exception ignored) {}
        });
    }

    private void showEventDetails(OpenWebif.Channel ch, OpenWebif.Event e, List<OpenWebif.Timer> timers, Runnable changed) {
        OpenWebif.Timer timer = null;
        for (OpenWebif.Timer t : timers) if (t.eit == e.id) timer = t;
        final OpenWebif.Timer existing = timer;
        long now = System.currentTimeMillis() / 1000;
        boolean running = now >= e.begin && now < e.end();

        StringBuilder sb = new StringBuilder();
        sb.append(dayLabel(e.begin)).append("\n")
          .append(clock(e.begin)).append(" – ").append(clock(e.end()))
          .append(" · ").append(e.dur / 60).append(T.t(" Min."));
        if (!e.genre.isEmpty()) sb.append("\n").append(plain(e.genre));
        if (existing != null) sb.append(T.t("\n\n● Aufnahme ist geplant."));
        String sd = plain(e.shortdesc), ld = plain(e.longdesc);
        if (!sd.isEmpty()) sb.append("\n\n").append(sd);
        if (!ld.isEmpty() && !ld.equals(sd)) sb.append("\n\n").append(ld);

        AlertDialog.Builder b = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(e.title)
                .setMessage(sb.toString())
                .setNegativeButton(T.t("Schließen"), null);
        if (existing != null) {
            b.setPositiveButton(T.t("Aufnahme löschen"), (d, w) -> {
                final OpenWebif r = rx;
                rxCmd.execute(() -> {
                    try {
                        r.deleteTimer(existing);
                        ui.post(() -> { toast(T.t("Aufnahme gelöscht")); changed.run(); });
                    } catch (Exception ex) {
                        ui.post(() -> toast(ex.getMessage()));
                    }
                });
            });
        } else if (e.end() > now) {
            b.setPositiveButton(T.t("Aufnehmen"), (d, w) -> {
                final OpenWebif r = rx;
                rxCmd.execute(() -> {
                    try {
                        r.addTimer(e);
                        ui.post(() -> { toast(T.t("Aufnahme geplant: ") + e.title); changed.run(); });
                    } catch (Exception ex) {
                        ui.post(() -> toast(ex.getMessage()));
                    }
                });
            });
        }
        if (running) b.setNeutralButton(T.t("Umschalten"), (d, w) -> zap(ch));
        b.show();
    }

    // ------------------------------------------------------------------ Soundbar (Sony HT-A9)

    /** Lautstärke: über die Soundbar, wenn sie an ist, sonst per TV-Taste. Schritte werden gebündelt. */
    private void volStep(int d) {
        if (!sonyOk) {
            if (d != 0) tvKey(d > 0 ? TvDriver.KEY_VOL_UP : TvDriver.KEY_VOL_DOWN);
            return;
        }
        if (d != 0) {
            pendingVol.addAndGet(d);
            if (sonyState != null && sonyState.volume >= 0) {
                sonyState.volume = Math.max(0, Math.min(100, sonyState.volume + d));
                updateSonyViews();
            }
        }
        if (!volBusy.compareAndSet(false, true)) return;
        final SonyAudio s = sony;
        sonyCmd.execute(() -> {
            try {
                int n;
                while ((n = pendingVol.getAndSet(0)) != 0) s.volumeStep(n);
            } catch (Exception e) {
                ui.post(() -> toast(T.t("Soundbar nicht erreichbar")));
            } finally {
                volBusy.set(false);
                ui.post(() -> {
                    if (pendingVol.get() != 0) volStep(0);
                    scheduleSonyRefresh(700);
                });
            }
        });
    }

    private void mute() {
        if (!sonyOk) { tvKey(TvDriver.KEY_MUTE); return; }
        if (sonyState != null) { sonyState.muted = !sonyState.muted; updateSonyViews(); }
        sonyDo(SonyAudio::toggleMute);
    }

    private interface SonyAction { void run(SonyAudio s) throws Exception; }

    private void sonyDo(SonyAction a) {
        final SonyAudio s = sony;
        sonyCmd.execute(() -> {
            try { a.run(s); } catch (Exception e) { ui.post(() -> toast(T.t("Soundbar: Befehl fehlgeschlagen"))); }
            ui.post(() -> scheduleSonyRefresh(600));
        });
    }

    private void scheduleSonyRefresh(long ms) {
        ui.removeCallbacks(sonyRefresh);
        ui.postDelayed(sonyRefresh, ms);
    }

    private void refreshSony() {
        if (!hasSb()) { sonyState = null; sonyOk = false; return; }
        final SonyAudio s = sony;
        net.execute(() -> {
            try {
                SonyAudio.State st = s.state();
                ui.post(() -> {
                    sonyState = st;
                    sonyOk = st.on;
                    updateSonyViews();
                });
            } catch (Exception e) {
                ui.post(() -> {
                    sonyState = null;
                    sonyOk = false;
                    updateSonyViews();
                });
            }
        });
    }

    private static String inputName(String uri) {
        if (uri == null) return "";
        if (uri.startsWith(SonyAudio.IN_TV)) return "TV";
        if (uri.startsWith("extInput:hdmi")) return "HDMI";
        if (uri.startsWith(SonyAudio.IN_BT)) return "Bluetooth";
        if (uri.contains("airPlay")) return "AirPlay";
        if (uri.startsWith("extInput:line")) return "Analog";
        return uri.isEmpty() ? "" : "Streaming";
    }

    private void updateSonyViews() {
        SonyAudio.State st = sonyState;
        if (st == null) {
            setStatus(sbDot, sbStatus, ERR, T.t("Soundbar: nicht erreichbar"));
        } else if (!st.on) {
            setStatus(sbDot, sbStatus, WARN, T.t("Soundbar: Standby"));
        } else {
            String in = inputName(st.input);
            setStatus(sbDot, sbStatus, OK_GREEN, T.t("Soundbar: Lautstärke ") + st.volume
                    + (st.muted ? T.t(" · stumm") : "") + (in.isEmpty() ? "" : " · " + in));
        }
        if (sbVolume == null) return;
        boolean on = st != null && st.on;
        sbVolume.setText(!on ? "–" : st.muted ? "🔇 " + st.volume : String.valueOf(st.volume));
        for (Map.Entry<String, TextView> e : sbInputs.entrySet())
            select(e.getValue(), on && st.input.startsWith(e.getKey()));
        boolean fieldOk = on && st.soundFieldAvailable;
        for (Map.Entry<String, TextView> e : sbFields.entrySet()) {
            select(e.getValue(), fieldOk && e.getKey().equals(st.soundField));
            e.getValue().setAlpha(fieldOk ? 1f : 0.4f);
        }
        sbFieldHint.setText(on && !st.soundFieldAvailable
                ? T.t("Die Soundbar lässt den Klangmodus beim aktuellen Ton gerade nicht wählen.") : "");
        sbFieldHint.setVisibility(sbFieldHint.getText().length() == 0 ? View.GONE : View.VISIBLE);
        select(sbNight, on && "on".equals(st.night));
        select(sbVoice, on && "on".equals(st.voice));
        select(sbEnh, on && "on".equals(st.enhancer));
        sbSub.setText(on && st.sub >= 0 ? String.valueOf(st.sub) : "–");
        sbRear.setText(on && st.rear >= 0 ? String.valueOf(st.rear) : "–");
        sbSync.setText(on && st.avSync >= 0 ? st.avSync + " ms" : "–");
    }

    private void select(TextView t, boolean selected) {
        t.setBackground(ripple(selected ? ACCENT : BTN, dp(16)));
        t.setTextColor(selected ? 0xFFFFFFFF : TXT);
    }

    private View buildSoundPage() {
        LinearLayout p = page();

        p.addView(label("Soundbar"));
        p.addView(row(56, key(T.t("Soundbar an/aus"), 15, () -> {
            boolean on = sonyState != null && sonyState.on;
            sonyDo(s -> s.power(!on));
        }, false)));

        p.addView(label(T.t("Lautstärke")));
        sbVolume = text("–", 28, TXT);
        sbVolume.setGravity(Gravity.CENTER);
        sbVolume.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        sbVolume.setBackground(round(CARD, dp(16)));
        p.addView(row(64, key("−", 28, () -> volStep(-1), true), sbVolume,
                key("+", 28, () -> volStep(1), true), key("🔇", 22, this::mute, false)));

        p.addView(label(T.t("Eingang")));
        p.addView(row(52, inputKey("TV", SonyAudio.IN_TV), inputKey("HDMI", SonyAudio.IN_HDMI1),
                inputKey("Bluetooth", SonyAudio.IN_BT)));

        p.addView(label(T.t("Klangmodus")));
        p.addView(row(52, fieldKey("Auto", "auto"), fieldKey(T.t("Kino"), "cinemaStudio"),
                fieldKey(T.t("Musik"), "music"), fieldKey("Standard", "standard")));
        sbFieldHint = text("", 12, SUB);
        sbFieldHint.setPadding(dp(8), 0, dp(8), dp(4));
        p.addView(sbFieldHint);

        p.addView(label(T.t("Klang-Extras")));
        sbNight = toggleKey(T.t("Nacht"), "nightMode", () -> sonyState == null ? "" : sonyState.night);
        sbVoice = toggleKey(T.t("Sprache"), "voice", () -> sonyState == null ? "" : sonyState.voice);
        sbEnh = toggleKey(T.t("Raumklang+"), "soundEnhancer", () -> sonyState == null ? "" : sonyState.enhancer);
        p.addView(row(52, sbNight, sbVoice, sbEnh));

        p.addView(label(T.t("Pegel")));
        sbSub = levelValue();
        p.addView(levelRow("Subwoofer", sbSub, "subwooferLevel", 0, 12, 1, () -> sonyState == null ? -1 : sonyState.sub));
        sbRear = levelValue();
        p.addView(levelRow(T.t("Rücklautspr."), sbRear, "rearspeakerLevel", 0, 12, 1, () -> sonyState == null ? -1 : sonyState.rear));
        sbSync = levelValue();
        p.addView(levelRow(T.t("Lippensync"), sbSync, "avSyncMs", 0, 300, 25, () -> sonyState == null ? -1 : sonyState.avSync));
        updateSonyViews();
        return scroll(p);
    }

    private interface StrGetter { String get(); }
    private interface IntGetter { int get(); }

    private TextView inputKey(String label, String uri) {
        TextView k = key(label, 15, () -> {
            if (sonyState != null) { sonyState.input = uri; updateSonyViews(); }
            sonyDo(s -> s.input(uri));
        }, false);
        sbInputs.put(uri, k);
        return k;
    }

    private TextView fieldKey(String label, String value) {
        TextView k = key(label, 14, () -> {
            if (sonyState == null || !sonyState.soundFieldAvailable) { toast(T.t("Klangmodus gerade nicht wählbar")); return; }
            sonyState.soundField = value;
            updateSonyViews();
            sonyDo(s -> s.sound("soundField", value));
        }, false);
        sbFields.put(value, k);
        return k;
    }

    private TextView toggleKey(String label, String target, StrGetter current) {
        return key(label, 15, () -> {
            if (sonyState == null || !sonyState.on) { toast(T.t("Soundbar ist aus")); return; }
            String next = "on".equals(current.get()) ? "off" : "on";
            if ("nightMode".equals(target)) sonyState.night = next;
            else if ("voice".equals(target)) sonyState.voice = next;
            else sonyState.enhancer = next;
            updateSonyViews();
            sonyDo(s -> s.sound(target, next));
        }, false);
    }

    private TextView levelValue() {
        TextView v = text("–", 18, TXT);
        v.setGravity(Gravity.CENTER);
        v.setBackground(round(CARD, dp(16)));
        return v;
    }

    private LinearLayout levelRow(String name, TextView value, String target, int min, int max, int step, IntGetter cur) {
        TextView n = text(name, 14, SUB);
        n.setGravity(Gravity.CENTER_VERTICAL);
        n.setPadding(dp(8), 0, 0, 0);
        Runnable down = () -> changeLevel(target, cur.get(), -step, min, max);
        Runnable up = () -> changeLevel(target, cur.get(), step, min, max);
        return row(52, n, key("−", 22, down, false), value, key("+", 22, up, false));
    }

    private void changeLevel(String target, int current, int delta, int min, int max) {
        if (sonyState == null || !sonyState.on || current < 0) { toast(T.t("Soundbar ist aus")); return; }
        int next = Math.max(min, Math.min(max, current + delta));
        if (next == current) return;
        if ("subwooferLevel".equals(target)) sonyState.sub = next;
        else if ("rearspeakerLevel".equals(target)) sonyState.rear = next;
        else sonyState.avSync = next;
        updateSonyViews();
        sonyDo(s -> s.sound(target, String.valueOf(next)));
    }

    // ------------------------------------------------------------------ Oberfläche

    private View buildRoot() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });

        // Kopf
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setPadding(dp(18), dp(12), dp(8), dp(6));
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(T.t("Fernbedienung"), 24, TXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titles.addView(title);
        tvDot = text("●", 12, WARN);
        tvStatus = text(T.t("Fernseher: …"), 13, SUB);
        rxDot = text("●", 12, WARN);
        rxStatus = text(T.t("Receiver: …"), 13, SUB);
        LinearLayout tvRow = statusRow(tvDot, tvStatus);
        tvRow.setBackground(ripple(0x00000000, dp(8)));
        tvRow.setOnClickListener(v -> showTvChooser());
        titles.addView(tvRow);
        titles.addView(only(rxOnly, statusRow(rxDot, rxStatus)));
        sbDot = text("●", 12, WARN);
        sbStatus = text(T.t("Soundbar: …"), 13, SUB);
        titles.addView(only(sbOnly, statusRow(sbDot, sbStatus)));
        TextView timerDot = text("●", 12, WARN);
        timerHead = text("", 13, WARN);
        timerHeadRow = statusRow(timerDot, timerHead);
        timerHeadRow.setVisibility(View.GONE);
        titles.addView(timerHeadRow);
        head.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView gear = text("⚙", 24, SUB);
        gear.setGravity(Gravity.CENTER);
        gear.setBackground(ripple(0x00000000, dp(24)));
        gear.setOnClickListener(v -> showDeviceSetup(false));
        head.addView(gear, new LinearLayout.LayoutParams(dp(48), dp(48)));
        root.addView(head);

        // Reiter
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setPadding(dp(12), dp(4), dp(12), dp(4));
        tabBar.setBackground(round(CARD, dp(22)));
        String[] names = {T.t("Steuerung"), T.t("Sender"), "Sound", T.t("Mehr")};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView t = text(names[i], 15, SUB);
            t.setGravity(Gravity.CENTER);
            t.setOnClickListener(v -> showPage(idx));
            tabs[i] = t;
            tabBar.addView(t, new LinearLayout.LayoutParams(0, dp(40), 1f));
        }
        LinearLayout.LayoutParams tbl = new LinearLayout.LayoutParams(-1, -2);
        tbl.setMargins(dp(14), dp(4), dp(14), dp(6));
        root.addView(tabBar, tbl);

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1f));
        pages[0] = buildControlPage();
        pages[1] = buildChannelPage();
        pages[2] = buildSoundPage();
        pages[3] = buildMorePage();
        for (View p : pages) content.addView(p, new FrameLayout.LayoutParams(-1, -1));
        rxOnly.add(tabs[1]);
        sbOnly.add(tabs[2]);
        return root;
    }

    // ------------------------------------------------------------------ Eingerichtete Geräte

    private final List<View> rxOnly = new ArrayList<>(), sbOnly = new ArrayList<>(), piOnly = new ArrayList<>(), demoOnly = new ArrayList<>();
    private TextView capVol, capProg;

    private <T extends View> T only(List<View> group, T v) { group.add(v); return v; }

    // ---- Mehrere Fernseher: Liste [{type, ip, name}] in "tvs"; der aktive steht zusätzlich in tv_type/tv_ip/tv_name

    private List<Map<String, Object>> tvList() {
        List<Map<String, Object>> r = new ArrayList<>();
        try {
            Object o = Json.parse(prefs.getString("tvs", "[]"));
            if (o instanceof List) for (Object e : (List<?>) o) r.add(Json.obj(e));
        } catch (Exception ignored) {}
        return r;
    }

    private void saveTvList(List<Map<String, Object>> l) { prefs.edit().putString("tvs", Json.write(l)).apply(); }

    /** Macht einen Fernseher aktiv – samt „seinen“ Geräten (Receiver, Soundbar, Timer-Dienst). */
    private void activateTv(Map<String, Object> t) {
        SharedPreferences.Editor e = prefs.edit()
                .putString("tv_type", t == null ? "" : Json.str(t, "type"))
                .putString("tv_ip", t == null ? "" : Json.str(t, "ip"))
                .putString("tv_name", t == null ? "" : DeviceFinder.unescape(Json.str(t, "name")));
        if (t != null) {
            e.putString("rx_ip", Json.str(t, "rx")).putString("sb_ip", Json.str(t, "sb")).putString("pi_ip", Json.str(t, "pi"));
        }
        e.apply();
    }

    /** Bis v2.5 galten Receiver/Soundbar/Timer für alle Fernseher: dem aktiven Fernseher zuordnen, den anderen keine. */
    private void migrateRooms() {
        List<Map<String, Object>> l = tvList();
        boolean changed = false;
        String active = prefs.getString("tv_ip", "");
        for (Map<String, Object> t : l) {
            if (t.containsKey("rx")) continue;
            boolean mine = Json.str(t, "ip").equals(active);
            t.put("rx", mine ? prefs.getString("rx_ip", "") : "");
            t.put("sb", mine ? prefs.getString("sb_ip", "") : "");
            t.put("pi", mine ? prefs.getString("pi_ip", "") : "");
            changed = true;
        }
        if (changed) saveTvList(l);
    }

    /** Ältere Versionen kannten nur einen Fernseher (tv_type/tv_ip): in die Liste übernehmen. */
    private void migrateTvList() {
        if (prefs.contains("tvs")) return;
        String ip = prefs.getString("tv_ip", "");
        List<Map<String, Object>> l = new ArrayList<>();
        if (!ip.isEmpty()) {
            String type = prefs.getString("tv_type", "androidtv");
            l.add(Json.map("type", type.isEmpty() ? "androidtv" : type, "ip", ip,
                    "name", prefs.getString("tv_name", T.t("Fernseher")).isEmpty() ? T.t("Fernseher") : prefs.getString("tv_name", T.t("Fernseher"))));
        }
        saveTvList(l);
    }

    /** Neue Adresse eines Fernsehers übernehmen (automatische Suche), samt LG-Schlüssel und MACs. */
    private void moveTvIp(String oldIp, String newIp) {
        List<Map<String, Object>> l = tvList();
        for (Map<String, Object> t : l) if (oldIp.equals(Json.str(t, "ip"))) t.put("ip", newIp);
        saveTvList(l);
        SharedPreferences.Editor e = prefs.edit().putString("tv_ip", newIp);
        for (String k : new String[]{"webos_key_", "samsung_token_", "tv_macs_"}) {
            String v = prefs.getString(k + oldIp, "");
            if (!v.isEmpty()) e.putString(k + newIp, v);
        }
        e.apply();
    }

    private boolean multiTv() { return tvList().size() > 1; }

    /** Fernseher-Auswahl (Tipp auf die Fernseher-Zeile oben). */
    private void showTvChooser() {
        List<Map<String, Object>> l = tvList();
        if (demo()) { toast(T.t("Im Demo-Modus gibt es nur den Demo-Fernseher.")); return; }
        if (l.size() < 2) { if (l.isEmpty()) showDeviceSetup(false); return; }
        String[] names = new String[l.size()];
        int active = 0;
        for (int i = 0; i < l.size(); i++) {
            names[i] = DeviceFinder.unescape(Json.str(l.get(i), "name"));
            if (Json.str(l.get(i), "ip").equals(prefs.getString("tv_ip", ""))) active = i;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(T.t("Fernseher wählen"))
                .setSingleChoiceItems(names, active, (d, w) -> {
                    d.dismiss();
                    if (Json.str(l.get(w), "ip").equals(prefs.getString("tv_ip", ""))) return;
                    activateTv(l.get(w));   // bringt Receiver, Soundbar und Timer dieses Fernsehers mit
                    tvOn = true;
                    tvMuted = false;
                    reloadDevices();
                })
                .setNegativeButton(T.t("Abbrechen"), null)
                .show();
    }

    private boolean demo() { return prefs.getBoolean("demo", false); }
    private boolean hasRx() { return demo() || !prefs.getString("rx_ip", "").isEmpty(); }
    private boolean hasSb() { return demo() || !prefs.getString("sb_ip", "").isEmpty(); }
    private boolean hasPi() { return demo() || !prefs.getString("pi_ip", "").isEmpty(); }

    /** Anmeldung am Receiver (OpenWebif mit Passwort), pro Adresse: {Benutzer, Passwort}, leer = ohne. */
    private String[] rxAuth(String ip) { return rxAuth(prefs, ip); }

    static String[] rxAuth(SharedPreferences prefs, String ip) {
        Map<String, Object> m = Json.obj(parseOrNull(prefs.getString("rx_auth_" + ip, "")));
        return new String[]{Json.str(m, "user"), Json.str(m, "pass")};
    }

    private static Object parseOrNull(String s) {
        try { return s.isEmpty() ? null : Json.parse(s); } catch (Exception e) { return null; }
    }

    private void putRxAuth(SharedPreferences.Editor e, String ip, String user, String pass) {
        if (ip.isEmpty()) return;
        if (user.isEmpty()) e.remove("rx_auth_" + ip);
        else e.putString("rx_auth_" + ip, Json.write(Json.map("user", user, "pass", pass)));
    }

    /** Receiver, Soundbar und Timer-Dienst anlegen – im Demo-Modus simuliert. */
    private void createDevices() {
        boolean d = demo();
        String rxIp = prefs.getString("rx_ip", "");
        String[] cred = rxAuth(rxIp);
        rx = d ? new Demo.Receiver() : new OpenWebif(rxIp, cred[0], cred[1]);
        sony = d ? new Demo.Soundbar() : new SonyAudio(prefs.getString("sb_ip", ""));
        pi = d ? new Demo.Pi() : new HeimkinoPi(prefs.getString("pi_ip", ""));
    }

    /** Demo-Modus ein- oder ausschalten (die echte Einrichtung bleibt dabei erhalten). */
    private void setDemo(boolean on) {
        prefs.edit().putBoolean("demo", on).putBoolean("setup_done", true).apply();
        reloadDevices();
        if (on) toast(T.t("Demo-Modus: Alle Geräte sind nur simuliert."));
        else if (tvList().isEmpty() && !hasRx() && !hasSb()) showDeviceSetup(false);
    }

    /** Blendet Bereiche für nicht eingerichtete Geräte aus. */
    private void applyConfig() {
        for (View v : rxOnly) v.setVisibility(hasRx() ? View.VISIBLE : View.GONE);
        for (View v : sbOnly) v.setVisibility(hasSb() ? View.VISIBLE : View.GONE);
        for (View v : piOnly) v.setVisibility(hasPi() ? View.VISIBLE : View.GONE);
        for (View v : demoOnly) v.setVisibility(demo() ? View.VISIBLE : View.GONE);
        if (!hasRx() && navToReceiver) setNavTarget(false);
        capVol.setText(hasSb() ? T.t("Lautstärke (Soundbar)") : T.t("Lautstärke (Fernseher)"));
        capProg.setText(hasRx() ? T.t("Programm (Receiver)") : T.t("Programm (Fernseher)"));
        int tab = prefs.getInt("tab", 0);
        if ((tab == 1 && !hasRx()) || (tab == 2 && !hasSb())) showPage(0);
    }

    private void chKey(boolean up) {
        if (hasRx()) rxKey(up ? OpenWebif.CH_UP : OpenWebif.CH_DOWN);
        else tvKey(up ? TvDriver.KEY_CH_UP : TvDriver.KEY_CH_DOWN);
    }

    private void showPage(int i) {
        if (i < 0 || i >= pages.length) i = 0;
        for (int k = 0; k < pages.length; k++) {
            pages[k].setVisibility(k == i ? View.VISIBLE : View.GONE);
            tabs[k].setTextColor(k == i ? 0xFFFFFFFF : SUB);
            tabs[k].setBackground(k == i ? round(ACCENT, dp(18)) : null);
        }
        prefs.edit().putInt("tab", i).apply();
    }

    private View buildControlPage() {
        LinearLayout p = page();

        p.addView(label(T.t("Ein / Aus")));
        p.addView(row(56,
                key(T.t("TV an/aus"), 15, () -> tvKey(TvDriver.KEY_POWER), false),
                only(rxOnly, key(T.t("Receiver an/aus"), 14, this::rxPower, false)),
                key(T.t("Eingang"), 15, () -> tvKey(TvDriver.KEY_INPUT), false)));

        p.addView(only(piOnly, label(T.t("Ausschalt-Timer · schaltet alles aus"))));
        timerInfo = text("…", 14, SUB);
        timerInfo.setPadding(dp(8), dp(2), dp(8), dp(2));
        p.addView(only(piOnly, timerInfo));
        p.addView(only(piOnly, row(48,
                key(T.t("15 Min"), 14, () -> piTimer(15), false),
                key(T.t("30 Min"), 14, () -> piTimer(30), false),
                key(T.t("60 Min"), 14, () -> piTimer(60), false),
                key(T.t("90 Min"), 14, () -> piTimer(90), false))));
        TextView allOff = key(T.t("Alles aus"), 14, this::confirmAllOff, false);
        allOff.setTextColor(ERR);
        p.addView(only(piOnly, row(48, key(T.t("Uhrzeit …"), 14, this::pickTimerTime, false),
                key(T.t("Timer stopp"), 14, () -> piDo(HeimkinoPi::stop, T.t("Timer gestoppt")), false), allOff)));

        p.addView(only(rxOnly, label(T.t("Steuerkreuz bedient"))));
        LinearLayout seg = new LinearLayout(this);
        seg.setBackground(round(CARD, dp(20)));
        seg.setPadding(dp(4), dp(4), dp(4), dp(4));
        segTv = text(T.t("Fernseher"), 15, TXT);
        segRx = text("Receiver", 15, TXT);
        for (TextView t : new TextView[]{segTv, segRx}) {
            t.setGravity(Gravity.CENTER);
            seg.addView(t, new LinearLayout.LayoutParams(0, dp(38), 1f));
        }
        segTv.setOnClickListener(v -> setNavTarget(false));
        segRx.setOnClickListener(v -> setNavTarget(true));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.setMargins(dp(5), dp(2), dp(5), dp(8));
        p.addView(only(rxOnly, seg), sl);

        // Steuerkreuz
        p.addView(row(74, new Space(this), navKey("▲", TvDriver.KEY_UP, OpenWebif.UP), new Space(this)));
        TextView ok = key("OK", 20, () -> nav(TvDriver.KEY_OK, OpenWebif.OK), false);
        ok.setBackground(ripple(ACCENT, dp(37)));
        p.addView(row(74, navKey("◀", TvDriver.KEY_LEFT, OpenWebif.LEFT), ok, navKey("▶", TvDriver.KEY_RIGHT, OpenWebif.RIGHT)));
        p.addView(row(74, new Space(this), navKey("▼", TvDriver.KEY_DOWN, OpenWebif.DOWN), new Space(this)));

        navA = key("", 15, () -> nav(TvDriver.KEY_BACK, OpenWebif.EXIT), false);
        navB = key("", 15, () -> nav(TvDriver.KEY_HOME, OpenWebif.MENU), false);
        navC = key("", 15, () -> nav(TvDriver.KEY_PLAY_PAUSE, OpenWebif.EPG), false);
        p.addView(row(52, navA, navB, navC));
        setNavTarget(prefs.getBoolean("nav_rx", false));

        capVol = caption(T.t("Lautstärke (Soundbar)"));
        capProg = caption(T.t("Programm (Receiver)"));
        p.addView(row(22, capVol, capProg));
        p.addView(row(56, key("Vol +", 17, () -> volStep(1), true),
                key("P +", 17, () -> chKey(true), true)));
        p.addView(row(56, key(T.t("🔇  Stumm"), 15, this::mute, false),
                key("Info", 15, () -> { if (hasRx()) rxKey(OpenWebif.INFO); else tvKey(TvDriver.KEY_INFO); }, false)));
        p.addView(row(56, key("Vol −", 17, () -> volStep(-1), true),
                key("P −", 17, () -> chKey(false), true)));

        p.addView(label(T.t("Apps auf dem Fernseher")));
        p.addView(row(52,
                appKey("Netflix", 0xFFE50914, TvDriver.APP_NETFLIX),
                appKey("Prime", 0xFF1FA2E8, TvDriver.APP_PRIME),
                appKey("YouTube", 0xFFFF3B3B, TvDriver.APP_YOUTUBE),
                appKey("Disney+", 0xFF5B8CFF, TvDriver.APP_DISNEY)));
        return scroll(p);
    }

    private void setNavTarget(boolean receiver) {
        if (receiver && !hasRx()) receiver = false;
        navToReceiver = receiver;
        prefs.edit().putBoolean("nav_rx", receiver).apply();
        segTv.setBackground(receiver ? null : round(BTN, dp(16)));
        segRx.setBackground(receiver ? round(BTN, dp(16)) : null);
        segTv.setTextColor(receiver ? SUB : TXT);
        segRx.setTextColor(receiver ? TXT : SUB);
        navA.setText(receiver ? "Exit" : T.t("↩  Zurück"));
        navB.setText(receiver ? T.t("Menü") : "⌂  Home");
        navC.setText(receiver ? "EPG" : "⏯");
    }

    private void nav(int tvCode, int rxCode) {
        if (navToReceiver) rxKey(rxCode); else tvKey(tvCode);
    }

    private TextView navKey(String label, int tvCode, int rxCode) {
        TextView k = key(label, 22, () -> nav(tvCode, rxCode), true);
        k.setBackground(ripple(BTN, dp(37)));
        return k;
    }

    private TextView appKey(String label, int color, String link) {
        TextView k = key(label, 14, () -> tvApp(link), false);
        k.setTextColor(color);
        k.setTypeface(Typeface.DEFAULT_BOLD);
        return k;
    }

    private View buildChannelPage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(14), dp(4), dp(14), 0);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        bouquetSpinner = new Spinner(this, Spinner.MODE_DROPDOWN);
        bouquetSpinner.setBackground(round(CARD, dp(14)));
        bouquetSpinner.setPopupBackgroundDrawable(round(CARD, dp(14)));
        bouquetSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            boolean first = true;
            @Override public void onItemSelected(AdapterView<?> a, View v, int pos, long id) {
                if (first) { first = false; return; } // erste Auswahl kommt von loadBouquets
                if (pos < bouquets.size()) {
                    prefs.edit().putString("bouquet", bouquets.get(pos)[0]).apply();
                    loadChannels(bouquets.get(pos)[0]);
                }
            }
            @Override public void onNothingSelected(AdapterView<?> a) {}
        });
        top.addView(bouquetSpinner, new LinearLayout.LayoutParams(0, dp(48), 1f));
        TextView refresh = key("↻", 22, () -> {
            picons.clear();
            piconMiss.clear();
            int pos = bouquetSpinner.getSelectedItemPosition();
            if (bouquets.isEmpty() || pos < 0) loadBouquets(); else loadChannels(bouquets.get(pos)[0]);
            refreshReceiver();
        }, false);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(dp(48), dp(48));
        rl.leftMargin = dp(8);
        top.addView(refresh, rl);
        p.addView(top);

        channelHint = text("", 14, SUB);
        channelHint.setPadding(dp(4), dp(16), dp(4), dp(8));
        p.addView(channelHint);

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        list.setClipToPadding(false);
        list.setPadding(0, dp(6), 0, dp(12));
        channelAdapter = new ChannelAdapter();
        list.setAdapter(channelAdapter);
        list.setOnItemClickListener((a, v, pos, id) -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            zap(channels.get(pos));
        });
        list.setOnItemLongClickListener((a, v, pos, id) -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            showEpg(channels.get(pos));
            return true;
        });
        p.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));
        return p;
    }

    private View buildMorePage() {
        LinearLayout outer = page();
        // Receiver-Block (wird ausgeblendet, wenn kein Receiver eingerichtet ist)
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        outer.addView(only(rxOnly, p));
        p.addView(label(T.t("Zahlen (Receiver)")));
        for (int r = 0; r < 3; r++) {
            TextView[] ks = new TextView[3];
            for (int c = 0; c < 3; c++) {
                int d = r * 3 + c + 1;
                ks[c] = key(String.valueOf(d), 20, () -> rxKey(OpenWebif.digit(d)), false);
            }
            p.addView(row(54, ks));
        }
        p.addView(row(54, key("Text", 15, () -> rxKey(OpenWebif.TEXT), false),
                key("0", 20, () -> rxKey(OpenWebif.digit(0)), false),
                key("Audio", 15, () -> rxKey(OpenWebif.AUDIO), false)));

        p.addView(label(T.t("Farbtasten (Receiver)")));
        p.addView(row(44, colorKey(0xFFE5484D, OpenWebif.RED), colorKey(0xFF3DD68C, OpenWebif.GREEN),
                colorKey(0xFFF5D90A, OpenWebif.YELLOW), colorKey(0xFF4F8CFF, OpenWebif.BLUE)));

        p.addView(label(T.t("Aufnahme & Wiedergabe (Receiver)")));
        p.addView(row(52, key("⏪", 18, () -> rxKey(OpenWebif.REWIND), false),
                key("⏯", 18, () -> rxKey(OpenWebif.PLAYPAUSE), false),
                key("⏩", 18, () -> rxKey(OpenWebif.FASTFORWARD), false)));
        // Aufnahme nur per langem Drücken, damit kein Aufnahme-Dialog versehentlich die Tasten blockiert
        TextView rec = key(T.t("●  Aufnahme"), 15, () -> toast(T.t("Zum Aufnehmen lange drücken")), false);
        rec.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            rxKey(OpenWebif.RECORD);
            return true;
        });
        rec.setTextColor(ERR);
        p.addView(row(52, rec, key(T.t("⏹  Stopp"), 15, () -> rxKey(OpenWebif.STOP), false),
                key(T.t("Aufnahmen"), 15, () -> rxKey(OpenWebif.PVR), false)));
        p.addView(row(52, key(T.t("Untertitel"), 15, () -> rxKey(OpenWebif.SUBTITLE), false),
                key(T.t("TV-Modus"), 15, () -> rxKey(OpenWebif.TV), false)));

        outer.addView(label(T.t("Fernseher")));
        outer.addView(row(52, key(T.t("Einstellungen"), 15, () -> tvKey(TvDriver.KEY_SETTINGS), false),
                key(T.t("Neu koppeln"), 15, this::repairTv, false)));
        outer.addView(row(52, key(T.t("Geräte einrichten"), 15, () -> showDeviceSetup(false), false)));
        outer.addView(row(52, key(T.t("Fehler oder Wunsch melden"), 15, this::showFeedback, false)));
        TextView demoOff = key(T.t("Demo beenden"), 15, () -> setDemo(false), false);
        demoOff.setTextColor(WARN);
        outer.addView(only(demoOnly, row(52, demoOff)));
        return scroll(outer);
    }

    private static final String ISSUE_URL = "https://github.com/SunnyDani1183/tv-remote/issues/new";

    /** Auswahl der Meldung. Die App schickt selbst nichts, sie öffnet nur das Formular im Browser. */
    private void showFeedback() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(20), dp(12), dp(20), 0);
        v.addView(text(T.t("Öffnet ein Formular auf GitHub im Browser (Konto nötig). Deine Meldung ist dort öffentlich. Bei einem Fehler gibt die App dabei ihre Version, das Handymodell und die Android-Version an GitHub weiter. Abgeschickt wird das Formular erst, wenn du es selbst tust."), 14, TXT));
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(T.t("Fehler oder Wunsch melden"))
                .setNegativeButton(T.t("Abbrechen"), null)
                .create();
        v.addView(row(52, key(T.t("Fehler melden"), 15, () -> { d.dismiss(); openIssueForm("1-fehler-bug.yml", true); }, false)));
        v.addView(row(52, key(T.t("Wunsch oder Idee"), 15, () -> { d.dismiss(); openIssueForm("2-wunsch-idea.yml", false); }, false)));
        v.addView(row(52, key(T.t("Rückmeldung oder Frage"), 15, () -> { d.dismiss(); openIssueForm("3-rueckmeldung-feedback.yml", false); }, false)));
        ScrollView sv = new ScrollView(this);
        sv.addView(v);
        d.setView(sv);
        d.show();
    }

    private void openIssueForm(String template, boolean withDevice) {
        android.net.Uri.Builder u = android.net.Uri.parse(ISSUE_URL).buildUpon().appendQueryParameter("template", template);
        if (withDevice) {
            u.appendQueryParameter("phone", Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE);
            try {
                u.appendQueryParameter("version", getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        }
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, u.build()));
        } catch (android.content.ActivityNotFoundException e) {
            toast(T.t("Kein Browser gefunden"));
        }
    }

    private TextView colorKey(int color, int code) {
        TextView k = key("", 14, () -> rxKey(code), false);
        k.setBackground(ripple(color, dp(14)));
        return k;
    }

    /**
     * Geräte einrichten in „Räumen“: Jeder Fernseher bekommt seine eigenen Geräte (Receiver, Soundbar,
     * Timer-Dienst). Wechselt man oben den Fernseher, wechseln diese mit. Ohne Fernseher gelten die Geräte allein.
     */
    private void showDeviceSetup(boolean firstStart) {
        android.app.Dialog d = new android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
        LinearLayout p = page();
        TextView title = text(firstStart ? T.t("Willkommen!") : T.t("Geräte einrichten"), 24, TXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setPadding(dp(8), dp(12), dp(8), dp(4));
        p.addView(title);
        TextView intro = text(T.t("Die App sucht in deinem WLAN nach Fernseher (Google TV, LG oder Samsung), Enigma2-Receiver und Sony-Soundbar. ")
                + T.t("Wähle danach aus, was du steuern möchtest."), 14, SUB);
        intro.setPadding(dp(8), 0, dp(8), dp(8));
        p.addView(intro);
        TextView search = key(T.t("Im Netz suchen"), 15, null, false);
        search.setTextColor(0xFFFFFFFF);
        search.setBackground(ripple(ACCENT, dp(16)));
        p.addView(row(50, search));
        TextView demoBtn = key(T.t("Ohne eigene Geräte: Demo ansehen"), 14, null, false);
        demoBtn.setOnClickListener(v -> { d.dismiss(); setDemo(true); });
        p.addView(row(44, demoBtn));
        TextView status = text("", 13, SUB);
        status.setPadding(dp(8), dp(4), dp(8), dp(4));
        p.addView(status);

        // Fernseher zum Ankreuzen
        p.addView(label(T.t("Fernseher (mehrere möglich)")));
        final LinearLayout tvBox = new LinearLayout(this);
        tvBox.setOrientation(LinearLayout.VERTICAL);
        tvBox.setPadding(dp(8), 0, dp(8), 0);
        p.addView(tvBox);

        // Geräte pro Fernseher
        p.addView(label(T.t("Geräte pro Fernseher")));
        TextView roomHint = text(T.t("Receiver, Soundbar und Timer gehören jeweils zu einem Fernseher. Wechselst du oben den Fernseher, wechseln sie mit."), 13, SUB);
        roomHint.setPadding(dp(8), 0, dp(8), dp(4));
        p.addView(roomHint);
        final LinearLayout roomsBox = new LinearLayout(this);
        roomsBox.setOrientation(LinearLayout.VERTICAL);
        roomsBox.setPadding(dp(8), 0, dp(8), dp(8));
        p.addView(roomsBox);

        // Bisherige Zuordnung: Schlüssel = TV-Adresse ("" = ohne Fernseher), Wert = {Receiver, Soundbar, Timer}
        final List<DeviceFinder.Found> found = new ArrayList<>();
        final Map<String, String[]> assign = new HashMap<>();
        setupCreds.clear();
        for (Map<String, Object> t : tvList())
            assign.put(Json.str(t, "ip"), new String[]{Json.str(t, "rx"), Json.str(t, "sb"), Json.str(t, "pi")});
        if (tvList().isEmpty())
            assign.put("", new String[]{prefs.getString("rx_ip", ""), prefs.getString("sb_ip", ""), prefs.getString("pi_ip", "")});

        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = () -> buildRooms(roomsBox, tvBox, found, assign, rebuild[0]);
        fillTvChecks(tvBox, new ArrayList<>(), rebuild[0]);
        rebuild[0].run();

        TextView save = key(T.t("Speichern"), 16, null, false);
        save.setTextColor(0xFFFFFFFF);
        save.setBackground(ripple(0xFF2FA36B, dp(16)));
        TextView cancel = key(firstStart ? T.t("Später") : T.t("Abbrechen"), 15, null, false);
        p.addView(row(52, cancel, save));
        root.addView(scroll(p), new LinearLayout.LayoutParams(-1, -1));

        Runnable runSearch = () -> {
            NetScan.Net hn = NetScan.homeNet(this);
            if (hn == null) { status.setText(T.t("Kein WLAN gefunden. Ist das Handy im Heimnetz?")); return; }
            int secs = hn.prefixes.size() > 1 ? 14 * hn.prefixes.size() : 27;
            final String where = hn.reduced
                    ? T.f("%1$s (Netz %2$s ist sehr groß, nur dieser Teil)", hn.searched, hn.network)
                    : hn.searched;
            status.setText(T.f("Suche in %1$s … (ca. %2$d Sekunden)", where, secs));
            search.setEnabled(false);
            net.execute(() -> {
                // Fest übers WLAN suchen, auch wenn ein VPN aktiv ist (außer das VPN verbietet es)
                boolean bound = hn.link != null && NetScan.canBind(hn.link);
                List<String> notes = new ArrayList<>();
                List<DeviceFinder.Found> result = DeviceFinder.find(hn.prefixes, bound ? hn.link : null, notes);
                if (hn.vpn) notes.add(0, bound
                        ? T.t("VPN ist aktiv. Falls ein Gerät sich nicht verbindet, VPN kurz ausschalten.")
                        : T.t("VPN ist aktiv, die Suche läuft durch das VPN. Fehlt ein Gerät, VPN kurz ausschalten und neu suchen."));
                String extra = notes.isEmpty() ? "" : "\n" + android.text.TextUtils.join("\n", notes);
                ui.post(() -> {
                    search.setEnabled(true);
                    status.setText((result.isEmpty()
                            ? T.f("Nichts gefunden in %1$s. Sind die Geräte eingeschaltet und im selben WLAN?", where)
                            : T.f("%1$d Gerät(e) gefunden in %2$s.", result.size(), where)) + extra);
                    found.clear();
                    found.addAll(result);
                    List<DeviceFinder.Found> tvs = new ArrayList<>();
                    for (DeviceFinder.Found f : result) if (f.category.equals(DeviceFinder.TV)) tvs.add(f);
                    fillTvChecks(tvBox, tvs, rebuild[0]);
                    rebuild[0].run();
                });
            });
        };
        search.setOnClickListener(v -> runSearch.run());
        cancel.setOnClickListener(v -> {
            if (firstStart) prefs.edit().putBoolean("setup_done", true).apply();
            d.dismiss();
        });
        save.setOnClickListener(v -> {
            saveRooms(tvBox, assign);
            prefs.edit().putBoolean("setup_done", true).apply();
            d.dismiss();
            reloadDevices();
        });

        d.setContentView(root);
        if (d.getWindow() != null) {
            d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            d.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(BG));
        }
        d.show();
        if (firstStart) runSearch.run();
    }

    private static String shortTvName(String found) {
        return found.replace(" (Google TV)", "").replace(" (webOS)", "").replace(" (Tizen)", "").trim();
    }

    /** Fernseher zum Ankreuzen: gefundene, bereits eingerichtete und je Art „von Hand“. Tag = {typ, ip|manual, name}. */
    private void fillTvChecks(LinearLayout box, List<DeviceFinder.Found> found, Runnable onChange) {
        // Bisher angekreuzte (auch von Hand eingegebene) Fernseher beim Neuaufbau erhalten
        Set<String> wasChecked = new HashSet<>();
        for (String[] t : checkedTvs(box)) wasChecked.add(t[1]);
        boolean firstBuild = box.getChildCount() == 0;
        box.removeAllViews();
        List<Map<String, Object>> current = tvList();
        Set<String> currentIps = new HashSet<>();
        for (Map<String, Object> t : current) currentIps.add(Json.str(t, "ip"));
        Set<String> shown = new HashSet<>();
        for (DeviceFinder.Found f : found) {
            String name = shortTvName(f.name);
            boolean on = firstBuild ? currentIps.contains(f.ip) : (wasChecked.contains(f.ip) || currentIps.contains(f.ip));
            box.addView(tvCheck(name + "  ·  " + f.ip, new String[]{f.type, f.ip, name}, on, onChange));
            shown.add(f.ip);
        }
        for (Map<String, Object> t : current) {
            String ip = Json.str(t, "ip");
            if (shown.contains(ip)) continue;
            boolean on = firstBuild || wasChecked.contains(ip);
            box.addView(tvCheck(DeviceFinder.unescape(Json.str(t, "name")) + "  ·  " + ip, new String[]{Json.str(t, "type"), ip, DeviceFinder.unescape(Json.str(t, "name"))}, on, onChange));
        }
        for (String[] m : new String[][]{{"androidtv", "Google TV"}, {"webos", "LG"}, {"tizen", "Samsung"}}) {
            box.addView(tvCheck(m[1] + T.t(", Adresse von Hand:"), new String[]{m[0], "manual", m[1]}, false, onChange));
            EditText ip = new EditText(this);
            ip.setHint(T.t("IP-Adresse, z. B. 192.168.0.50"));
            ip.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            ip.setTextColor(TXT);
            ip.setHintTextColor(SUB);
            LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(-1, -2);
            il.setMargins(dp(32), 0, 0, 0);
            box.addView(ip, il);
        }
    }

    private android.widget.CheckBox tvCheck(String label, String[] tag, boolean checked, Runnable onChange) {
        android.widget.CheckBox c = new android.widget.CheckBox(this);
        c.setText(label);
        c.setTextColor(TXT);
        c.setTextSize(15);
        c.setButtonTintList(ColorStateList.valueOf(ACCENT));
        c.setPadding(dp(6), dp(8), dp(6), dp(8));
        c.setTag(tag);
        c.setChecked(checked);
        c.setOnCheckedChangeListener((b, on) -> onChange.run());
        return c;
    }

    /** Angekreuzte Fernseher: {Schlüssel für die Zuordnung, Adresse (bei Hand-Eingabe „manual:typ“), Name, Typ}. */
    private List<String[]> checkedTvs(LinearLayout box) {
        List<String[]> r = new ArrayList<>();
        for (int i = 0; i < box.getChildCount(); i++) {
            View v = box.getChildAt(i);
            if (!(v instanceof android.widget.CheckBox) || !((android.widget.CheckBox) v).isChecked()) continue;
            String[] tag = (String[]) v.getTag();
            if ("manual".equals(tag[1])) {
                String ip = ((EditText) box.getChildAt(i + 1)).getText().toString().trim();
                r.add(new String[]{"manual:" + tag[0], ip, ip.isEmpty() ? tag[2] : tag[2] + " " + ip, tag[0]});
            } else {
                r.add(new String[]{tag[1], tag[1], tag[2], tag[0]});
            }
        }
        return r;
    }

    /** Baut pro angekreuztem Fernseher die Auswahl für Receiver, Soundbar und Timer-Dienst. */
    private void buildRooms(LinearLayout roomsBox, LinearLayout tvBox, List<DeviceFinder.Found> found,
                            Map<String, String[]> assign, Runnable rebuild) {
        roomsBox.removeAllViews();
        List<String[]> tvs = checkedTvs(tvBox);
        if (tvs.isEmpty()) tvs.add(new String[]{"", "", T.t("Ohne Fernseher"), ""});
        // Neuer Fernseher ohne bisherige Geräte: Hat noch kein Raum Geräte, das Gefundene vorschlagen
        boolean anyAssigned = false;
        for (String[] t : tvs) {
            String[] a = assign.get(t[0]);
            if (a != null && (!a[0].isEmpty() || !a[1].isEmpty() || !a[2].isEmpty())) anyAssigned = true;
        }
        for (String[] t : tvs) {
            String[] a = assign.get(t[0]);
            if (a == null) {
                a = new String[]{"", "", ""};
                if (!anyAssigned) {
                    a[0] = firstFound(found, DeviceFinder.RECEIVER);
                    a[1] = firstFound(found, DeviceFinder.SOUNDBAR);
                    a[2] = firstFound(found, DeviceFinder.PI);
                    anyAssigned = true;
                }
                assign.put(t[0], a);
            }
            TextView head = text(t[2], 16, TXT);
            head.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            head.setPadding(dp(4), dp(12), dp(4), dp(2));
            roomsBox.addView(head);
            roomsBox.addView(roomRow(T.t("Receiver"), DeviceFinder.RECEIVER, a, 0, found, rebuild));
            roomsBox.addView(roomRow("Soundbar", DeviceFinder.SOUNDBAR, a, 1, found, rebuild));
            roomsBox.addView(roomRow(T.t("Timer-Dienst"), DeviceFinder.PI, a, 2, found, rebuild));
        }
    }

    private static String firstFound(List<DeviceFinder.Found> found, String cat) {
        for (DeviceFinder.Found f : found) if (f.category.equals(cat)) return f.ip;
        return "";
    }

    /** Eine Zeile „Receiver: [Auswahl]“. Auswahl: Keins, Gefundenes, bisherige Adresse, „Adresse eingeben …“. */
    private View roomRow(String name, String cat, String[] a, int idx, List<DeviceFinder.Found> found, Runnable rebuild) {
        final List<String> values = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        values.add("");
        labels.add(T.t("Keins"));
        Set<String> seen = new HashSet<>();
        for (DeviceFinder.Found f : found) {
            if (!f.category.equals(cat) || !seen.add(f.ip)) continue;
            values.add(f.ip);
            labels.add(f.name + "  ·  " + f.ip);
        }
        if (!a[idx].isEmpty() && !seen.contains(a[idx])) {
            values.add(a[idx]);
            labels.add(a[idx]);
        }
        values.add("?");
        labels.add(T.t("Adresse eingeben …"));

        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        TextView n = text(name, 14, SUB);
        r.addView(n, new LinearLayout.LayoutParams(dp(96), -2));
        Spinner s = new Spinner(this, Spinner.MODE_DROPDOWN);
        s.setBackground(round(CARD, dp(12)));
        s.setPopupBackgroundDrawable(round(CARD, dp(12)));
        s.setAdapter(new DarkAdapter(labels));
        int sel = Math.max(0, values.indexOf(a[idx]));
        s.setSelection(sel);
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (!"?".equals(values.get(pos))) {
                    String old = a[idx], now = values.get(pos);
                    a[idx] = now;
                    if (DeviceFinder.RECEIVER.equals(cat) && !old.equals(now)) {
                        // Neue Adresse derselben Box: Anmeldung mitnehmen
                        String[] oc = creds(old), nc = creds(now);
                        if (!old.isEmpty() && !now.isEmpty() && !oc[0].isEmpty() && nc[0].isEmpty()) setupCreds.put(now, oc.clone());
                        boolean needs = false;
                        for (DeviceFinder.Found f : found) if (f.ip.equals(now) && f.needsAuth) needs = true;
                        rebuild.run();
                        if (needs && creds(now)[0].isEmpty()) showRxLogin(now, rebuild);
                    }
                    return;
                }
                EditText ip = new EditText(MainActivity.this);
                ip.setHint(T.t("IP-Adresse, z. B. 192.168.0.50"));
                ip.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
                new AlertDialog.Builder(MainActivity.this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle(name + ": " + T.t("IP-Adresse"))
                        .setView(ip)
                        .setPositiveButton("OK", (dd, w) -> {
                            String v = ip.getText().toString().trim();
                            if (!v.isEmpty()) {
                                String[] oc = creds(a[idx]);
                                if (DeviceFinder.RECEIVER.equals(cat) && !oc[0].isEmpty() && creds(v)[0].isEmpty())
                                    setupCreds.put(v, oc.clone());   // Adresswechsel: Anmeldung mitnehmen
                                a[idx] = v;
                            }
                            rebuild.run();
                        })
                        .setNegativeButton(T.t("Abbrechen"), (dd, w) -> rebuild.run())
                        .setOnCancelListener(dd -> rebuild.run())
                        .show();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        r.addView(s, new LinearLayout.LayoutParams(0, dp(44), 1f));
        r.setPadding(0, dp(3), 0, dp(3));
        if (!DeviceFinder.RECEIVER.equals(cat) || a[idx].isEmpty()) return r;

        // Receiver: Anmeldung (nur nötig, wenn im OpenWebif ein Passwort gesetzt ist)
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(r);
        final String ip = a[idx];
        String user = creds(ip)[0];
        TextView login = text(user.isEmpty() ? T.t("Anmeldung: keine (antippen zum Ändern)") : T.t("Anmeldung: ") + user, 13, ACCENT);
        login.setPadding(dp(96), dp(2), dp(4), dp(6));
        login.setOnClickListener(v -> showRxLogin(ip, rebuild));
        box.addView(login);
        return box;
    }

    /** Anmeldedaten pro Receiver-Adresse während der Einrichtung (gespeichert wird erst mit „Speichern“). */
    private final Map<String, String[]> setupCreds = new HashMap<>();

    private String[] creds(String ip) {
        if (ip.isEmpty()) return new String[]{"", ""};
        String[] c = setupCreds.get(ip);
        return c != null ? c : rxAuth(ip);
    }

    /** Benutzer und Passwort für den Receiver abfragen (OpenWebif mit Passwortschutz). */
    private void showRxLogin(String ip, Runnable rebuild) {
        String[] c = creds(ip);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        TextView hint = text(T.t("Nur nötig, wenn im OpenWebif des Receivers ein Passwort gesetzt ist (Benutzer meist „root“)."), 14, SUB);
        EditText user = new EditText(this);
        user.setHint(T.t("Benutzer"));
        user.setText(c[0].isEmpty() ? "root" : c[0]);
        user.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText pass = new EditText(this);
        pass.setHint(T.t("Passwort"));
        pass.setText(c[1]);
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(hint);
        box.addView(user);
        box.addView(pass);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(T.t("Receiver-Anmeldung") + " · " + ip)
                .setView(box)
                .setPositiveButton("OK", (dd, w) -> {
                    setupCreds.put(ip, new String[]{user.getText().toString().trim(), pass.getText().toString()});
                    rebuild.run();
                })
                .setNeutralButton(T.t("Ohne Anmeldung"), (dd, w) -> {
                    setupCreds.put(ip, new String[]{"", ""});
                    rebuild.run();
                })
                .setNegativeButton(T.t("Abbrechen"), null)
                .show();
    }

    /** Speichert die Fernseher samt ihrer Geräte; der bisher aktive bleibt aktiv, sonst der erste. */
    private void saveRooms(LinearLayout tvBox, Map<String, String[]> assign) {
        SharedPreferences.Editor ce = prefs.edit();
        for (Map.Entry<String, String[]> c : setupCreds.entrySet()) putRxAuth(ce, c.getKey(), c.getValue()[0], c.getValue()[1]);
        ce.apply();
        List<Map<String, Object>> l = new ArrayList<>();
        Set<String> ips = new HashSet<>();
        for (String[] t : checkedTvs(tvBox)) {
            if (t[1].isEmpty() || !ips.add(t[1])) continue;
            String[] a = assign.get(t[0]);
            if (a == null) a = new String[]{"", "", ""};
            l.add(Json.map("type", t[3], "ip", t[1], "name", t[2], "rx", a[0], "sb", a[1], "pi", a[2]));
        }
        saveTvList(l);
        if (l.isEmpty()) {
            String[] a = assign.get("");
            if (a == null) a = new String[]{"", "", ""};
            activateTv(null);
            prefs.edit().putString("rx_ip", a[0]).putString("sb_ip", a[1]).putString("pi_ip", a[2]).apply();
            return;
        }
        Map<String, Object> active = null;
        for (Map<String, Object> t : l) if (Json.str(t, "ip").equals(prefs.getString("tv_ip", ""))) active = t;
        if (active == null) active = l.get(0);
        activateTv(active);
    }

    /** Nach Änderung der Geräte: Verbindungen neu aufbauen, Oberfläche anpassen. */
    private void reloadDevices() {
        createDevices();
        TvDriver t = tv;
        if (t != null) tvIo.execute(t::disconnect);
        tv = null;
        picons.clear();
        piconMiss.clear();
        bouquets = new ArrayList<>();
        channels.clear();
        channelAdapter.notifyDataSetChanged();
        applyConfig();
        if (hasRx()) loadBouquets();
        refreshReceiver();
        refreshSony();
        refreshPi();
        ui.removeCallbacks(reconnect);
        ui.postDelayed(reconnect, 500);
    }


    // ------------------------------------------------------------------ Bausteine

    private final class ChannelAdapter extends BaseAdapter {
        @Override public int getCount() { return channels.size(); }
        @Override public Object getItem(int i) { return channels.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int pos, View convert, ViewGroup parent) {
            LinearLayout rowView;
            if (convert instanceof LinearLayout) {
                rowView = (LinearLayout) convert;
            } else {
                rowView = new LinearLayout(MainActivity.this);
                rowView.setGravity(Gravity.CENTER_VERTICAL);
                rowView.setPadding(dp(10), dp(8), dp(12), dp(8));
                ImageView iv = new ImageView(MainActivity.this);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(dp(64), dp(38));
                il.rightMargin = dp(12);
                rowView.addView(iv, il);
                LinearLayout col = new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                TextView name = text("", 16, TXT);
                name.setSingleLine(true);
                TextView now = text("", 13, TXT);
                now.setSingleLine(true);
                now.setEllipsize(android.text.TextUtils.TruncateAt.END);
                android.widget.ProgressBar bar = new android.widget.ProgressBar(MainActivity.this, null,
                        android.R.attr.progressBarStyleHorizontal);
                bar.setMax(1000);
                bar.setProgressTintList(ColorStateList.valueOf(ACCENT));
                bar.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF3A3F4B));
                TextView next = text("", 12, SUB);
                next.setSingleLine(true);
                next.setEllipsize(android.text.TextUtils.TruncateAt.END);
                col.addView(name);
                col.addView(now);
                LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, dp(4));
                bl.topMargin = dp(3);
                bl.bottomMargin = dp(2);
                col.addView(bar, bl);
                col.addView(next);
                rowView.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
                // EPG-Knopf: darf den Zeilenklick (= umschalten) nicht abfangen
                TextView epg = text("EPG", 13, ACCENT);
                epg.setGravity(Gravity.CENTER);
                epg.setTypeface(Typeface.DEFAULT_BOLD);
                epg.setFocusable(false);
                epg.setBackground(ripple(BTN, dp(12)));
                LinearLayout.LayoutParams el = new LinearLayout.LayoutParams(dp(54), dp(44));
                el.leftMargin = dp(8);
                rowView.addView(epg, el);
                // Live ansehen: ebenfalls ohne den Zeilenklick
                TextView live = text("▶", 17, ACCENT);
                live.setGravity(Gravity.CENTER);
                live.setContentDescription(T.t("Live ansehen"));
                live.setFocusable(false);
                live.setBackground(ripple(BTN, dp(12)));
                LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(dp(46), dp(44));
                vl.leftMargin = dp(6);
                rowView.addView(live, vl);
                rowView.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1, dp(92)));
            }
            OpenWebif.Channel c = channels.get(pos);
            ImageView iv = (ImageView) rowView.getChildAt(0);
            LinearLayout col = (LinearLayout) rowView.getChildAt(1);
            TextView name = (TextView) col.getChildAt(0);
            TextView now = (TextView) col.getChildAt(1);
            android.widget.ProgressBar bar = (android.widget.ProgressBar) col.getChildAt(2);
            TextView next = (TextView) col.getChildAt(3);
            TextView epg = (TextView) rowView.getChildAt(2);
            epg.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                showEpg(c);
            });
            rowView.getChildAt(3).setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                watchLive(c);
            });
            boolean cur = c.ref.equals(currentRef);
            name.setText(c.name);
            name.setTextColor(cur ? ACCENT : TXT);
            name.setTypeface(cur ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            now.setText(c.now.isEmpty() ? T.t("Keine Programmdaten") : c.now);
            now.setTextColor(c.now.isEmpty() ? SUB : TXT);
            long t = System.currentTimeMillis() / 1000;
            if (c.nowDur > 0 && t >= c.nowBegin) {
                bar.setVisibility(View.VISIBLE);
                bar.setProgress((int) Math.min(1000, (t - c.nowBegin) * 1000 / c.nowDur));
            } else {
                bar.setVisibility(View.INVISIBLE);
            }
            next.setText(c.next.isEmpty() ? " " : clock(c.nextBegin) + "  " + c.next);
            // InsetDrawable sorgt für den Abstand zwischen den Karten
            rowView.setBackground(new android.graphics.drawable.InsetDrawable(
                    ripple(cur ? 0xFF1E2A44 : CARD, dp(14)), 0, dp(3), 0, dp(3)));
            rowView.setPadding(dp(12), dp(8), dp(10), dp(8)); // setBackground überschreibt den Abstand
            loadPicon(iv, c.ref);
            return rowView;
        }
    }

    private final class DarkAdapter extends ArrayAdapter<String> {
        DarkAdapter(List<String> items) { super(MainActivity.this, android.R.layout.simple_list_item_1, items); }

        @Override public View getView(int pos, View convert, ViewGroup parent) {
            TextView t = (TextView) super.getView(pos, convert, parent);
            t.setTextColor(TXT);
            t.setTextSize(15);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setPadding(dp(14), 0, dp(14), 0);
            return t;
        }

        @Override public View getDropDownView(int pos, View convert, ViewGroup parent) {
            TextView t = (TextView) super.getDropDownView(pos, convert, parent);
            t.setTextColor(TXT);
            t.setTextSize(15);
            t.setBackgroundColor(CARD);
            return t;
        }
    }

    private LinearLayout page() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(9), dp(2), dp(9), dp(20));
        return p;
    }

    private ScrollView scroll(View v) {
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        s.addView(v);
        return s;
    }

    private LinearLayout row(int heightDp, View... vs) {
        LinearLayout r = new LinearLayout(this);
        for (View v : vs) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(heightDp), 1f);
            lp.setMargins(dp(5), dp(5), dp(5), dp(5));
            r.addView(v, lp);
        }
        return r;
    }

    private LinearLayout statusRow(TextView dot, TextView t) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        dot.setPadding(0, 0, dp(6), 0);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        r.addView(dot);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        return r;
    }

    private void setStatus(TextView dot, TextView t, int color, String s) {
        // Bei mehreren Fernsehern: Name statt „Fernseher“, ▾ als Hinweis auf die Auswahl
        if (t == tvStatus && demo() && s.startsWith(T.t("Fernseher"))) {
            s = T.t("Demo-Fernseher") + s.substring(T.t("Fernseher").length());
        } else if (t == tvStatus && s.startsWith(T.t("Fernseher")) && multiTv()) {
            String name = prefs.getString("tv_name", "");
            s = (name.isEmpty() ? T.t("Fernseher") : name) + " ▾" + s.substring(T.t("Fernseher").length());
        }
        dot.setTextColor(color);
        t.setText(s);
    }

    private TextView label(String s) {
        TextView t = text(s.toUpperCase(), 12, SUB);
        t.setLetterSpacing(0.08f);
        t.setPadding(dp(8), dp(14), dp(8), dp(2));
        return t;
    }

    private TextView caption(String s) {
        TextView t = text(s, 12, SUB);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private TextView text(String s, float sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private TextView key(String label, float sp, Runnable action, boolean repeat) {
        TextView b = text(label, sp, TXT);
        b.setGravity(Gravity.CENTER);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setBackground(ripple(BTN, dp(16)));
        b.setClickable(true);
        if (repeat) {
            final Runnable[] rep = new Runnable[1];
            rep[0] = () -> { action.run(); ui.postDelayed(rep[0], 140); };
            b.setOnTouchListener((v, e) -> {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        v.drawableHotspotChanged(e.getX(), e.getY());
                        v.setPressed(true);
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        action.run();
                        ui.postDelayed(rep[0], 450);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.setPressed(false);
                        ui.removeCallbacks(rep[0]);
                        return true;
                    default:
                        return true;
                }
            });
        } else {
            b.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                action.run();
            });
        }
        return b;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
    }

    private Drawable ripple(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), round(color, radius), round(0xFFFFFFFF, radius));
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
