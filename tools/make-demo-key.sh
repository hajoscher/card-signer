#!/bin/sh
# The demo key (CAN 000000 in the app): public on purpose, in the app and in this repository, so
# anyone can try Card Signer without a card. Its self-signed certificate says it is a demo, and the
# stamp and the demo page repeat it; no validator trusts it. Run once; the files are committed.
#
#   tools/make-demo-key.sh
set -eu
cd "$(dirname "$0")/../app/src/main/assets"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$tmp/key.pem"
openssl pkcs8 -topk8 -nocrypt -in "$tmp/key.pem" -outform DER -out demo_signer.pk8
openssl req -new -x509 -key "$tmp/key.pem" -sha256 -days 3650 -set_serial 0x$(openssl rand -hex 8) \
  -subj "/CN=Card Signer demo key (not a real signature)/O=Card Signer demo" \
  -addext "basicConstraints=critical,CA:FALSE" -addext "keyUsage=critical,digitalSignature,nonRepudiation" \
  -outform DER -out demo_signer.crt
echo "demo_signer.crt SHA-256 (for dev/web/app.js): $(openssl dgst -sha256 -r demo_signer.crt | cut -d' ' -f1)"
