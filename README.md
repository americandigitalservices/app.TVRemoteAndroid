# Dan's TV Remote for Android

Native **Kotlin + Jetpack Compose** universal Wi-Fi TV remote for Android phones and tablets — companion repository to [Dan's TV Remote for macOS, iPhone & iPad](https://github.com/americandigitalservices/app.TVRemote).

- **100% local & private:** Zero accounts, zero ads, zero tracking, zero Google Play Services dependencies (F-Droid, Obtainium, GitHub Releases APK, and Google Play AAB ready).
- **Planned full 13-ecosystem parity:** Apple TV, Samsung (Tizen / H-J Encrypted / Legacy), LG (webOS / NetCast), Roku (ECP-2 WebSocket + HTTP), Amazon Fire TV (Lightning HTTPS + DIAL Wake + ADB), Google / Android TV (Remote v2 mTLS + ADB), Vizio SmartCast, Sony Bravia, Hisense VIDAA, Philips JointSpace, Panasonic VIERA, Vestel, and Sharp Aquos.
- **Multi-network TV management:** Collapsible `/24` IP-block device groups, custom TV & group names, Hide/Show Hidden devices, Offline Demo TV Mode, and Settings & About panel.

## Build & Test

Requires **JDK 21** (or 17) and the **Android SDK** (`compileSdk 36`).

```bash
# Show available make commands
make

# Run unit tests
make test

# Build debug APK
make build

# Build & install onto connected Android device or emulator via adb
make deploy

# Build signed release APK + Play Store AAB
make release VERSION=0.1.0
```
