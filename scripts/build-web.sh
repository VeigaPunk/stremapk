#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/web/upstream"
OUT="$ROOT/android/app/src/main/assets/web"

if [ ! -d "$SRC/node_modules" ]; then
  echo "Run scripts/fetch-web.sh first" >&2
  exit 1
fi

cd "$SRC"
pnpm build
rm -rf "$OUT"
mkdir -p "$OUT"
cp -a build/. "$OUT/"

# The APK ships a fixed bundle; source maps, the unregistered Workbox worker,
# and iOS/PWA install art are dead weight.
find "$OUT" -name '*.map' -delete
rm -f "$OUT/service-worker.js" "$OUT/service-worker.js.map"
rm -f "$OUT"/workbox-*.js "$OUT"/workbox-*.js.map
rm -rf "$OUT/screenshots" "$OUT/images/splash"

echo "Web bundle: $OUT ($(du -sh "$OUT" | cut -f1))"
