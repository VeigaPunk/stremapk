#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
KS="$ROOT/android/stremapk-test.jks"
PROPS="$ROOT/android/keystore.properties"
if [ -f "$KS" ]; then
  echo "Keystore already exists: $KS"
  exit 0
fi
PASS="${STREMAPK_KEYSTORE_PASSWORD:-stremapk-test}"
keytool -genkeypair -v -keystore "$KS" -alias stremapk \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass "$PASS" -keypass "$PASS" \
  -dname "CN=Stremapk Test, O=Stremapk, C=BR"
cat > "$PROPS" <<EOF
storeFile=stremapk-test.jks
storePassword=$PASS
keyAlias=stremapk
keyPassword=$PASS
EOF
echo "Created $KS and $PROPS (both gitignored)."
