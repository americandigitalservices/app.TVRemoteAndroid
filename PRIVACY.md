# Privacy Policy — Dan's TV Remote (Android)

**Effective Date:** December 25, 2026  
**Developer:** Daniel Horning / American Digital Services  
**Contact:** dsoundmn@gmail.com

## Overview

**Dan's TV Remote** is a local-network universal TV remote for Android phones and tablets. Your privacy is fundamental to how the app is built: **Dan's TV Remote does not collect, store, sell, or share any personal data.**

## Data Collection

- **Personal Data:** None. The app requires no account, login, email address, or personal profile.
- **Analytics & Tracking:** None. Dan's TV Remote contains zero Google Play Services telemetry, zero advertising SDKs, and zero cross-app tracking.
- **Diagnostics:** No usage telemetry is transmitted to the developer or any third party.

## Local Network Access

Dan's TV Remote uses local Wi-Fi networking (`INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`) solely to discover and communicate directly with smart TVs and streaming boxes on your local network. It does **not** request Location permission. All remote commands, live keyboard typing, and Now Playing status stay strictly on your local network.

## On-Device Storage

Pairing keys, TV tokens, discovered local IP addresses, custom TV/group names, hidden device IDs, and custom app ordering are stored **exclusively on your device** and excluded from cloud backups (`android:allowBackup="false"`).

## App Artwork Lookup

When displaying a connected TV's app launcher grid, Dan's TV Remote fetches app icons directly from your local TV when available, or ephemerally queries Apple's public iTunes Lookup API (`itunes.apple.com`) with the connected TV's public app bundle IDs or names (such as `com.netflix.Netflix`) solely to download and cache app icon artwork locally on your device. Apps installed on your Android phone or tablet are **never** read or transmitted, and no personal information, account details, or device identifiers are sent.

## Children's Privacy

Because Dan's TV Remote collects no personal information from any user, it does not knowingly collect data from children under 13.

## Contact

If you have questions about this Privacy Policy, contact **dsoundmn@gmail.com** or open an issue on [GitHub](https://github.com/americandigitalservices/app.TVRemoteAndroid/issues).
