#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/scripts/pinned-sources.sh"
SRC="$ROOT/web/upstream"
OUT="$ROOT/android/app/src/main/assets/web"
export TZ=UTC LC_ALL=C
[[ -d $SRC/node_modules ]] || { echo 'Run scripts/fetch-web.sh first' >&2; exit 1; }
"$ROOT/scripts/sync-overlay.sh" "${STREMIO_WEB_SOURCE:-}"
"$ROOT/scripts/build-core.sh"
cd "$SRC"
env -u SENTRY_DSN -u VERSION -u COMMIT_HASH -u DEBUG -u SERVICE_WORKER_DISABLED pnpm build
mkdir -p "${OUT%/*}"
tmp=$(mktemp -d "$ROOT/build/web-stage.XXXXXXXX"); trap 'rm -rf "$tmp"' EXIT
# The app serves the two JetBrains Mono faces from res/font (WebAssetPathHandler), not twice.
rsync -r --exclude='*.map' --exclude='/service-worker.js' --exclude='/workbox-*.js' \
  --exclude='/screenshots' --exclude='/images/splash' --exclude='/.well-known' \
  --exclude='/fonts/JetBrainsMonoNLNerdFontMono-*.ttf' build/ "$tmp/web/"
wasm="$tmp/web/$WEB_PIN/binaries/stremio_core_web_bg.wasm"
cmp "$ROOT/build/stremio-core/stremio-core-web/wasm_build/stremio_core_web_bg.wasm" "$wasm"
if [[ $(sha256sum < "$wasm" | cut -d' ' -f1) == 0d192140daf830390af1e1019cf7c6d9e6f20e14a1340ac5692d79ef0359a992 ]]; then
  echo 'Refusing to package the npm prebuilt core' >&2; exit 1
fi
if [[ ! -d $OUT ]] || ! diff -qr "$tmp/web" "$OUT" >/dev/null; then
  if [[ -e $OUT ]]; then mv -T "$OUT" "$tmp/old"; fi
  mv -T "$tmp/web" "$OUT"
fi
echo "Web bundle: $OUT ($(du -sh "$OUT" | cut -f1))"
