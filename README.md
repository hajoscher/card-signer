# Card Signer

A small Android app that signs PDFs with your ID card on the phone: open a PDF with it, look
through every page, place the stamp, type the card number (CAN) and the signature PIN, and hold
the card to the phone. The signed copy goes to Downloads. No card reader, no vendor middleware,
nothing on a computer.

- **What you see is what you sign:** the phone signs only the file it shows. PDFs that could
  look different elsewhere (scripts, optional content, XFA, attachments, hidden annotations,
  unsigned changes after a signature) are refused. Every page must be seen before signing.
- **The signature:** PAdES Baseline B, RSASSA-PSS with SHA-256 by the card; PDFBox for the PDF,
  Bouncy Castle for the CMS. No timestamp (that would need the internet).
- **The app:** NFC is its only permission. No internet permission, no Google Play services.
- **From a computer:** the file travels with what the systems already have (Quick Share,
  email, Drive) and back the same way.

The card code comes from Pluma.

## Which cards

Tested with Maltese residence cards. Maltese ID cards follow the same layout (the tender's sample
code) but haven't been tested yet. Other ID cards may work if they have what the app uses:

- PACE with the card access number (CAN), over NFC;
- a PKCS#15 application at `3F00/5015`, with the signing key and its PIN found through the ODF,
  and the signing certificate in `1FFF/5401`;
- an RSA key that signs a SHA-256 hash with RSASSA-PSS (`MSE:SET` algorithm `EC`, then
  `PSO:COMPUTE DIGITAL SIGNATURE`).

Which other cards fit isn't known. If you try one, an issue saying which card and what happened is
welcome; never include the CAN, a PIN or the certificate.

## For a website

Nothing to add: offer the PDF for download and take the signed copy as an upload. On the phone,
the person opens the download with Card Signer, signs, and uploads "… (signed).pdf" from
Downloads. To start from a computer, show a QR code of your page's address: the phone's camera
opens it in the browser, and the same steps follow. Card Signer never talks to your server.

## Two builds

| Flavor | What | Application ID |
|---|---|---|
| `play` | The app above: what Google Play gets | `io.github.hajoscher.cardsigner` |
| `dev` | Adds signing for a computer: the phone scans the computer's QR code and sends signatures of the hashes it gets over Bluetooth LE (`docs/PROTOCOL.md`, the page `dev/web/computer.html`, opened as a file). Camera and Bluetooth permissions. | `…cardsigner.dev` |

The dev build is for tests with a computer program you trust. It never goes to Play: the phone
can't show what a hash is of, so any web page could have the card sign a document the person
never saw.

## Build and test

```sh
./gradlew :app:testPlayDebugUnitTest :app:testDevDebugUnitTest
./gradlew :app:assemblePlayDebug      # or assembleDevDebug
node --test dev/web/tests/*.test.js   # computer.html: protocol, QR code, PDF signing
```

`phone_link_vectors.json` (in `app/src/test/resources` and `dev/web/tests`) holds the protocol's
fixed test values: both sides must produce them. With `CHECK_PYTHON` set to a Python that has
pyHanko, the page's tests also validate the signed PDFs.

Pull requests are not accepted for now (no contributor licence agreement yet); issues are
welcome. See `CONTRIBUTING.md`.

Licence: EUPL-1.2. The libraries and fonts the app contains, with their licences, are in
`app/licences.json` and the texts in `app/src/main/assets/licenses`; the app shows them in
Settings › Source code and licences. The build fails if a library has no entry there. The LGPL
libraries' sources (JMRTD, SCUBA, cert-cvc) are attached to each GitHub release
(`tools/lgpl-sources.sh`).
