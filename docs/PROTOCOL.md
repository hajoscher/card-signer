# The Card Signer protocol, version 1

How a computer gets signatures from an ID card held to a phone running Card Signer. The
computer prepares the document and computes the hashes. The phone reads the card over NFC,
asks the person for the card number (CAN) and the signature PIN, and returns one signature for
each hash. The document never leaves the computer, and the CAN and PIN never leave the phone.

Only the **dev build** speaks it (see `README.md`); the app on Google Play signs PDFs on the
phone instead. The phone can't show what a hash is of, so the person must trust the computer's
program completely: use it only with a program you control.

Two implementations of the computer's side are in this repository: `dev/web/link.js`, for a web
page (WebCrypto and Web Bluetooth), and the phone's side in `app/…/link/`. Both are tested
against the fixed values in `app/src/test/resources/phone_link_vectors.json`.

## Proximity: the QR code

Bluetooth alone doesn't prove the phone is near. A QR code does: only a phone that sees the
screen gets its key.

For each session the computer makes a fresh P-256 key pair (d_c, Q_c) and a random 16-byte
secret S, and shows a QR code holding the text:

```
CARDSIGN1:<base64url without padding (Q_c, 65 bytes uncompressed || S, 16 bytes)>:<computer name, URL-encoded, 1 to 32 characters>
```

The code is valid for 2 minutes and holds nothing about the document or the person. The phone
refuses any code without the `CARDSIGN1:` prefix.

## Finding each other: Bluetooth Low Energy

- **The phone is the peripheral.** It advertises one 128-bit UUID made from the code:
  `U = HKDF-SHA256(ikm = S, salt = "", info = "cardsign adv")[0..16]`, with the version bits set
  as in a UUID v4 (`b[6] = b[6] & 0x0F | 0x40`, `b[8] = b[8] & 0x3F | 0x80`). It is new each
  session, so the phone can't be followed between sessions, and only the computer that showed
  the code knows what to look for. The phone advertises no name.
- **The computer is the central.** It scans for U and connects.
- **The GATT table is the same every session,** so a computer's cached copy of it always fits:
  - service `acfb1872-a94c-42c2-9f76-b3eee2e944ac`
  - `90e1d2f2-7e2b-47e6-96ad-288d317bc360`: computer to phone, write with response. Long
    (prepared) writes are accepted, up to 512 bytes.
  - `07345a7a-6d10-4787-b04a-0edb6f074530`: phone to computer, notify.
- **Framing:** each message is a 2-byte big-endian length, then the message, cut into pieces of
  any size. The phone sends pieces of MTU − 3 bytes.

## The handshake

1. Once the computer turns notifications on, the phone sends its fresh P-256 public key Q_p
   (65 bytes, uncompressed). This is the only message in plain.
2. Both compute Z = ECDH(d, Q_other) and

   ```
   K = HKDF-SHA256(ikm = Z, salt = S, info = "cardsign v1" || Q_c || Q_p), 64 bytes
   k_cp = K[0..32]    computer → phone
   k_pc = K[32..64]   phone → computer
   ```
3. Every later message is AES-256-GCM: the nonce is the message's number in its direction
   (0, 1, 2…) as 12 bytes big-endian, and the associated data is one byte, `c` (computer to
   phone) or `p` (phone to computer). A message that doesn't decrypt ends the session.
4. The computer sends `hello` first. Decrypting it proves the computer holds d_c, so someone
   who only photographed the code can't get past it.

## Messages: JSON, inside the encryption

| # | From | Message |
|---|---|---|
| 1 | computer | `{"op":"hello","v":1,"name":"<computer name>"}` |
| 2 | phone | `{"op":"hello","v":1,"app":"Card Signer 1.0"}` |
| 3 | computer | `{"op":"request","title":"Lease agreement.pdf","pages":4,"from":"<where it comes from>","signatures":2}`, optionally with `"expect_issuer":"<CA name>"` |
| 4 | phone | `{"op":"declined"}`, or once the card is read: `{"op":"certificate","cert":"<base64 DER>"}` |
| 5 | computer | `{"op":"sign","index":0,"sha256":"<base64, 32 bytes>"}` |
| 6 | phone | `{"op":"signature","index":0,"signature":"<base64>","algorithm":"rsassa-pss-sha256"}` |
| … | | 5 and 6 again for each index, up to `signatures − 1` |
| 7 | phone | `{"op":"done"}`, then the link closes |

On failure either side sends `{"op":"error","error":E}`, with E one of `declined`,
`wrong_pin` (with `tries_left`), `pin_locked`, `card_moved`, `wrong_can`, `no_signing_key`,
`card_error`, `timeout` or `bad_message`.

- **One hash at a time:** each signature after the first may cover the ones before it, so the
  computer finishes signature i before it sends hash i+1. The phone waits up to 60 s for it.
- **The computer waits** 30 s for each `hello`, 5 minutes for the certificate (the person is
  typing), and 60 s for each signature.
- **The phone refuses** an index other than the next one, more hashes than the request
  announced (at most 20), and a hash that isn't 32 bytes.
- **The signature** is RSASSA-PSS with SHA-256 and MGF1-SHA-256 over the given hash. The salt
  length is the card's choice: the computer measures it by verifying the signature.

## What this protects against

| Who | Can they… | |
|---|---|---|
| Someone in Bluetooth range | read or change the messages? | No: they are encrypted and authenticated |
| Someone who photographed the QR code | talk to the phone as the computer? | No: they lack d_c |
| | talk to the computer as the phone? | Yes, but they only learn the document's name, and can only send signatures made with their own card |
| A computer that lies (malware) | have the person sign another document? | Yes, as with a card reader. The phone shows the name and page count, and signs exactly the number of signatures shown |
| The phone app | read the document? | No, only the hashes |
| The phone app | send anything elsewhere? | No: it has no internet permission |
