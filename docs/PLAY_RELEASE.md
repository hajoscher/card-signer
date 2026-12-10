# Releasing on Google Play

What is ready in this repository, what Play Console asks for and the answers, and the order of the
steps. For a personal developer account made after November 2023.

## In the repository

| | Where |
|---|---|
| Version | `app/build.gradle.kts`: `versionCode` (up by one for every upload), `versionName` |
| Upload key | `tools/make-upload-key.sh` makes it and `keystore.properties` (both kept out of git) |
| The bundle | `./gradlew :app:bundlePlayRelease` → `app/build/outputs/bundle/playRelease/app-play-release.aab`. Only the `play` flavor: **never upload `dev`** (it signs a computer's hashes, which the phone can't show) |
| Store texts | `fastlane/metadata/android/en-US/` (title, short and full description, changelogs by versionCode); F-Droid reads the same folder |
| Graphics | `fastlane/metadata/android/en-US/images/`: `icon.png` 512 × 512, `featureGraphic.png` 1024 × 500, `phoneScreenshots/` |
| Privacy policy | `web/privacy.html`, published at https://hajoscher.github.io/card-signer/privacy.html |

Release builds have no logging and no debug hooks: both are behind `BuildConfig.DEBUG`. They do
have the demo key (`app/src/main/assets`, made by `tools/make-demo-key.sh`): CAN 000000 signs with
it, and the app, the stamp, the file name and the certificate all say it is a demo. R8 is off for now (JMRTD, SCUBA,
PDFBox and Bouncy Castle load classes by name); check the download size Play shows.

## Steps

1. **Upload key:** `tools/make-upload-key.sh`, then back up the `.jks` file and its password.
2. **Publish the privacy policy:** done. GitHub Pages publishes `web/` (only `privacy.html`) with
   `.github/workflows/pages.yml` on every push that changes it. The privacy URL goes
   into Play Console; the store listing's website field gets the repository's address.
3. **Create the app** in Play Console: name "Card Signer", default language English (United
   Kingdom or United States), app, free. Use Play App Signing (the default).
4. **App content** (Policy › App content), answers below.
5. **Store listing:** the texts from `fastlane/`, the icon, the feature graphic, 2–8 phone
   screenshots. Category: Tools. Contact e-mail (shown publicly): hdrescher@gmail.com, as in the
   privacy policy.
6. **GitHub release** for every bundle that goes out, closed test included: tag `v<versionName>`
   (e.g. `v1.0.0`) on the commit it was built from, and attach the LGPL libraries' sources,
   `tools/lgpl-sources.sh` (after the bundle; it fills `build/lgpl-sources/`). The app's
   Settings › Source code and licences points there ("GitHub, release 1.0.0"), so the release
   must exist before testers install it.
7. **Closed test:** upload the bundle to a closed testing track and invite at least 12 testers
   (Google accounts, by e-mail list or Google Group). They must stay opted in for **14 days in a
   row**; someone leaving restarts the count. Internal testing doesn't count. Testers need an
   Android phone with NFC; the demo key works without a card.
8. **Apply for production** (Dashboard), answering Google's questions about the test. Review takes
   a few days.
9. **Production release**, then the same bundle stays the reference for F-Droid's reproducible build.

## App content: the answers

- **Privacy policy:** https://hajoscher.github.io/card-signer/privacy.html
- **Ads:** no ads.
- **App access:** "All or some functionality is restricted". Instructions for the reviewer:
  > Card Signer signs PDFs with a Maltese ID card. Without one, use the demo key:
  > 1. Tap "Sign a PDF" and pick any PDF (or open one with Card Signer from Files or a browser
  >    download).
  > 2. Look through the pages with the arrows; the stamp can be moved or removed. Tap "Sign with
  >    my card" (it shows any page not seen yet first).
  > 3. Type 000000 as the card number and any 6 digits as PIN. The demo key signs; no card is
  >    needed.
  > 4. The signed copy is saved in Downloads as "… (demo signed).pdf"; Open and Share are on the
  >    last screen. The stamp and the certificate say it is a demo signature.
- **Content rating:** questionnaire category "Utility, productivity, communication or other"; no to
  every content question (no violence, user-generated content, sharing of location, purchases or
  gambling). Expected: PEGI 3 / Everyone.
- **Target audience:** 18 and over (an ID card and its signature PIN). Not designed for children.
- **Data safety:**
  - Does your app collect or share any of the required user data types? **No.**
  - Reason: the app has no internet permission and sends nothing anywhere. It reads only the PDF
    the person opens with it; the signed copy is saved in the phone's Downloads and leaves the
    phone only if the person shares it, through Android's share menu.
  - Security practices (optional): data encrypted in transit: not applicable (nothing is sent).
    Way to request deletion: not applicable (nothing is collected; Recent is on the phone and
    cleared in Settings).
- **Government apps:** no. Card Signer is not made by or for a government; the listing says it is
  independent of Identità and the Government of Malta.
- **Financial features, health, news, COVID-19:** none.
- **Permissions:** NFC only, which needs no declaration form. No storage permission (the PDF
  comes through the system's picker or "Open with"; the signed copy goes to Downloads through
  MediaStore). No foreground service, no location, no background work.

## Store listing notes

- Title "Card Signer" (30 characters at most); the short description is 80 at most.
- Don't use the Maltese government's or Identità's logos or card images that look official; a
  card in screenshots should be the demo, not a real card.
- Screenshots (`phoneScreenshots/`, upload in this order; taken 10 Dec 2026 on the S22, play
  debug build): Home with Recent, a PDF with the stamp (all pages seen), a form already signed
  (its own signature field), a refused PDF (a script), the card number (with the demo hint), the
  PIN, "Hold your card", Signed (demo). Fictional PDFs ("Tenancy agreement (sample)", "Club
  membership form (sample)" with its first field demo-signed in the app, "Offer with a script
  (sample)") and the demo key; for "Hold your card" a made-up card number and no card near.
  Notifications cleared; the status bar kept, the navigation bar cut off, 9 px of white either
  side to make 1098 × 2196 (Play allows at most 2:1); Samsung's edge-panel handle painted over.
- Maltese texts (`mt-MT`) after the native-speaker review, as for Pluma.

## Still to do before the first upload

- The GitHub release `v1.0.0` with the LGPL sources (step 6), from the commit the bundle is built from
