# Status

Updated December 30, 2026. Version 0.1.1, not yet released.

## Roadmap

| Phase | State |
|---|---|
| 1 Foundation: project, design system, navigation, database | done |
| 2 Onboarding: welcome, countries, playlist, guide, finish | done |
| 3 Playlists: M3U, M3U8, files, Xtream, several playlists, refresh | done |
| 4 Playback: HLS, TS, DASH, RTSP, tracks, picture size, recovery | done. HLS and TS tested with real streams, DASH and RTSP not |
| 5 Guide: source list, countries, XMLTV, matching, background updates | done |
| 6 Live TV: list and guide in one screen, preview, full screen, filters | done |
| 7 Home, favorites, search, settings, personalization, languages | done |
| 8 Premium: Play Billing, entitlements, upgrade screen, restore | done, tested with a stand-in store |
| 9 Performance | done on an emulator, see [TESTING.md](TESTING.md) |
| 10 Release: builds, documents, store listing | done, except the steps only the owner can take |

## Waiting on the owner

- Rights to the free guide sources, see [GUIDE_SOURCES.md](GUIDE_SOURCES.md)
- Signing key, Play Console account, products and prices, see [RELEASE.md](RELEASE.md)
- A legal reading of the privacy policy and terms
- A license for the source code, if others should be allowed to use it

## Outstanding

- Test on real devices: scrolling, channel change times, picture-in-picture, hardware decoding, remotes with different keys.
- Test real purchases with Play's license testers.
- Have native speakers read the four translations. The legal texts are in English only.
- Test DASH and RTSP with real streams.

## Known limits

- Movies and series in a playlist are left out on purpose. The playlist page says how many.
- No recording, reminders or catch-up TV. The app does not suggest otherwise.
- The GitHub version has only the free features, because Google Play's billing does not work outside Play.
- A guide for 10,000 channels takes about 140 MB of storage.

## Known bugs

None open. Bugs found and fixed are in the commit history.
