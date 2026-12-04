# TV Remote / Fernbedienung

An open-source Android remote for your living room: **Google TV / Android TV** and **LG webOS** TVs, **Enigma2 satellite receivers** (with EPG and recordings) and **Sony soundbars** – all in one app, working **only inside your home network**. No account, no cloud, no ads, no tracking.

*Deutsch weiter unten.*

## Features

- **TV:** D-pad, OK, Back, Home, volume, mute, input, settings, channel +/−, app shortcuts (Netflix, Prime Video, YouTube, Disney+), power on/off (incl. Wake-on-LAN)
- **Several TVs:** set up more than one TV and switch between them with one tap
- **Enigma2 receiver (OpenWebif):** channel lists with logos, "now & next", 7-day EPG, schedule and delete recordings, number/colour/playback keys
- **Sony soundbar (Audio Control API):** power, volume, input, sound mode, night/voice/surround modes, subwoofer and rear levels, lip sync
- **Automatic device search** in your Wi-Fi
- **German and English** (follows the phone language, or set per app in Android settings)

## Supported devices

| Category | Supported | How |
|---|---|---|
| TV | Google TV / Android TV (e.g. TCL, Sony Bravia, Philips Android, Xiaomi, Chromecast with Google TV) | Android TV Remote protocol v2 (pairing code shown on the TV) |
| TV | LG webOS (tested: OLED CX, webOS 5) | LG SSAP over WebSocket (confirm once on the TV) |
| Receiver | Enigma2 boxes with OpenWebif (Vu+, Dreambox, Gigablue, Octagon, Zgemma, …) | OpenWebif HTTP API |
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

Google TV, Android TV, LG, webOS, Sony, Netflix, Prime Video, YouTube and Disney+ are trademarks of their respective owners. This project is not affiliated with or endorsed by them.

---

## Deutsch

Eine quelloffene Android-Fernbedienung fürs Wohnzimmer: Fernseher mit **Google TV / Android TV** und **LG webOS**, **Enigma2-Sat-Receiver** (mit EPG und Aufnahmen) und **Sony-Soundbars** – alles in einer App, **nur im eigenen Heimnetz**. Kein Konto, keine Cloud, keine Werbung, kein Tracking.

**Funktionen:** Steuerkreuz, Lautstärke, Eingang, Apps, Ein/Aus (auch per Wake-on-LAN), mehrere Fernseher umschaltbar, Senderlisten mit Logos und „Jetzt & Danach“, EPG für 7 Tage, Aufnahmen planen und löschen, Soundbar-Klangeinstellungen, automatische Gerätesuche, Deutsch und Englisch.

**Bauen:** JDK 17 und Android SDK (Plattform 36), dann `gradlew assembleRelease` (APK) bzw. `gradlew bundleRelease` (App-Bundle für Google Play).

**Datenschutz:** siehe [PRIVACY.md](PRIVACY.md). **Lizenz:** GPL-3.0.
