#!/bin/sh
# Makes the upload key for Google Play (Play App Signing holds the real app signing key) and
# writes keystore.properties for the release build. Run it once, yourself: it asks for the
# passwords, and they stay on this computer. Back up the .jks file and the password somewhere
# safe outside this folder: without them you can't upload updates (Google can reset an upload
# key, but it takes days).
#
#   tools/make-upload-key.sh [path/to/upload.jks]
set -eu
cd "$(dirname "$0")/.."
store=${1:-$HOME/.android-keys/card-signer-upload.jks}
[ -e "$store" ] && { echo "$store exists already: not overwritten." >&2; exit 1; }
[ -e keystore.properties ] && { echo "keystore.properties exists already: not overwritten." >&2; exit 1; }
mkdir -p "$(dirname "$store")"
chmod 700 "$(dirname "$store")"
printf 'Name for the certificate (e.g. your name): '
read -r cn
printf 'Password for the upload key (at least 6 characters, not shown): '
stty -echo; read -r pass; stty echo; echo
printf 'Again: '
stty -echo; read -r again; stty echo; echo
[ "$pass" = "$again" ] || { echo "The two don't match." >&2; exit 1; }
# PKCS12: one password for store and key.
PASS="$pass" keytool -genkeypair -v -storetype PKCS12 -keystore "$store" -alias upload \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=$cn" \
  -storepass:env PASS -keypass:env PASS
umask 077
cat > keystore.properties <<PROPS
storeFile=$store
storePassword=$pass
keyAlias=upload
keyPassword=$pass
PROPS
echo "Made $store and keystore.properties (not in git). Build: ./gradlew :app:bundleRelease"
