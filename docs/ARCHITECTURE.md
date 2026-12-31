# Architecture

Two modules. `:core` is plain Kotlin with no Android in it, so the logic that is easiest to get wrong is tested in seconds on any computer. `:app` holds everything that touches Android.

```
screens (ui)  ->  AppModel, LiveModel, VodModel  ->  repositories (data)  ->  Room, OkHttp, files
                         |                        |
                  PlaybackEngine (Media3)     core: parsers, matcher, policies
```

| Area | Where |
|---|---|
| Presentation | `app/ui`, one file per destination, shared parts in `ui/components`, tokens in `ui/theme` |
| Domain rules | `core`: `playlist`, `epg`, `guide`, `category`, `country`, `vod` |
| Data | `app/data`: `PlaylistRepository`, `ChannelRepository`, `VodImport`, `VodRepository`, `EpgRepository`, `Settings`, `data/db` |
| Playback | `app/playback/PlaybackEngine` |
| Updates | `app/update`: does nothing in `play`, GitHub releases in `direct` |

`AppGraph` in `KliqApplication.kt` creates everything lazily by hand.

## Rules that keep it fast on a 1 GB TV

- **Live TV holds ids, not channels.** A list of 10,000 channels is a `LongArray` of 80 KB. Rows load in pages of 30 around the viewer and are dropped again.
- **Movies and series work the same way.** Posters load in pages, and at the size the screen needs.
- **Guide data stays in the database.** The grid asks only for the hours and rows on screen.
- **Files are streamed.** Playlists and XMLTV are parsed while they are read, and written in batches with many rows per statement. A refresh compares fingerprints and writes only what changed.
- **Only matched listings are saved.** Programmes for channels the viewer does not have are skipped during parsing.
- **There is one video surface.** `VideoHost` sits at the root and moves to wherever a `VideoSlot` is, or fills the screen. Switching between list, guide and full screen never restarts the stream.
- **No regexes per channel.** On Android each regex call crosses into native code. Name normalizing and playlist parsing use plain loops.
- **Readers never wait for writers.** Room runs in write-ahead mode, and `Home` reloads at most once a second during an import.

## What survives a refresh

Channels have a stable key (`ChannelIdentity`), so favorites, custom names, logos, order, groups, hidden state and guide choices live in their own tables and stay attached. A channel that disappears is marked absent, not deleted, while it has any of these.

## TV guide

1. `registry/epg-sources.json` lists sources by country. The app has a copy inside and fetches newer ones from GitHub.
2. Sources are suggested by where most of the channels come from, or by the device's region before there are any. Every source can be chosen in Settings. The country of a channel is used only for this and for matching. It never decides what is listed.
3. `EpgRepository` downloads a source with ETag and Last-Modified, then streams it through `XmltvParser`.
4. `ChannelMatcher` pairs channels by manual choice, then id, exact name, US call sign, and near-identical name. Numbers must agree exactly, so ESPN never becomes ESPN 2, and every word needs a partner.
5. A failed source keeps its saved listings, retries with growing delays and shows its state in Settings.

## Playlist logins

Addresses and logins are sealed with an AES-GCM key held by the Android keystore. The channel table stores addresses with the login masked out, and the real address is built when playback starts. Logs pass through `Redactor`. The app has no backup, so nothing is copied to a cloud account.

## Database

Room, version 2, schemas in `app/schemas`. A change needs a new version, a migration and a test that runs it against the exported schema. There is deliberately no destructive fallback, because it would erase favorites.

## Interface languages

`tr("English text")` looks the text up in `app/src/main/assets/i18n/<language>.json`. To add a language, add the file and one line in `Strings.languages`. `TranslationsTest` reads the source code and fails if any text is missing in any language.
