#!/usr/bin/env bash
# Optional local test key. Never replace an existing signing identity.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT/android"
: "${STREMAPK_KEYSTORE_PASSWORD:?Set the password for this local test keystore}"
umask 077
mkdir -p build
tmp=$(mktemp -d build/test-signing.XXXXXXXX); trap 'rm -rf "$tmp"' EXIT
ks=stremapk-test.jks
# java.util.Properties reads Latin-1 with Java escapes; encode the password
# correctly even if it contains spaces, backslashes or non-ASCII characters.
python3 - "$tmp/keystore.properties" <<'PY'
import os, sys
from pathlib import Path
s = os.environ['STREMAPK_KEYSTORE_PASSWORD'].encode('utf-16-be'); pw = ''.join('\\u'+s[i:i+2].hex() for i in range(0,len(s),2))
Path(sys.argv[1]).write_text(f'storeFile=stremapk-test.jks\nstorePassword={pw}\nkeyAlias=stremapk\nkeyPassword={pw}\n', encoding='ascii')
PY
if [[ -e keystore.properties ]] && ! cmp -s keystore.properties "$tmp/keystore.properties"; then
  echo 'Refusing to replace an existing keystore.properties' >&2; exit 1
fi
if [[ ! -f $ks ]]; then
  [[ ! -e keystore.properties ]] || { echo 'Configured keystore is missing' >&2; exit 1; }
  keytool -genkeypair -keystore "$tmp/$ks" -alias stremapk -keyalg RSA -keysize 4096 -validity 10000 \
    -storepass:env STREMAPK_KEYSTORE_PASSWORD -keypass:env STREMAPK_KEYSTORE_PASSWORD -dname 'CN=Stremapk Test'
  ln "$tmp/$ks" "$ks"
fi
keytool -list -keystore "$ks" -alias stremapk -storepass:env STREMAPK_KEYSTORE_PASSWORD >/dev/null
# A killed run after publishing the key can finish the properties on its next run.
[[ -f keystore.properties ]] || ln "$tmp/keystore.properties" keystore.properties
echo 'Local test signing key ready. Keep it and keystore.properties private.'
