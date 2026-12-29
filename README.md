# TV Remote / Fernbedienung

An open-source Android remote for your living room: **Google TV / Android TV**, **LG webOS** and **Samsung Tizen** (beta) TVs, **Enigma2 satellite receivers** (with EPG and recordings) and **Sony soundbars** – all in one app, working **only inside your home network**. No account, no cloud, no ads, no tracking.

*Deutsch weiter unten.*

## Download

**[Download the latest APK](https://github.com/SunnyDani1183/tv-remote/releases/latest/download/TV-Remote.apk)** (Android 11 or newer) · [all releases](https://github.com/SunnyDani1183/tv-remote/releases)

**Beta with live TV:** version 3.1.0-beta2 can play the channels of your Enigma2 receiver on the phone. You find it as a pre-release under [all releases](https://github.com/SunnyDani1183/tv-remote/releases) (64-bit ARM phones only, about 28 MB).

Open the file on your phone and allow your browser to install apps when Android asks. No matching devices? Tap "No devices? Try the demo" on the setup screen.

Feedback and bug reports: [Issues](https://github.com/SunnyDani1183/tv-remote/issues) – please include your receiver/TV model and image (e.g. OpenATV version).

<p>
<img src="store/screenshots/en-1-controls.png" width="200" alt="Controls">
<img src="store/screenshots/en-2-channels.png" width="200" alt="Channels">
<img src="store/screenshots/en-3-epg.png" width="200" alt="EPG">
<img src="store/screenshots/en-4-sound.png" width="200" alt="Sound">
</p>

## Features

- **TV:** D-pad, OK, Back, Home, volume, mute, input, settings, channel +/−, app shortcuts (Netflix, Prime Video, YouTube, Disney+), power on/off (incl. Wake-on-LAN)
- **Several TVs:** set up more than one TV and switch between them with one tap
- **Enigma2 receiver (OpenWebif):** channel lists with logos, "now & next", 7-day EPG, schedule and delete recordings, number/colour/playback keys
- **Live TV on the phone (beta, from 3.1.0-beta1):** tap ▶ in the channel list to watch a channel straight from the receiver, without switching the TV. Needs a free tuner. Away from home it works through your own VPN to your home network (e.g. WireGuard); HD needs roughly 15 Mbit/s or more
- **Sony soundbar (Audio Control API):** power, volume, input, sound mode, night/voice/surround modes, subwoofer and rear levels, lip sync
- **Automatic device search** in your Wi-Fi
- **German and English** (follows the phone language, or set per app in Android settings)

## Supported devices

| Category | Supported | How |
|---|---|---|
| TV | Google TV / Android TV (e.g. TCL, Sony Bravia, Philips Android, Xiaomi, Chromecast with Google TV) | Android TV Remote protocol v2 (pairing code shown on the TV) |
| TV | LG webOS (tested: OLED CX, webOS 5) | LG SSAP over WebSocket (confirm once on the TV) |
| TV | Samsung Tizen, about 2016 and newer (**beta**, works for a tester on a Neo QLED QN90F, except channel +/− and Info – feedback welcome) | Samsung remote WebSocket API (confirm once on the TV) |
| Receiver | Enigma2 boxes with OpenWebif (Vu+, Dreambox, Gigablue, Octagon, Zgemma, …), also with OpenWebif password | OpenWebif HTTP API; live TV: stream port 8001 (tested: Octagon SF8008) |
| Soundbar | Sony soundbars with the Audio Control API (tested: HT-A9) | Sony Audio Control API |

## Build

Requirements: JDK 17, Android SDK (platform 36).

```
./gradlew assembleRelease     # APK
./gradlew bundleRelease       # App Bundle (.aab) for Google Play
```

Release signing reads `keystore.properties` (not part of the repository):

```
storeFile=path/to/your.p12
storePassword=…
keyAlias=…
keyPassword=…
```

Without it the release build is unsigned.

## Privacy

The app talks only to devices in your local network and sends no data to the developer or third parties. See [PRIVACY.md](PRIVACY.md).

## License

GPL-3.0 – see [LICENSE](LICENSE).

Live TV uses [libVLC](https://code.videolan.org/videolan/libvlcjni) by VideoLAN (LGPL-2.1) – see [THIRD-PARTY.md](THIRD-PARTY.md).

Google TV, Android TV, LG, webOS, Samsung, Tizen, Sony, Netflix, Prime Video, YouTube and Disney+ are trademarks of their respective owners. This project is not affiliated with or endorsed by them.

---

## Deutsch

Eine quelloffene Android-Fernbedienung fürs Wohnzimmer: Fernseher mit **Google TV / Android TV**, **LG webOS** und **Samsung Tizen** (Beta, läuft bei einem Tester am Neo QLED QN90F, außer Programm +/− und Info), **Enigma2-Sat-Receiver** (mit EPG und Aufnahmen) und **Sony-Soundbars** – alles in einer App, **nur im eigenen Heimnetz**. Kein Konto, keine Cloud, keine Werbung, kein Tracking.

**Download:** [Neueste APK herunterladen](https://github.com/SunnyDani1183/tv-remote/releases/latest/download/TV-Remote.apk) (ab Android 11). Datei auf dem Handy öffnen und dem Browser das Installieren erlauben, wenn Android fragt. Ohne passende Geräte: im Einrichtungsbildschirm „Ohne eigene Geräte: Demo ansehen“ antippen. Rückmeldungen und Fehler bitte als [Issue](https://github.com/SunnyDani1183/tv-remote/issues), am besten mit Receiver-/TV-Modell und Image.

**Beta mit Live-TV:** Version 3.1.0-beta2 spielt die Sender deines Enigma2-Receivers auf dem Handy ab: in der Senderliste auf ▶ tippen, der Fernseher schaltet dabei nicht um. Nötig ist ein freier Tuner. Unterwegs geht es über ein eigenes VPN ins Heimnetz (z. B. WireGuard), HD braucht rund 15 Mbit/s oder mehr. Die Beta steht als Vorabversion unter [Releases](https://github.com/SunnyDani1183/tv-remote/releases) (nur 64-Bit-ARM-Handys, ca. 28 MB).

**Funktionen:** Steuerkreuz, Lautstärke, Eingang, Apps, Ein/Aus (auch per Wake-on-LAN), mehrere Fernseher umschaltbar, Senderlisten mit Logos und „Jetzt & Danach“, EPG für 7 Tage, Aufnahmen planen und löschen, Soundbar-Klangeinstellungen, automatische Gerätesuche, Deutsch und Englisch.

**Bauen:** JDK 17 und Android SDK (Plattform 36), dann `gradlew assembleRelease` (APK) bzw. `gradlew bundleRelease` (App-Bundle für Google Play).

**Datenschutz:** siehe [PRIVACY.md](PRIVACY.md). **Lizenz:** GPL-3.0. Live-TV nutzt libVLC von VideoLAN (LGPL-2.1), siehe [THIRD-PARTY.md](THIRD-PARTY.md).
