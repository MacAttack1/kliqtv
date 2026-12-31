# Testing

Results are from December 30, 2026, version 0.2.0.

## Automated tests

```
./gradlew :core:test :app:testPlayDebugUnitTest :app:testDirectDebugUnitTest
```

| Suite | What it proves |
|---|---|
| `core` | M3U, Xtream and XMLTV parsing, time zones and daylight saving, channel matching, categories, guide windows, registry checks |
| `PlaylistImportTest` | Import, refresh, failed refresh, files, several playlists, Xtream, logins kept out of the channel table, 10,000 channels |
| `VodImportTest` | Movies and series from Xtream and M3U, everything listed whatever its country, no stored logins, favorites and places through a refresh, one kind failing, 50,000 titles, the upgrade from the 0.2.0 database |
| `VodTvTest`, `VodPhoneTest`, `VodTabletTest` | Movies, Series, details, player and empty states on each kind of screen |
| `CaptionsTest`, `CaptionsTvTest` | Real streams through the real player: closed captions in MPEG-TS and HLS that nothing declares, WebVTT beside HLS, subtitles in MKV and MP4, languages, the switch in Settings, the remote. The streams come from `tools/build_caption_samples.py` |
| `GuideImportTest` | Suggested guides, several sources, duplicates, outages with saved listings kept, conditional downloads, manual matches |
| `PhoneUiTest`, `TabletUiTest`, `TvUiTest`, `TvPagesTest` | The whole app from key press or tap to database: setup, browsing, guide, search, favorites, editing, groups, legal pages |
| `TranslationsTest` | Every text exists in every language, with the same slots |
| `AccessibilityTest` | Text contrast of at least 4.5 to 1 in both themes and all accents, touch targets of 48 dp, a spoken name on every control |
| `GitHubUpdaterTest` | Version choice, checksum, damaged download, no checksum means no offer |

UI tests run on the computer with Robolectric and save pictures to `app/build/screens`. All tests pass.

## On a device

Tested on an Android TV emulator: Android 9, 1.5 GB of memory, no graphics or processor acceleration, so times are several times slower than a real TV. **No physical TV, phone or tablet has been used yet.**

| Checked | Result |
|---|---|
| Setup with only a remote, including the on-screen keyboard | works |
| HLS and MPEG-TS playback, audio tracks | works |
| Full screen and back, list and guide | the stream continues without a restart |
| Broken channel | clear message after three tries, OK retries |
| Server stopped while watching | shows Reconnecting, then resumes by itself |
| Number keys, channel up and down, menu key | work |

## Performance

Optimized build on the emulator above.

| Measure | 120 to 1,000 channels | 10,000 channels, 690,000 listings |
|---|---|---|
| Import | 9 s for 120 | 37 to 41 s |
| Guide download and matching | 50 s for 68,600 listings | 8 min, in the background |
| Cold start, median of 5 | 3.6 s | 4.1 s |
| Memory in Live TV | 73 MB | 62 MB |
| Memory while importing the guide | | 71 MB |
| Processor use when idle | | 0% |
| Channel change to first picture | | 2.9 to 4.3 s |
| Database size | | about 140 MB |

With 5,000 channels the import takes 22 s, or 33 s when the connection is limited to 512 kbit/s. Right after installing, before Android has compiled the app, it takes about 49 s. On the slow connection Home and the channels can be used while the guide is still downloading.

Movies and series, with an Xtream login offering 3,000 channels, 20,000 movies and 2,000 series: they import in the background after the guide, and memory stays between 48 and 54 MB. A ten-minute film continued from the middle shows its picture after 7 s once Android has compiled the app, and after 13 to 17 s before that. Most of it is reading the film's index on the slow emulator. An episode opened from its start took 6 s. Installing 0.3.0 over the published 0.2.0 keeps the playlist and channels.

On a desktop computer the parsers handle 200,000 playlist entries in 0.3 s, 500,000 programmes in 1.4 s, and 12,000 channel matches in 0.3 s.

Frame rates were not measured, because the emulator draws everything on the processor and the numbers would mean nothing. Check scrolling on a real 1 to 2 GB TV before launch.

## Run it yourself

```
python3 -I tools/devserver/server.py --channels 10000
./gradlew :app:assemblePlayBenchmark
adb install -r app/build/outputs/apk/play/benchmark/app-play-benchmark.apk
adb shell am start -W -n tv.kliq.app.benchmark/tv.kliq.app.MainActivity
```

`benchmark` is the release build with a debug signature. Android compiles it with the baseline profile after `adb shell cmd package compile -m speed-profile -f tv.kliq.app.benchmark`.

### Record the baseline profile again

Do this after large changes to start-up or Live TV. It needs a rooted emulator.

1. Build with `-Pkliq.profile`, which keeps real class names, and install.
2. Use the app: start it, open Live TV, scroll, open the guide, play a channel.
3. `adb shell kill -USR1 $(adb shell pidof tv.kliq.app.benchmark)` saves the profile.
4. `adb shell profman --dump-classes-and-methods` with the saved profile and the APK, keep the lines for classes and methods, and write them to `app/src/main/baseline-prof.txt`.
