# Free TV guide sources

**Read this before publishing on Google Play.** We found no free guide source that states permission for commercial use. "Free to download" is not a license. KLIQ TV being free lowers the stakes but does not give permission.

| Source | Countries | Updates | Format | Stated terms | In the app |
|---|---|---|---|---|---|
| epgshare01.online | 76 country files | daily | XMLTV, gzip | none | offered, marked `UNSTATED` |
| i.mjh.nz | 35 files, Australia, New Zealand, and free streaming services | updated during the day | XMLTV, gzip | none for the data | offered, marked `UNSTATED` |
| iptv-org/epg | tools to build guides yourself, no hosted files | | | the tools are open source, which does not cover the listings they collect | not used |
| EPGTalk | United States and others | | XMLTV | not cleared in our review | left out |

Country names and codes come from iptv-org/database, which is in the public domain.

## How the app handles this

- Nothing is downloaded until the viewer turns a guide on. The setup screen suggests sources for the chosen countries.
- Each source is named, and the app says the guides are published by independent projects and may stop at any time.
- Guides go straight from the publisher to the viewer's device. KLIQ TV does not host or repackage them.
- A guide that comes with the viewer's own playlist or Xtream login is always preferred, and needs none of the above.
- Any source can be removed for everyone, without an app update, by editing `registry/epg-sources.json`.

## Before launch, choose one

1. Ask the publishers for written permission. Best if the free guides are to stay a headline feature.
2. License listings from a commercial supplier, such as Gracenote or a regional one.
3. Empty the `sources` list. The app keeps working with provider guides and guide addresses that viewers enter.

## Editing the list

`tools/build_registry.py` regenerates the file. Raise `revision`, then commit to `main`. Apps fetch it about every six hours, when online, and ignore a file that is older, incomplete or malformed.
