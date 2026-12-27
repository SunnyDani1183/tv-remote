package de.heimkino.fernbedienung;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Übersetzungen. Im Code steht der deutsche Text; ist das Handy nicht auf Deutsch eingestellt,
 * liefert T.t() die englische Fassung (fehlt ein Eintrag, bleibt der deutsche Text stehen).
 */
public final class T {
    private T() {}

    private static final Map<String, String> EN = new HashMap<>();

    public static boolean de() { return "de".equals(Locale.getDefault().getLanguage()); }

    public static String t(String de) {
        if (de()) return de;
        String e = EN.get(de);
        return e == null ? de : e;
    }

    /** Mit Platzhaltern (%s, %d, %1$s …), z. B. T.f("Alles geht aus um %1$s · noch %2$d Min.", zeit, min). */
    public static String f(String de, Object... args) { return String.format(Locale.getDefault(), t(de), args); }

    private static void e(String de, String en) { EN.put(de, en); }

    static {
        // ---- Kopf, Reiter, Status
        e("Fernbedienung", "TV Remote");
        e(" Fernbedienung", " Remote");
        e("Steuerung", "Controls");
        e("Sender", "Channels");
        e("Mehr", "More");
        e("Fernseher", "TV");
        e("Fernseher: …", "TV: …");
        e("Receiver: …", "Receiver: …");
        e("Soundbar: …", "Soundbar: …");
        e("Fernseher: nicht eingerichtet (⚙)", "TV: not set up (⚙)");
        e("Fernseher: verbinde …", "TV: connecting …");
        e("Fernseher: getrennt", "TV: disconnected");
        e("Fernseher: nicht gekoppelt", "TV: not paired");
        e("Fernseher: suche im Netz …", "TV: searching network …");
        e("Fernseher: nicht erreichbar (aus?)", "TV: not reachable (off?)");
        e("Fernseher: verbunden · ", "TV: connected · ");
        e("an", "on");
        e("Standby", "standby");
        e(" · stumm", " · muted");
        e("Fernseher gefunden unter ", "TV found at ");
        e("Fernseher wählen", "Choose TV");
        e("Receiver: Standby", "Receiver: standby");
        e("Receiver: nicht erreichbar", "Receiver: not reachable");
        e("Soundbar: nicht erreichbar", "Soundbar: not reachable");
        e("Soundbar: Standby", "Soundbar: standby");
        e("Soundbar: Lautstärke ", "Soundbar: volume ");

        // ---- Fernseher-Kopplung und Meldungen
        e("Am Fernseher bestätigen", "Confirm on the TV");
        e("Der Fernseher fragt, ob diese App ihn steuern darf. Bitte mit der TV-Fernbedienung „Zulassen“ wählen.",
                "The TV is asking whether this app may control it. Please choose “Allow” with the TV remote.");
        e("Schließen", "Close");
        e("Abbrechen", "Cancel");
        e("Fernseher wird eingeschaltet …", "Turning on the TV …");
        e("Fernseher ist nicht verbunden", "TV is not connected");
        e("Senden fehlgeschlagen", "Sending failed");
        e("App-Start fehlgeschlagen", "Could not start the app");
        e("Verbindung zum Fernseher wird aufgebaut …", "Connecting to the TV …");
        e("Mit dem Fernseher koppeln", "Pair with the TV");
        e("Koppeln", "Pair");
        e("Kopple …", "Pairing …");
        e("Gekoppelt", "Paired");
        e("Code", "Code");
        e("Der Code", "The code");
        e("Der Code hat 6 Zeichen (0-9, A-F).", "The code has 6 characters (0-9, A-F).");
        e("Der Code stimmt nicht. Bitte noch einmal eingeben.", "The code is wrong. Please enter it again.");
        e("Die Zeit war abgelaufen. Der Fernseher zeigt jetzt einen NEUEN Code:", "Time ran out. The TV now shows a NEW code:");
        e("Fernseher nicht erreichbar. Ist er eingeschaltet?", "TV not reachable. Is it switched on?");
        e("Der Fernseher zeigt jetzt einen 6-stelligen Code. Bitte hier eingeben:", "The TV now shows a 6-character code. Please enter it here:");
        e("Fernseher nicht erreichbar. Ist er eingeschaltet und im WLAN?", "TV not reachable. Is it switched on and on Wi-Fi?");

        // ---- Receiver und Senderliste
        e("Receiver nicht erreichbar", "Receiver not reachable");
        e("Lade Senderlisten …", "Loading channel lists …");
        e("Receiver nicht erreichbar – oben auf ↻ tippen, um es erneut zu versuchen.", "Receiver not reachable – tap ↻ above to try again.");
        e("Lade Sender …", "Loading channels …");
        e("Diese Liste ist leer.", "This list is empty.");
        e("Sender konnten nicht geladen werden.", "Could not load channels.");
        e("Umschalten fehlgeschlagen", "Switching failed");
        e("Keine Programmdaten", "No programme data");

        // ---- EPG
        e("Heute · ", "Today · ");
        e("Morgen · ", "Tomorrow · ");
        e("Lade Programm …", "Loading programme …");
        e(" Min.", " min");
        e("%1$d Min. · läuft, noch %2$d Min.", "%1$d min · on now, %2$d min left");
        e("Für diesen Sender gibt es keine Programmdaten.", "There is no programme data for this channel.");
        e("Programm konnte nicht geladen werden.", "Could not load the programme.");
        e("\n\n● Aufnahme ist geplant.", "\n\n● Recording is scheduled.");
        e("Aufnahme löschen", "Delete recording");
        e("Aufnahme gelöscht", "Recording deleted");
        e("Aufnahme geplant: ", "Recording scheduled: ");
        e("Aufnehmen", "Record");
        e("Umschalten", "Watch");

        // ---- Timer (Pi)
        e("Alles ausschalten?", "Turn everything off?");
        e("Fernseher, Receiver und Soundbar werden jetzt ausgeschaltet.", "TV, receiver and soundbar will be turned off now.");
        e("Ausschalten", "Turn off");
        e("Wird ausgeschaltet …", "Turning off …");
        e("Kein Timer gesetzt", "No timer set");
        e("Alles geht aus um %1$s · noch %2$d Min.", "Everything turns off at %1$s · %2$d min left");
        e("Timer: alles aus um ", "Timer: all off at ");
        e("Heimkino-Dienst auf dem Pi nicht erreichbar", "Home cinema service on the Pi not reachable");
        e("Ausschalt-Timer · schaltet alles aus", "Sleep timer · turns everything off");
        e("15 Min", "15 min");
        e("30 Min", "30 min");
        e("60 Min", "60 min");
        e("90 Min", "90 min");
        e("Alles aus", "All off");
        e("Uhrzeit …", "At time …");
        e("Timer stopp", "Stop timer");
        e("Timer gestoppt", "Timer stopped");

        // ---- Soundbar
        e("Soundbar nicht erreichbar", "Soundbar not reachable");
        e("Soundbar: Befehl fehlgeschlagen", "Soundbar: command failed");
        e("Die Soundbar lässt den Klangmodus beim aktuellen Ton gerade nicht wählen.", "The soundbar doesn't allow choosing a sound mode for the current audio.");
        e("Soundbar an/aus", "Soundbar on/off");
        e("Lautstärke", "Volume");
        e("Eingang", "Input");
        e("Klangmodus", "Sound mode");
        e("Kino", "Cinema");
        e("Musik", "Music");
        e("Klang-Extras", "Sound extras");
        e("Nacht", "Night");
        e("Sprache", "Voice");
        e("Raumklang+", "Surround+");
        e("Pegel", "Levels");
        e("Rücklautspr.", "Rear spk.");
        e("Lippensync", "Lip sync");
        e("Klangmodus gerade nicht wählbar", "Sound mode not available right now");
        e("Soundbar ist aus", "Soundbar is off");

        // ---- Steuerung
        e("Lautstärke (Soundbar)", "Volume (soundbar)");
        e("Lautstärke (Fernseher)", "Volume (TV)");
        e("Programm (Receiver)", "Channel (receiver)");
        e("Programm (Fernseher)", "Channel (TV)");
        e("Ein / Aus", "Power");
        e("TV an/aus", "TV on/off");
        e("Receiver an/aus", "Receiver on/off");
        e("Steuerkreuz bedient", "D-pad controls");
        e("🔇  Stumm", "🔇  Mute");
        e("Apps auf dem Fernseher", "Apps on the TV");
        e("↩  Zurück", "↩  Back");
        e("Menü", "Menu");

        // ---- Mehr
        e("Zahlen (Receiver)", "Numbers (receiver)");
        e("Farbtasten (Receiver)", "Colour keys (receiver)");
        e("Aufnahme & Wiedergabe (Receiver)", "Recording & playback (receiver)");
        e("●  Aufnahme", "●  Record");
        e("Zum Aufnehmen lange drücken", "Long-press to record");
        e("⏹  Stopp", "⏹  Stop");
        e("Aufnahmen", "Recordings");
        e("Untertitel", "Subtitles");
        e("TV-Modus", "TV mode");
        e("Einstellungen", "Settings");
        e("Neu koppeln", "Pair again");
        e("Geräte einrichten", "Set up devices");

        // ---- Rückmeldung
        e("Fehler oder Wunsch melden", "Report a bug or idea");
        e("Öffnet ein Formular auf GitHub im Browser (Konto nötig). Deine Meldung ist dort öffentlich. Bei einem Fehler gibt die App dabei ihre Version, das Handymodell und die Android-Version an GitHub weiter. Abgeschickt wird das Formular erst, wenn du es selbst tust.",
                "Opens a form on GitHub in your browser (account required). Your report will be public there. For a bug, the app passes its version, your phone model and the Android version to GitHub. The form is only submitted when you do it yourself.");
        e("Fehler melden", "Report a bug");
        e("Wunsch oder Idee", "Feature request");
        e("Rückmeldung oder Frage", "Feedback or question");
        e("Kein Browser gefunden", "No browser found");

        // ---- Einrichtung
        e("Willkommen!", "Welcome!");
        e("Die App sucht in deinem WLAN nach Fernseher (Google TV, LG oder Samsung), Enigma2-Receiver und Sony-Soundbar. ",
                "The app searches your Wi-Fi for TVs (Google TV, LG or Samsung), Enigma2 receivers and Sony soundbars. ");
        e("Wähle danach aus, was du steuern möchtest.", "Then choose what you want to control.");
        e("Im Netz suchen", "Search network");
        e("Sat-Receiver", "Satellite receiver");
        e("Heimkino-Dienst (Timer, Alexa)", "Home cinema service (timer, Alexa)");
        e("Fernseher (mehrere möglich)", "TVs (several possible)");
        e("IP-Adresse, z. B. 192.168.0.50", "IP address, e.g. 192.168.0.50");
        e("Speichern", "Save");
        e("Später", "Later");
        e("Keins", "None");
        e("Kein WLAN gefunden. Ist das Handy im Heimnetz?", "No Wi-Fi found. Is the phone on your home network?");
        e("Suche in ", "Searching ");
        e("0/24 … (ca. 10 Sekunden)", "0/24 … (about 10 seconds)");
        e("Nichts gefunden. Sind die Geräte eingeschaltet und im selben WLAN?", "Nothing found. Are the devices switched on and on the same Wi-Fi?");
        e(" Gerät(e) gefunden.", " device(s) found.");
        e(", Adresse von Hand:", ", enter address:");
        e("Google TV, Adresse von Hand:", "Google TV, enter address:");
        e("LG webOS, Adresse von Hand:", "LG webOS, enter address:");
        e("Adresse von Hand:", "Enter address:");

        e("Geräte pro Fernseher", "Devices per TV");
        e("Receiver, Soundbar und Timer gehören jeweils zu einem Fernseher. Wechselst du oben den Fernseher, wechseln sie mit.",
                "Receiver, soundbar and timer each belong to one TV. When you switch the TV at the top, they switch with it.");
        e("Ohne Fernseher", "Without TV");
        e("Timer-Dienst", "Timer service");
        e("Adresse eingeben …", "Enter address …");
        e("IP-Adresse", "IP address");

        // ---- Demo-Modus
        e("Ohne eigene Geräte: Demo ansehen", "No devices? Try the demo");
        e("Demo-Modus: Alle Geräte sind nur simuliert.", "Demo mode: all devices are simulated.");
        e("Demo-Fernseher", "Demo TV");
        e("Im Demo-Modus gibt es nur den Demo-Fernseher.", "In demo mode there is only the demo TV.");
        e("Demo beenden", "End demo");
        e("Favoriten (Demo)", "Favourites (demo)");

        // ---- Gerätenamen aus der Suche
        e("LG-Fernseher", "LG TV");
        e("Samsung-Fernseher", "Samsung TV");
        e("Passwort nötig", "password required");

        // ---- Suche im richtigen Netz, Receiver mit Passwort (v3.0)
        e("Suche in %1$s … (ca. %2$d Sekunden)", "Searching %1$s … (about %2$d seconds)");
        e("%1$s (Netz %2$s ist sehr groß, nur dieser Teil)", "%1$s (network %2$s is very large, only this part)");
        e("Nichts gefunden in %1$s. Sind die Geräte eingeschaltet und im selben WLAN?",
                "Nothing found in %1$s. Are the devices switched on and on the same Wi-Fi?");
        e("%1$d Gerät(e) gefunden in %2$s.", "%1$d device(s) found in %2$s.");
        e("%1$s: Port %2$d offen, aber nicht erkannt (%3$s)", "%1$s: port %2$d open, but not recognised (%3$s)");
        e("andere Antwort", "different response");

        // ---- Live-TV
        e("Live ansehen", "Watch live");
        e("Live-TV gibt es im Demo-Modus nicht.", "Live TV is not available in demo mode.");
        e("Der Player läuft auf diesem Handy nicht.", "The player does not run on this phone.");
        e("Nochmal versuchen", "Try again");
        e("Der Receiver verlangt eine Anmeldung. Bitte Benutzer und Passwort unter ⚙ prüfen.",
                "The receiver requires a login. Please check user and password under ⚙.");
        e("Kein Empfang. Mögliche Gründe:\n• Receiver aus oder nicht erreichbar (unterwegs: WireGuard an?)\n• kein freier Tuner, z. B. wegen einer Aufnahme\n• Sender verschlüsselt oder gerade ohne Programm",
                "No signal. Possible reasons:\n• Receiver off or not reachable (away from home: WireGuard on?)\n• no free tuner, e.g. because of a recording\n• channel encrypted or currently off air");

        e("VPN ist aktiv. Falls ein Gerät sich nicht verbindet, VPN kurz ausschalten.",
                "A VPN is active. If a device does not connect, switch the VPN off briefly.");
        e("VPN ist aktiv, die Suche läuft durch das VPN. Fehlt ein Gerät, VPN kurz ausschalten und neu suchen.",
                "A VPN is active and the search runs through it. If a device is missing, switch the VPN off briefly and search again.");
        e("Receiver: Passwort falsch oder fehlt (⚙)", "Receiver: password wrong or missing (⚙)");
        e("Anmeldung: keine (antippen zum Ändern)", "Login: none (tap to change)");
        e("Anmeldung: ", "Login: ");
        e("Nur nötig, wenn im OpenWebif des Receivers ein Passwort gesetzt ist (Benutzer meist „root“).",
                "Only needed if a password is set in the receiver's OpenWebif (user is usually \"root\").");
        e("Benutzer", "User");
        e("Passwort", "Password");
        e("Receiver-Anmeldung", "Receiver login");
        e("Ohne Anmeldung", "No login");
        e("Enigma2-Receiver", "Enigma2 receiver");
    }
}
