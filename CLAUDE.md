# Card Signer: notes for Claude

What it is: see `README.md`. The phone signs a PDF it shows, with the ID card over NFC (`pdf/`).

Two flavors: `play` (Google Play: PDFs on the phone, NFC only) and `dev` (adds signing for a
computer: QR code, Bluetooth LE, `docs/PROTOCOL.md`, `dev/web/computer.html`). Bluetooth and camera
code lives in `app/src/dev`, with stand-ins in `app/src/play`; shared code checks
`BuildConfig.COMPUTER_LINK`. **The dev flavor never goes to Play**: a computer's hashes can't be
shown, so a scam page could get a qualified signature on a document the person never saw.

## Keep it minimal

- The play app's only permission is NFC (the dev flavor adds camera, Bluetooth advertise and
  connect). **No INTERNET, no Google Play services.** A new permission or dependency is a
  product decision: ask first.
- Every library in a build needs an entry in `app/licences.json` (its licence text in
  `app/src/main/assets/licenses`, what it does in `lib_<id>`); the `<variant>Licences` task fails
  the build otherwise. Settings › Source code and licences shows them (mocks L1–L3). LGPL ones
  must have a sources jar on Maven Central (`tools/lgpl-sources.sh`, attached to each GitHub
  release), or their source attached by hand.
- `web/privacy.html`, the Play texts in `fastlane/` and `README.md` promise this. Anything that
  would make one of them untrue needs the user's decision, and then all three change together.
- `web/` holds only the privacy policy (Play needs its URL; `.github/workflows/pages.yml` publishes `web/` to
  https://hajoscher.github.io/card-signer/privacy.html).
  Nothing else goes there: the dev flavor's page, `dev/web/computer.html`, is never published.
  It has no server and makes no requests: the PDF stays in the browser, pdf.js is vendored
  (`dev/web/vendor/pdfjs`), and the page must work opened as a file (classic scripts).

## What you see is what you sign

- A PDF is signed only as the phone shows it: `PdfCheck` refuses (not warns) anything another
  program could show differently, and every page must be seen first. Loosening a refusal is a
  product decision.

## Protocol

- `docs/PROTOCOL.md` is the reference. `phone_link_vectors.json` exists twice
  (`app/src/test/resources`, `dev/web/tests`): keep both copies identical, and change the app, the
  page and both test suites together.

## Card and signing

- The signature PIN is asked for each signature. For a computer (dev flavor) "once per request"
  is a setting with its trade-off explained on screen.
- The card signs RSASSA-PSS over SHA-256. Demo mode: CAN 000000 signs with the public demo key
  (`app/src/main/assets`, `tools/make-demo-key.sh`), and the app, stamp, certificate and page
  all say it is a demo.
- Never log or store the CAN, the PIN or certificate contents. Logging is behind
  `BuildConfig.DEBUG`.

## Texts and UI

- Every text the person reads is in `res/values/strings.xml`, read through `i18n/L`. Plain,
  short wording.
- UI changes start as HTML mocks, approved by the user before they are built.

## Build and test

```sh
./gradlew :app:testPlayDebugUnitTest :app:testDevDebugUnitTest
./gradlew :app:assemblePlayDebug        # or assembleDevDebug
node --test dev/web/tests/*.test.js # CHECK_PYTHON=<python with pyHanko> also validates signed PDFs
```

Release steps: `docs/PLAY_RELEASE.md`. The upload key and `keystore.properties` never go in git.

## Git

- `master` is the app (both flavors) and the pages, as released. Experiments live on their own branches in
  separate worktrees: never switch branches in the main checkout.
- Other sessions may be editing at the same time: commit only your own files and hunks.
- Push only when the user asks.
- Licence EUPL-1.2, also for new files.
