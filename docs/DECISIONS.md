# Decisions

Each entry gives the choice, then why.

**Two builds from one code base.** Google Play does not let its apps update themselves. So `play` has no updater, and `direct` has the GitHub updater. Everything else is the same.

**Free, with nothing to buy.** Decided by the owner on December 30, 2026. Billing, the upgrade screen and all limits were removed. The earlier code is in the history up to version 0.1.1.

**Two modules, wired by hand.** The object graph is about a dozen objects. Hilt would add build time and start-up work without making it clearer.

**OkHttp without Retrofit or Ktor.** The app makes four kinds of requests. Media3 and Coil share the same client and connection pool.

**No navigation library.** There are seven tabs and one stack of pages. A list in `AppModel` covers it and gives full control over where TV focus returns.

**No `tv-material`.** Material 3 with our own components gives one design system for TV and touch, with focus handled in `KSurface`.

**Free guides are opt-in and labeled.** See [GUIDE_SOURCES.md](GUIDE_SOURCES.md).

**Movies and Series are their own tabs.** Decided by the owner on December 30, 2026. A phone held upright has room for five tabs, so Favorites and Settings moved to the top of Home there. TVs, tablets and phones on their side show all seven.

**Lists show everything in a playlist, whatever its country.** Decided by the owner on December 31, 2026. A country filter existed in 0.3.0 and was removed in 0.4.0, together with the country question in setup. Sorting out unwanted countries is left to the provider.

**Titles load up front, details on demand.** A library can hold 100,000 titles. The list is imported after the channels and guides. Plots, casts and episodes are fetched when somebody opens a title.

**Adult categories stay off shared screens.** Their titles show only when their own category is opened, not on shelves, in "All" or in search.

**HTTP addresses are allowed.** Many providers offer nothing else. Requests that KLIQ TV itself makes use HTTPS.

**Translations keyed by English text, chosen in the app.** Android's per-app language setting needs API 33, which few TVs have. A missing text shows in English.

**Crash reports stay on the device.** The last crash is written to private storage with addresses removed. The viewer can share it from About. There is no analytics or advertising SDK.

**R8 with a recorded baseline profile.** Start-up on the test emulator fell from 5.6 to 3.6 seconds with it.

## Versions

`gradle/libs.versions.toml` is the full list. All are stable releases as of December 2026.

| | | | |
|---|---|---|---|
| Kotlin 2.5.0 | AGP 9.5.3 | Gradle 9.9.4 | KSP 2.3.16 |
| Compose BOM 2026.12.00 | Media3 1.11.2 | Room 2.8.5 | DataStore 1.3.0 |
| WorkManager 2.12.0 | OkHttp 5.5.1 | Coil 3.7.0 | |
| Coroutines 1.11.0 | Serialization 1.13.0 | Robolectric 4.18.1 | Roborazzi 1.85.0 |
