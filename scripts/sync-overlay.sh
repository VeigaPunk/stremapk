#!/usr/bin/env bash
# Refresh only the disposable Web source, preserving dependency and build caches.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/scripts/pinned-sources.sh"
export TZ=UTC LC_ALL=C
SRC="$ROOT/web/upstream"
input=${1:-}
if [[ -z $input && -d $ROOT/sources/stremio-web ]]; then input="$ROOT/sources/stremio-web"; fi
if [[ -z $input && -e $SRC/.git ]] && git -C "$SRC" cat-file -e "$WEB_PIN^{commit}" 2>/dev/null; then input=$SRC; fi
mkdir -p "$ROOT/build" "$SRC"
tmp=$(mktemp -d "$ROOT/build/web-source.XXXXXXXX"); trap 'rm -rf "$tmp"' EXIT
source_tar stremio-web "$WEB_PIN" "$WEB_TREE" "$input" | tar -x -C "$tmp"
cp -a "$ROOT/web/overlay/." "$tmp/"
# The archive and F-Droid srclib need no .git; never embed an enclosing repo's SHA.
python3 - "$tmp/webpack.config.js" "$WEB_PIN" <<'PY'
from pathlib import Path
import sys
p = Path(sys.argv[1]); text = p.read_text(); lookup = "execSync('git rev-parse HEAD').toString().trim()"
if text.count(lookup) != 1: raise SystemExit('Review webpack revision lookup at the new pin')
p.write_text(text.replace(lookup, repr(sys.argv[2])))
PY
# Source is independently revalidated each run. rsync renames individual files;
# do not remove the install/cache or recopy identical files merely for mtimes.
rsync -rcpl --delete --exclude='/.git' --exclude='/node_modules' --exclude='/build' "$tmp/" "$SRC/"
