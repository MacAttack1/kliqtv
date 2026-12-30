# Decisions

Each entry gives the choice, then why.

**Two builds from one code base.** Google Play does not let its apps update themselves, and Play Billing does not work outside Play. So `play` has Billing and no updater, and `direct` has the GitHub updater, no purchases, and only the free features.

**Two modules, wired by hand.** The object graph is about a dozen objects. Hilt would add build time and start-up work without making it clearer.

**OkHttp without Retrofit or Ktor.** The app makes four kinds of requests. Media3 and Coil share the same client and connection pool.

**No navigation library.** There are five tabs and one stack of pages. A list in `AppModel` covers it and gives full control over where TV focus returns.

**No `tv-material`.** Material 3 with our own components gives one design system for TV and touch, with focus handled in `KSurface`.

**Free guides are opt-in and labeled.** See [GUIDE_SOURCES.md](GUIDE_SOURCES.md).

**Movies and series in a playlist are counted, not imported.** KLIQ TV is for live channels. The playlist page says how many were left out.

**HTTP addresses are allowed.** Many providers offer nothing else. Requests that KLIQ TV itself makes use HTTPS.

**Translations keyed by English text, chosen in the app.** Android's per-app language setting needs API 33, which few TVs have. A missing text shows in English.

**Crash reports stay on the device.** The last crash is written to private storage with addresses removed. The viewer can share it from About. There is no analytics or advertising SDK.

**Purchases are checked on the device.** Signatures are verified against the Play license key, and Google Play is asked again at start and on return to the app. The saved answer is used only while Play cannot be reached, for up to 7 days. There is no server of ours, which also means a determined person with a modified app could unlock Premium. A server-side check is the upgrade if that ever matters.

**R8 with a recorded baseline profile.** Start-up on the test emulator fell from 5.6 to 3.6 seconds with it.

## Versions

`gradle/libs.versions.toml` is the full list. All are stable releases as of December 2026.

| | | | |
|---|---|---|---|
| Kotlin 2.5.0 | AGP 9.5.3 | Gradle 9.9.4 | KSP 2.3.16 |
| Compose BOM 2026.12.00 | Media3 1.11.2 | Room 2.8.5 | DataStore 1.3.0 |
| WorkManager 2.12.0 | OkHttp 5.5.1 | Coil 3.7.0 | Play Billing 9.2.1 |
| Coroutines 1.11.0 | Serialization 1.13.0 | Robolectric 4.18.1 | Roborazzi 1.85.0 |
