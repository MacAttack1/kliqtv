# KLIQ TV

A lightweight IPTV player for Android TV, Google TV, phones and tablets. Live TV and the program guide are one screen: browse a list or a guide grid while the picture keeps playing beside it. Movies and series from your provider have their own tabs.

KLIQ TV is a player. It comes with no channels, subscriptions or streams. Viewers add an M3U playlist, a playlist file or an Xtream login from their own provider.

| | |
|---|---|
| Android | 7.0 (API 24) and newer, targets API 36 |
| Size | about 3.7 MB |
| Languages | English, Spanish, French, German, Portuguese |
| Status | version 0.4.1. See [docs/STATUS.md](docs/STATUS.md) |

## Download

**[Download KLIQ TV for Android](https://github.com/MacAttack1/kliqtv/releases/latest)**: open it and choose the `.apk` file under Assets (Android 7 or newer: TVs, TV boxes, phones and tablets)

It is free. Allow your browser or file app to install apps when Android asks. On a TV, open the same link with the Downloader app. KLIQ TV tells you when a new version is ready.

## Build

You need JDK 21 and the Android SDK (platform 37.2).

```
./gradlew :app:assembleDirectDebug        # the version for GitHub, updates itself
./gradlew :app:assemblePlayDebug          # the version for Google Play, without the updater
./gradlew :core:test :app:testPlayDebugUnitTest :app:testDirectDebugUnitTest
```

To try it without a TV provider, run the made-up one: `python3 -I tools/devserver/server.py`. From an Android emulator its playlist is `http://10.0.2.2:8899/playlist.m3u`.

## Find your way around

| Path | Contents |
|---|---|
| `core/` | Plain Kotlin: playlist and guide parsers, channel matching, categories, countries, movie titles, guide windows |
| `app/` | The Android app: database, downloads, player, screens |
| `registry/epg-sources.json` | The list of free TV guides. Installed apps read it from here, so it changes without an app update |
| `store/` | Google Play listing text and pictures |
| `tools/` | Generators for icons, the guide list and store pictures, and the test provider |
| `docs/` | [Status](docs/STATUS.md), [architecture](docs/ARCHITECTURE.md), [decisions](docs/DECISIONS.md), [testing](docs/TESTING.md), [releasing](docs/RELEASE.md), [guide sources](docs/GUIDE_SOURCES.md) |

No open-source license has been chosen, so the code is public to read but all rights are reserved. The Archivo typeface is under the SIL Open Font License. Other components are listed in the app under Settings, About.
