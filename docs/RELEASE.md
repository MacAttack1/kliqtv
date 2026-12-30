# Releasing

## Names that cannot change after the first release

| | Value |
|---|---|
| Application id | `tv.kliq.app` |
| Subscription | `kliq_premium`, with base plans `monthly` and `annual` |
| One-time product | `kliq_premium_lifetime` |

Before publishing, check that "KLIQ TV" is free to use as a name and trademark in the countries where it will be sold.

## Signing key

Make one key and keep it safe. Losing it means the GitHub version can never be updated again. Never commit it: the repository is public.

```
keytool -genkeypair -v -keystore kliq-release.jks -alias kliq -keyalg RSA -keysize 4096 -validity 10000
```

For builds on your computer, create `keystore.properties` in the project folder. Git ignores it.

```
storeFile=/safe/place/kliq-release.jks
storePassword=...
keyAlias=kliq
keyPassword=...
```

## Version

Change `versionMajor`, `versionMinor` and `versionPatch` in `app/build.gradle.kts`. The version code follows from them.

## GitHub release, with automatic updates

Installed copies of the `direct` build look at the newest release of this repository, check the SHA-256 that GitHub publishes for the file, and offer the update in Settings. Android asks before installing.

Once, under the repository's Settings, Secrets and variables, Actions, add:

| Secret | Value |
|---|---|
| `KLIQ_KEYSTORE_BASE64` | output of `base64 -w0 kliq-release.jks` |
| `KLIQ_STORE_PASSWORD` | keystore password |
| `KLIQ_KEY_ALIAS` | `kliq` |
| `KLIQ_KEY_PASSWORD` | key password |

Then for each version, change the number, commit, and push a tag:

```
git tag v0.1.0 && git push origin v0.1.0
```

`.github/workflows/release.yml` tests, builds, signs and publishes it.

## Google Play

1. Create the app in Play Console with the application id above, and accept Play App Signing.
2. Copy the license key from Monetization setup. Put `kliq.playLicenseKey=...` in `~/.gradle/gradle.properties`. It is a public key, but each developer account has its own.
3. `./gradlew :app:bundlePlayRelease`, then upload `app/build/outputs/bundle/playRelease/app-play-release.aab`.
4. Create the products above and set prices. Free trials are offers on the base plans, and the app shows them by itself.
5. Turn on the Android TV form factor and add the TV banner and TV pictures.
6. Copy the listing from [store/listing.md](../store/listing.md), the pictures from `store/`, and the answers below.
7. Use internal testing first, with license testers, and try: buy, cancel, restore on a second device, a declined card, and a pending payment. Purchases have only been tested against a stand-in store so far.

Personal developer accounts need a closed test before production access: at least 12 testers who stay opted in for 14 days in a row (checked December 2026). Organization accounts do not, but need a D-U-N-S number. A personal account that sells anything shows the owner's legal name and full address on Google Play.

### Answers for Play Console

| Question | Answer |
|---|---|
| Privacy policy | https://github.com/MacAttack1/kliqtv/blob/main/app/src/main/assets/legal/privacy.md |
| Ads | No |
| App access | Everything works without an account. Reviewers need a playlist, so give them the address of one you have the rights to |
| Data safety: collected or shared by the developer | None. Playlist logins go only to the provider the viewer enters |
| Data safety: Google Play Billing | Follow Google's current guidance for the Billing Library, which can send diagnostics to Google |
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
