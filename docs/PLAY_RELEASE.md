# Releasing on Google Play

What is ready in this repository, what Play Console asks for and the answers, and the order of the
steps. For a personal developer account made after November 2023.

## In the repository

| | Where |
|---|---|
| Version | `app/build.gradle.kts`: `versionCode` (up by one for every upload), `versionName` |
| Upload key | `tools/make-upload-key.sh` makes it and `keystore.properties` (both kept out of git) |
| The bundle | `./gradlew :app:bundleRelease` → `app/build/outputs/bundle/release/app-release.aab` |
| Store texts | `fastlane/metadata/android/en-US/` (title, short and full description, changelogs by versionCode); F-Droid reads the same folder |
| Graphics | `fastlane/metadata/android/en-US/images/`: `icon.png` 512 × 512, `featureGraphic.png` 1024 × 500, `phoneScreenshots/` |
| Privacy policy | `web/privacy.html`, published next to the demo page |

Release builds have no test key, no logging and no debug hooks: all of them are behind
`BuildConfig.DEBUG`, and the test key's files are debug assets. R8 is off for now (JMRTD, SCUBA and
Bouncy Castle load classes by name); the download is about 15 MB.

## Steps

1. **Upload key:** `tools/make-upload-key.sh`, then back up the `.jks` file and its password.
2. **Publish the web page and the privacy policy** (GitHub Pages from `web/`). The privacy URL goes
   into Play Console, the demo page into the store listing's website field.
3. **Create the app** in Play Console: name "Card Signer", default language English (United
   Kingdom or United States), app, free. Use Play App Signing (the default).
4. **App content** (Policy › App content), answers below.
5. **Store listing:** the texts from `fastlane/`, the icon, the feature graphic, 2–8 phone
   screenshots. Category: Tools. Contact e-mail (shown publicly).
6. **Closed test:** upload the bundle to a closed testing track and invite at least 12 testers
   (Google accounts, by e-mail list or Google Group). They must stay opted in for **14 days in a
   row**; someone leaving restarts the count. Internal testing doesn't count. Testers need an
   Android phone with NFC; the demo key works without a card.
7. **Apply for production** (Dashboard), answering Google's questions about the test. Review takes
   a few days.
8. **Production release**, then the same bundle stays the reference for F-Droid's reproducible build.

## App content: the answers

- **Privacy policy:** the URL of `web/privacy.html`.
- **Ads:** no ads.
- **App access:** "All or some functionality is restricted". Instructions for the reviewer:
  > Card Signer signs for a computer with a Maltese ID card. Without one, use the demo key:
  > 1. On a computer with Bluetooth, open the demo page (DEMO-URL) in Chrome or Edge and choose
  >    any PDF.
  > 2. In the app, tap "Scan the computer's code" and scan the page's QR code, then on the page click
  >    "I've scanned it" and "Connect to my phone", and pick the one device listed.
  > 3. On the phone: check the request, type 000000 as the card number and any 6 digits as PIN.
  > 4. The page offers the signed PDF for download; its stamp and certificate say "demo".
- **Content rating:** questionnaire category "Utility, productivity, communication or other"; no to
  every content question (no violence, user-generated content, sharing of location, purchases or
  gambling). Expected: PEGI 3 / Everyone.
- **Target audience:** 18 and over (an ID card and its signature PIN). Not designed for children.
- **Data safety:**
  - Does your app collect or share any of the required user data types? **No.**
  - Reason: nothing leaves the phone except over the Bluetooth link to the computer whose code was
    scanned, and that link is encrypted end to end with a key from that code (ECDH P-256, AES-256-GCM).
    Play's rules exempt data sent off the device that only the sender and recipient can read.
    The app has no internet permission.
  - Security practices (optional): data encrypted in transit: yes. Way to request deletion: not
    applicable (nothing is collected; Recent is on the phone and cleared in Settings).
- **Government apps:** no. Card Signer is not made by or for a government; the listing says it is
  independent of Identità and the Government of Malta.
- **Financial features, health, news, COVID-19:** none.
- **Permissions:** CAMERA, NFC, BLUETOOTH_ADVERTISE and BLUETOOTH_CONNECT need no declaration
  form. No foreground service, no location, no background work.

## Store listing notes

- Title "Card Signer" (30 characters at most); the short description is 80 at most.
- Don't use the Maltese government's or Identità's logos or card images that look official; a
  card in screenshots should be the demo, not a real card.
- Screenshots: from the S22 with the demo key (S1 Home, S4 the request, S5 PIN, S7 Done, the
  demo page's D2). `adb exec-out screencap -p > shot.png`.
- Maltese texts (`mt-MT`) after the native-speaker review, as for Pluma.

## Still to do before the first upload

- Launcher icon and store graphics (mocks first)
- Demo mode in release builds (mocks first)
- Contact address in `web/privacy.html` (`CONTACT`) and in Play Console
- The public repository and GitHub Pages, then DEMO-URL above
- Screenshots
