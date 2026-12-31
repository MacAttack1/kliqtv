# Status

Updated December 30, 2026. Version 0.3.0. 0.2.0 is on GitHub. Not yet on Google Play.

## Roadmap

| Phase | State |
|---|---|
| 1 Foundation: project, design system, navigation, database | done |
| 2 Onboarding: welcome, playlist, guide, finish | done |
| 3 Playlists: M3U, M3U8, files, Xtream, several playlists, refresh | done |
| 4 Playback: HLS, TS, DASH, RTSP, tracks, picture size, recovery | done. HLS and TS tested with real streams, DASH and RTSP not |
| 5 Guide: source list, XMLTV, matching, background updates | done |
| 6 Live TV: list and guide in one screen, preview, full screen, filters | done |
| 7 Home, favorites, search, settings, personalization, languages | done |
| 8 Premium | built, then removed: the app is completely free |
| 8b Movies and series: import, own tabs, details, player that remembers your place, next episode | done in 0.3.0. Tested against a test provider, not yet a real one |
| 9 Performance | done on an emulator, see [TESTING.md](TESTING.md) |
| 10 Release: builds, documents, store listing | done, except the steps only the owner can take |

## Waiting on the owner

- Rights to the free guide sources, see [GUIDE_SOURCES.md](GUIDE_SOURCES.md)
- Play Console account, see [RELEASE.md](RELEASE.md)
- A legal reading of the privacy policy and terms
- A license for the source code, if others should be allowed to use it

## Outstanding

- Test on real devices: scrolling, channel change times, picture-in-picture, hardware decoding, remotes with different keys.
- Have native speakers read the four translations. The legal texts are in English only.
- Test DASH and RTSP with real streams.
- Take the TV store pictures again. The ones in `store/tv` show the menu before Movies and Series were added.

## Known limits

- The player offers closed captions on every live channel with a picture, because most channels do not say whether they carry any. Only the first caption service (CC1) is offered when nothing is declared. Teletext subtitles, used in Europe, are not supported. Captions hidden inside the picture of an MP4 or MKV file are not read, ordinary subtitle tracks are.
- DVB and PGS picture subtitles are read by Media3 and have not been tested.
- A playlist needs at least one live channel. One with only movies is refused.
- No recording, reminders, downloads or catch-up TV. The app does not suggest otherwise.
- A guide for 10,000 channels takes about 140 MB of storage.

## Known bugs

None open. Bugs found and fixed are in the commit history.
