# Card Signer: notes for Claude

What it is: see `README.md`. The phone reads the ID card over NFC; the computer (the page in
`web/`, or any program that speaks `docs/PROTOCOL.md`) gets the signatures over Bluetooth LE.

## Keep it minimal

- The app's permissions are NFC, camera, Bluetooth advertise and connect. **No INTERNET, no Google
  Play services.** A new permission or dependency is a product decision: ask first.
- `web/privacy.html`, the Play texts in `fastlane/` and `README.md` promise this. Anything that
  would make one of them untrue needs the user's decision, and then all three change together.
- The web page has no server and makes no requests: the PDF stays in the browser, pdf.js is
  vendored (`web/vendor/pdfjs`), and the page must still work opened as a file (classic scripts).

## Protocol

- `docs/PROTOCOL.md` is the reference. `phone_link_vectors.json` exists twice
  (`app/src/test/resources`, `web/tests`): keep both copies identical, and change the app, the
  page and both test suites together.

## Card and signing

- The signature PIN is asked for each signature by default (the card wants VERIFY before every
  signing command); "once per request" is a setting with its trade-off explained on screen.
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
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
node --test web/tests/*.test.js     # CHECK_PYTHON=<python with pyHanko> also validates signed PDFs
```

Release steps: `docs/PLAY_RELEASE.md`. The upload key and `keystore.properties` never go in git.

## Git

- `master` is the app and the page, as released. Experiments live on their own branches in
  separate worktrees: never switch branches in the main checkout.
- Other sessions may be editing at the same time: commit only your own files and hunks.
- Push only when the user asks.
- Licence EUPL-1.2, also for new files.
