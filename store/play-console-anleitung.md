# Play Console – Schritt für Schritt

Alles in diesem Ordner (`store\`):
- `store-texte.md` – App-Name, Kurz- und Vollbeschreibung (DE/EN) zum Kopieren
- `symbol-512.png` – App-Symbol 512 × 512
- `grafik-1024x500-de.png` / `-en.png` – Vorstellungsgrafik
- `screenshots\` – Handy-Screenshots im Demo-Modus, 1280 × 2560 (de-1 … de-6 für Deutsch, en-1 … en-6 für Englisch, in dieser Reihenfolge hochladen). `roh\` nicht verwenden (Statusleiste mit Benachrichtigungen).
- Hochzuladen: `..\Fernbedienung.aab` (Version 2.8, versionCode 16)

## 0. Konto fertigstellen
- Identitätsprüfung abschließen, falls die Console sie noch anzeigt (kann 1–3 Tage dauern).
- Neue private Konten müssen außerdem ein Android-Gerät bestätigen: dafür auf dem Pixel die App **Play Console** installieren und anmelden.

## 1. App erstellen
„Alle Apps“ → **App erstellen**
- App-Name: `Fernbedienung TV & Receiver`
- Standardsprache: **Deutsch – de-DE**
- App oder Spiel: **App** · Kostenlos oder kostenpflichtig: **Kostenlos** (lässt sich später nicht mehr ändern)
- Beide Erklärungen (Richtlinien, US-Exportgesetze) ankreuzen.

## 2. „App einrichten“ (Dashboard, Abschnitt „Informationen zur App angeben“)
| Punkt | Antwort |
|---|---|
| **Datenschutzerklärung** | Braucht eine **öffentlich erreichbare** URL. Das Repo ist noch privat, deshalb klären wir das vorher (siehe unten). |
| **App-Zugriff** | „Alle oder einige Funktionen sind eingeschränkt“ → Anleitung hinzufügen: Name „Demo-Modus“, Text: *Die App steuert Geräte im lokalen Netz. Ohne solche Geräte auf dem ersten Bildschirm „Ohne eigene Geräte: Demo ansehen“ (EN: „No devices? Try the demo“) antippen. Dann sind alle Funktionen mit simulierten Geräten nutzbar. Kein Login nötig.* |
| **Anzeigen** | Nein, keine Werbung |
| **Einstufung des Inhalts** | Fragebogen: Kategorie „Alle anderen App-Typen“ → überall **Nein** → ergibt USK 0 / PEGI 3 |
| **Zielgruppe** | **18 Jahre und älter** (erspart die Familien-Richtlinien); „App ist nicht für Kinder interessant“ |
| **Nachrichten-App** | Nein |
| **Datensicherheit** | „Erhebt oder teilt deine App erforderliche Nutzerdatentypen?“ → **Nein**. (IP-Adressen und Kopplungsschlüssel bleiben auf dem Handy, nichts geht an dich oder Dritte.) |
| **Behörden-App / Finanzfunktionen / Gesundheit** | Nein / keine / keine |
| **Werbe-ID** | Nein, wird nicht verwendet |

## 3. Store-Eintrag („Wachstum“ → „Store-Präsenz“ → „Haupteintrag“)
- Texte aus `store-texte.md` (Deutsch). Englisch: „Übersetzungen verwalten“ → **Englisch (USA) en-US** hinzufügen und die englischen Texte einfügen.
- Symbol, Vorstellungsgrafik, Screenshots (mindestens 2, ideal 4–8) hochladen.
- **Kategorie:** App · **Tools**
- **Kontaktdaten:** Eine E-Mail-Adresse ist Pflicht und wird öffentlich angezeigt. Am besten eine eigene Adresse nur für die App nehmen.

## 4. Geschlossener Test
„Testen und veröffentlichen“ → **Geschlossener Test** → Track „Alpha“ verwalten
1. **Länder:** Deutschland, Österreich, Schweiz (gern auch mehr)
2. **Tester:** „E-Mail-Liste erstellen“, z. B. „Tester“, und dort die Gmail-Adressen der Tester eintragen. Feedback-URL bzw. -E-Mail angeben.
3. **Neuer Release** → „Play App-Signatur“ akzeptieren (Google verwaltet den Store-Schlüssel, unsere `signatur.p12` wird zum Upload-Schlüssel) → `Fernbedienung.aab` hochladen
4. Release-Hinweise, z. B. `<de-DE>Erste Testversion</de-DE>`
5. Speichern → „Zur Überprüfung senden“. Die erste Prüfung dauert meist 1–7 Tage.
6. Danach unter „Tester“ den **Link zur Teilnahme** kopieren. Den bekommen die Tester (Forenbeitrag, WhatsApp …).

**Wichtig:** Mindestens **12 Tester** müssen **14 Tage am Stück** dabei sein (Link angenommen, App installiert). Erst danach lässt sich unter „Dashboard“ der **Produktionszugriff** beantragen. Dabei fragt Google nach dem Testverlauf, die Antworten bereiten wir dann gemeinsam vor.

## Sicherung
`keys\signatur.p12` und `keystore.properties` sind ab jetzt der **Upload-Schlüssel**. Geht er verloren, kann man ihn bei Google zurücksetzen lassen, das dauert aber. Bitte zusätzlich sichern (USB-Stick / Passwort-Manager).
