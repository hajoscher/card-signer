# Card Signer

A small Android app that makes the phone the signing device for a computer: hold your ID card
to the phone, type the card number (CAN) and the signature PIN on the phone, and the computer
gets the signatures. The computer needs no card reader and no vendor middleware.

- **The computer:** the page in `web/`, which signs a PDF in Chrome or Edge with nothing to
  install and no server: the PDF stays in the browser. You place the stamp on the page, or in
  the form's own signature field; pdf.js (in `web/vendor/pdfjs`, Apache-2.0) draws the pages.
  Open `web/index.html` as a file, or serve the folder over HTTPS. Or any program that speaks
  the protocol.
- **The link:** the computer shows a QR code; the phone scans it, then they talk over Bluetooth
  Low Energy, encrypted with a key from that code. No internet in between.
- **The app:** NFC, camera, nearby devices. No internet permission, no Google Play services.

The protocol: `docs/PROTOCOL.md`. The card code comes from Pluma.

## Build and test

```sh
./gradlew :app:testDebugUnitTest     # the protocol, against the fixed test values
./gradlew :app:assembleDebug
node --test web/tests/*.test.js     # the page: protocol, QR code, PDF signing
```

`phone_link_vectors.json` (in `app/src/test/resources` and `web/tests`) holds the protocol's
fixed test values: both sides must produce them. With `CHECK_PYTHON` set to a Python that has
pyHanko, the page's tests also validate the signed PDFs.

Pull requests are not accepted for now (no contributor licence agreement yet); issues are
welcome. See `CONTRIBUTING.md`.

Licence: EUPL-1.2.
