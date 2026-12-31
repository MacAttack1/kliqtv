# Releasing

## Names that cannot change after the first release

| | Value |
|---|---|
| Application id | `tv.kliq.app` |

Before publishing, check that "KLIQ TV" is free to use as a name and trademark in the countries where it will be sold.

## Signing key

Every version on GitHub must be signed with the same key, or installed copies refuse the update. The key was made on December 30, 2026. It is kept by the owner outside this public repository, with its password in `keystore.properties`. **Keep two copies.** If the key is lost, everyone has to uninstall and start again.

To build, put `keystore.properties` in the project folder and point `storeFile` at the key. Git ignores both files.

## Version

Change `versionMajor`, `versionMinor` and `versionPatch` in `app/build.gradle.kts`. The version code follows from them.

## GitHub release, with automatic updates

Installed copies check the newest release each time they open. They compare the file with the SHA-256 that GitHub publishes, and offer the update in a message and in Settings. Android asks before installing. From Android 12, it can skip that question once KLIQ TV has installed an update itself.

By hand:

```
./gradlew :app:assembleDirectRelease
```

Create a release named `v<version>` from `main`, and attach `app/build/outputs/apk/direct/release/app-direct-release.apk` as `kliq-tv.apk`. The app finds the file by its `.apk` ending, so a browser renaming it to `kliq-tv.1.apk` does no harm.

Or let GitHub do it: under Settings, Secrets and variables, Actions, add `KLIQ_KEYSTORE_BASE64` (from `base64 -w0 kliq-release.jks`), `KLIQ_STORE_PASSWORD`, `KLIQ_KEY_ALIAS` and `KLIQ_KEY_PASSWORD`. After that, pushing a tag such as `v0.2.1` tests, builds, signs and publishes it. Without the secrets the workflow does nothing.

## Google Play

1. Create the app in Play Console with the application id above, and accept Play App Signing.
2. Set the app as free. An app that has been free on Google Play can never become a paid download.
3. Put the signing key details in `keystore.properties`, as described above.
4. `./gradlew :app:bundlePlayRelease`, then upload `app/build/outputs/bundle/playRelease/app-play-release.aab`.
5. Turn on the Android TV form factor and add the TV banner and TV pictures.
6. Copy the listing from [store/listing.md](../store/listing.md), the pictures from `store/`, and the answers below.
7. Use internal testing first.

Personal developer accounts need a closed test before production access: at least 12 testers who stay opted in for 14 days in a row (checked December 2026). Organization accounts do not, but need a D-U-N-S number. A personal account shows the owner's legal name and country on Google Play. The full address is shown only for apps that make money, or where local law requires it.

### Answers for Play Console

| Question | Answer |
|---|---|
| Privacy policy | https://github.com/MacAttack1/kliqtv/blob/main/app/src/main/assets/legal/privacy.md |
| Ads | No |
| App access | Everything works without an account. Reviewers need a playlist, so give them the address of one you have the rights to |
| Data safety: collected or shared by the developer | None. Playlist logins go only to the provider the viewer enters |
| Data encrypted in transit | Answer no, because a viewer's provider may offer only http |
| Target audience | 18 and over is the simplest. The app is not made for children |
| Content rating | Reference or utility app that plays content the user supplies |
| Government, financial, health features | None |

Google Play removes players that appear to offer unauthorized content. Keep the listing, pictures and support replies free of real channel names, logos and playlist links. The pictures in `store/` use only made-up channels.

## Store pictures

```
python3 tools/build_store_media.py /tmp/store-media
KLIQ_STORE_MEDIA=/tmp/store-media ./gradlew :app:testPlayDebugUnitTest --tests '*StoreShots*'
```

Phone and tablet pictures land in `app/build/screens`. TV pictures are screenshots of the emulator playing the test provider with that folder as `--media`.

## Before the first public release

- Settle the rights to the free guides: [GUIDE_SOURCES.md](GUIDE_SOURCES.md).
- Have a lawyer read the privacy policy and terms in `app/src/main/assets/legal`.
- Try it on at least one inexpensive TV or TV box, one phone and one tablet.
