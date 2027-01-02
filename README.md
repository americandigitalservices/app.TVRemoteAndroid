# Dan's TV Remote for Android & Wear OS

**[Website: danstvremote.app](https://danstvremote.app)** · **[Get it on Google Play](https://play.google.com/store/apps/details?id=com.americandigitalservices.DansTVRemote)** · **[Apple Repo (macOS, iOS, iPadOS & watchOS)](https://github.com/americandigitalservices/app.TVRemote)**

A fast, native **Kotlin + Jetpack Compose** universal Wi-Fi smart TV remote for Android phones, tablets, and standalone **Wear OS 3+** watches.

Control 13 smart TV platforms and 6 audio/AVR ecosystems directly over your local Wi-Fi with **zero ads, zero accounts, zero cloud relay, zero telemetry, and zero Google Play Services dependencies**.

---

## Why I Built This

I'm [Dan Horning](https://danhorning.com), owner of [American Digital Services](https://americandigitalservices.com), and I've worked in technology, church media, and live sound production for many years. Every sanctuary, lobby, green room, and office I step into runs a different mix of TVs, streaming boxes, and audio receivers—and controlling Apple TVs from Android was practically nonexistent.

I originally tried **ItsyTV** (a great tool), but network quirks kept it from working across all of my Apple TVs. What began as wanting to build on that idea grew into **Dan's TV Remote**: one fast, private, local Wi-Fi remote across Android, Wear OS, macOS, iPhone, iPad, and Apple Watch—built to make tech directors' and media teams' lives easier, and everyone else's at home too.

---

## Screenshots

### Android Phone (Remote, Extended TV Controls, Apps & Settings)

<p align="center">
  <img src="docs/screenshots/phone-remote.png" width="23%" alt="Android Phone — Remote Control" />
  <img src="docs/screenshots/phone-tv-controls.png" width="23%" alt="Android Phone — Extended TV Controls" />
  <img src="docs/screenshots/phone-apps.png" width="23%" alt="Android Phone — Installed Apps Grid" />
  <img src="docs/screenshots/phone-settings.png" width="23%" alt="Android Phone — Settings & Updates" />
</p>

### Android Tablet (3-Column Landscape Dashboard & 2-Column Portrait)

<p align="center">
  <img src="docs/screenshots/tablet-landscape.png" width="64%" alt="Android Tablet — 3-Column Landscape Dashboard" />
  <img src="docs/screenshots/tablet-portrait.png" width="33%" alt="Android Tablet — 2-Column Portrait Layout" />
</p>

---

## Supported TV Ecosystems (13 Brands)

All protocols run **100% locally over your Wi-Fi network**:

| Ecosystem | Protocol & Port | Pairing & Key Features |
| :--- | :--- | :--- |
| **Apple TV** (tvOS 15+) | Companion Link HAP/OPACK (`:49153`) + AirPlay MRP (`:7000`) | 4-digit PIN Pair-Setup/Verify, ChaCha20-Poly1305 framing, continuous touch-glide pad, live Now Playing artwork & scrub bar, live RTI keyboard, installed app launcher, Screensaver |
| **Samsung Smart TV** | Tizen WS/WSS (`:8002` / `:8001`), H/J SmartView2 Encrypted PIN (`:8080` / `:8000`), Legacy (`:55000`) | On-TV Allow prompt (Tizen 2016+), 4-digit AES/SKPrime PIN (2014–2015 H/J), legacy D/E/F support, Wake-on-LAN, HDMI inputs, number pad, color keys |
| **LG Smart TV** | webOS SSAP (`:3001` / `:3000`) & Legacy NetCast (`:8080`) | On-TV pairing prompt (webOS 2014+) or 6-digit PIN (NetCast 2012–2014), installed app icons & launcher, pointer/remote keys, Wake-on-LAN |
| **Roku & Roku TVs** | ECP-2 WebSocket + HTTP ECP (`:8060`) | Zero-PIN control for Roku players & TCL/Hisense/Onn/Sharp Roku TVs, live app icons, `* Options` key, Instant Replay, Search, Sleep Timer, keyboard input |
| **Amazon Fire TV** | Lightning HTTPS (`:8080`) + DIAL Wake (`:8009`) + optional ADB (`:5555`) | Native 4-digit on-screen PIN pairing (Fire TV Sticks, Cubes & Fire TV Edition TVs like Insignia/Toshiba/Omni), DIAL Wake-on-LAN, installed apps, optional ADB fallback |
| **Google TV / Android TV** | Native Android TV Remote Protocol v2 mTLS (`:6466` / `:6467`) + optional ADB (`:5555`) | Native 6-character hex PIN pairing with on-device X.509 mTLS certificate (Sony, TCL, Hisense, Nvidia Shield, Chromecast, Onn), optional ADB fallback |
| **Vizio SmartCast** | HTTPS REST (`:7345` / `:9000`) | 4-digit on-TV PIN pairing, full nav/volume/inputs/playback |
| **Sony Bravia** | IRCC-IP SOAP + JSON-RPC (`:80`) | 4-digit PIN cookie auth or Pre-Shared Key (PSK), live `getApplicationList` apps, inputs, channels, Wake-on-LAN |
| **Hisense VIDAA OS** | RemoteNow MQTTS (`:36669`) + SSDP | 4-digit on-TV PIN pairing, nav/volume/inputs/channels, Wake-on-LAN |
| **Philips Smart TV** | JointSpace v6 HTTPS Digest (`:1926`) & v1 HTTP (`:1925`) | 4-digit PIN Digest auth (Android TV, Saphi & Titan OS) or open v1 API, Ambilight/TV controls, Wake-on-LAN |
| **Panasonic VIERA** | NRC SOAP (`:55000`) | Classic zero-PIN and 2018+ AES-CBC/HMAC-SHA256 4-digit PIN pairing, nav/volume/channels/inputs |
| **Vestel Smart Center** | HTTP XML Remote (`:56789`) | Zero-PIN control for EU Toshiba, JVC, Bush, Hitachi, Finlux, and Telefunken TVs |
| **Sharp Aquos** | TCP Aquos Control (`:10002`) | Open or Username/Password login, nav/volume/channels/inputs |

### Supported AV Receivers & Soundbars (6 Local Audio Ecosystems)

All 6 audio ecosystems work **zero-PIN** as standalone devices or as a **Linked Audio Output** per TV (routing Volume ± and Mute—including Android hardware volume buttons—to your AVR or soundbar while keeping navigation on your TV):

| Audio Ecosystem | Protocol & Port | Features |
| :--- | :--- | :--- |
| **Denon / Marantz AVR & HEOS** | HTTP AppDirect (`:8080` / `:80`) + Telnet (`:23`) | Power, Volume ±, Mute, HDMI/TV inputs, OSD menu & HEOS transport |
| **Yamaha MusicCast** | YXC HTTP JSON (`:80`) | Power, Volume ±, Mute, HDMI/TV/Optical/BT/AirPlay inputs, NetUSB playback |
| **Sonos Soundbars & Speakers** | UPnP / SOAP (`:1400`) | Volume ±, Mute, Play/Pause/Next/Prev, Live Now Playing, HDMI-ARC/Optical TV switch |
| **Onkyo / Pioneer / Integra** | eISCP Binary TCP (`:60128`) | Power, Volume ±, Mute, HDMI/TV inputs, OSD menu & transport |
| **Samsung Wi-Fi Soundbars** | WAM HTTP XML (`:55001` / `:56001`) | Volume ±, Mute, Play/Pause, HDMI/Optical/BT/Wi-Fi input switching |
| **LG Wi-Fi Soundbars** | Local AES-256-CBC TCP (`:9741`) | Power, Volume ±, Mute, HDMI-ARC/HDMI/Optical/BT/Wi-Fi input switching |

---

## Features

- **Ergonomic Remote Layout:** Siri Remote–inspired 2-column button matrix (`Back` & `TV/Home`, `Play/Pause` & `Mute` beside a vertical `+ / −` Volume Rocker, plus `↺ 10s`, `Keyboard`, `15s ↻`).
- **Smooth Single-Finger Clickpad:** Tap for directional navigation, press-and-hold to repeat, or touch-and-glide continuously with configurable **Slow / Medium / Fast** sensitivity and haptic feedback.
- **Extended TV Controls:** Dedicated tab/pane with HDMI 1–4, Source, Channels, Guide, Settings, Closed Captions, Search, Tools, Info / Roku `* Options`, Exit, Aspect Ratio, Sleep Timer, Playback Transport, Color Keys, and 0–9 Number Pad.
- **Live Apps Grid:** Fetches app icons directly from your TV (with local disk-cached fallback), instant search filter, 1-tap launching, and **long-press to reorder**.
- **Adaptive Tablet & Phone UI:** Automatic **3-column landscape dashboard** (Remote + TV Controls + Apps simultaneously), **2-column portrait tablet** layout, and compact 3-tab phone layout.
- **Hardware Key Routing & Quick Settings Tile:** Optional hardware volume button control while connected, physical/Bluetooth keyboard arrow/Enter/Back/volume routing, and an Android **Quick Settings Tile** for 1-tap remote launch from anywhere.
- **Smart Multi-Network TV Management:** Automatic `NsdManager` mDNS + SSDP + `/24` LAN discovery (filtering out non-TV devices like IP cameras), collapsible IP-block device groups, custom TV & group names, swipe-to-rename/hide/forget, manual IP entry, and **Offline Demo TV Mode**.
- **In-App Update Checker:** Check GitHub Releases directly from **Settings → Updates** for signed APK updates.
- **100% Local & Private:** Zero accounts, zero cloud relay, zero analytics, zero ads, and zero Google Play Services / Firebase dependencies. See [PRIVACY.md](PRIVACY.md).

---

## Installation

### Option 1 — Signed APK (GitHub Releases)
1. Download the latest `DansTVRemote-x.y.z.apk` from [GitHub Releases](https://github.com/americandigitalservices/app.TVRemoteAndroid/releases/latest).
2. Verify the optional `.sha256` checksum if desired.
3. Open the APK on your Android phone or tablet (Android 8.0 / API 26+) to install.
4. Future updates can be checked anytime inside the app under **More (`•••`) → Settings → Updates → Check**.

### Option 2 — Obtainium (Automatic Signed APK Updates)
Add this repository URL directly in [Obtainium](https://github.com/ImranR98/Obtainium):
```text
https://github.com/americandigitalservices/app.TVRemoteAndroid
```
Obtainium automatically tracks new GitHub Releases and installs signed APKs cleanly.

### Option 3 — Google Play Store & F-Droid
- The release pipeline builds both a signed **APK** (`make release-apk`) and a signed **Play Store AAB** (`make release-aab`).
- `dependenciesInfo` is stripped (`includeInApk = false`, `includeInBundle = false`) and the project uses zero proprietary SDKs for clean F-Droid reproducibility.

---

## Build & Test From Source

Requires **JDK 21** (or 17) and the **Android SDK** (`compileSdk 36`, `targetSdk 35`, `minSdk 26`).

```bash
# Show available make commands
make

# Run JUnit unit tests
make test

# Build debug APK
make build

# Build debug APK and install/launch on connected Android device via adb
make deploy

# Build signed release APK + Play Store AAB into dist/
make release VERSION=1.15.0

# Build signed release APK and install/launch on connected device
make deploy-release VERSION=1.15.0

# Tag and publish signed release APK + SHA-256 to GitHub Releases
make publish VERSION=1.15.0
```

### Release Signing Configuration (Local Only)
To produce signed release APKs and AABs, store your keystore and `signing.properties` outside the repository at `~/.config/danstvremote/android/signing.properties` (or override via `DANSTVREMOTE_SIGNING_PROPS`, a gitignored repo-root `signing.properties`, or `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD` environment variables):

```properties
storeFile=/Users/you/.config/danstvremote/android/danstvremote-release.jks
storePassword=YOUR_KEYSTORE_PASSWORD
keyAlias=danstvremote
keyPassword=YOUR_KEY_PASSWORD
```

> **Never commit** `signing.properties` or `*.jks` / `*.keystore` files — both are explicitly excluded in `.gitignore`.

---

## Companion Apple App

Looking for macOS, iPhone, or iPad? Check out [Dan's TV Remote for Apple Platforms](https://github.com/americandigitalservices/app.TVRemote).

## License & Disclaimer

Built by **American Digital Services**. See [PRIVACY.md](PRIVACY.md) for our 100% local-network privacy guarantee.

*Dan's TV Remote is an independent utility and is not affiliated with, sponsored by, or endorsed by Apple, Samsung, LG, Roku, Amazon, Google, Vizio, Sony, Hisense, Philips, Panasonic, Vestel, or Sharp.*
