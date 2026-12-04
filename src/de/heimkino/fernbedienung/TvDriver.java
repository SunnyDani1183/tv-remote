package de.heimkino.fernbedienung;

/**
 * Gemeinsame Schnittstelle für alle Fernseher-Arten (Google TV, LG webOS, später weitere).
 * Tasten werden als Android-KeyEvent-Codes übergeben (siehe Konstanten); jeder Treiber übersetzt sie.
 */
public interface TvDriver {

    int KEY_HOME = 3, KEY_BACK = 4, KEY_UP = 19, KEY_DOWN = 20, KEY_LEFT = 21, KEY_RIGHT = 22, KEY_OK = 23,
            KEY_VOL_UP = 24, KEY_VOL_DOWN = 25, KEY_POWER = 26, KEY_MENU = 82, KEY_PLAY_PAUSE = 85,
            KEY_MUTE = 164, KEY_INFO = 165, KEY_CH_UP = 166, KEY_CH_DOWN = 167, KEY_SETTINGS = 176, KEY_INPUT = 178;

    /** Logische App-Namen, die jeder Treiber auf seine eigenen IDs abbildet. */
    String APP_NETFLIX = "netflix", APP_PRIME = "prime", APP_YOUTUBE = "youtube", APP_DISNEY = "disney";

    interface Listener {
        void onConnected();
        void onPowerState(boolean on);
        void onVolume(int level, boolean muted);
        /** Der Fernseher fragt auf dem Bildschirm, ob die App ihn steuern darf (LG). */
        void onPairingPrompt();
        /** Nach der Bestätigung: Schlüssel zum Speichern, damit nicht erneut gefragt wird (LG). */
        void onPaired(String key);
        /** MAC-Adressen des Fernsehers zum Merken (für Wake-on-LAN, wenn er aus und nicht im Netz ist). */
        default void onMacs(java.util.List<String> macs) {}
    }

    /** Der Fernseher kennt die App noch nicht; Kopplung per Code nötig (Google TV). */
    final class NotPairedException extends Exception {
        public NotPairedException(Throwable cause) { super("Nicht gekoppelt", cause); }
    }

    /** Anzeigename der Art, z. B. „Google TV“. */
    String kind();

    String host();

    /** Verbindet und blockiert, bis die Verbindung endet. In eigenem Thread aufrufen. */
    void run(Listener l) throws Exception;

    boolean isConnected();

    void key(int keyCode) throws Exception;

    void app(String app) throws Exception;

    void disconnect();

    /** Sucht den Fernseher im /24-Netz, wenn die gespeicherte Adresse nicht antwortet; null = nicht gefunden. */
    String findTv(String oldHost);
}
