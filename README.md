# Card Signer

A small Android app that makes the phone the signing device for a computer: hold your ID card
to the phone, type the card number (CAN) and the signature PIN on the phone, and the computer
gets the signatures. The computer needs no card reader and no vendor middleware.

- **The computer:** a desktop program that speaks docs/PROTOCOL.md, or later
  a website with Web Bluetooth.
- **The link:** the computer shows a QR code; the phone scans it, then they talk over Bluetooth
  Low Energy, encrypted with a key from that code. No internet in between.
- **The app:** NFC, camera, nearby devices. No internet permission, no Google Play services.

The design and the protocol: `docs/PHONE_SIGNER_SPEC.md` and `mocks/phone-signer.html` in the
ewallet repo (Pluma). The card code comes from Pluma.

## Build and test

```sh
./gradlew :app:testDebugUnitTest     # the protocol, against the protocol's fixed test values
./gradlew :app:assembleDebug
```

`app/src/test/resources/phone_link_vectors.json` is a copy of the reference
`tests/phone_link_vectors.json`: when the protocol changes, change it there and copy it here.

Licence: EUPL-1.2.
