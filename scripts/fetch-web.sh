#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PIN="9f0c1362a2f642edeb95115488811a18470b8fb1"
SRC="$ROOT/web/upstream"

# On the buildserver, fdroidserver supplies the pinned checkout as an srclib.
# Its .git directory may be stripped. Keep an explicit revision for webpack.
if [[ $# -gt 0 ]]; then
  if [[ $# != 2 || "$2" != "$PIN" || ! -f "$1/pnpm-lock.yaml" ]]; then
    echo "Usage: $0 [srclib-directory $PIN]" >&2
    exit 2
  fi
  mkdir -p "$SRC"
  if [[ -e "$SRC/.git" ]]; then
    echo "Refusing to overwrite a developer checkout with an srclib" >&2
    exit 1
  fi
  cp -a "$1/." "$SRC/"
  # The pinned config shells out to git; a stripped srclib would instead
  # silently use the enclosing Android project's commit in its asset paths.
  python3 - "$SRC/webpack.config.js" "$PIN" <<'PY'
from pathlib import Path
import sys
path = Path(sys.argv[1])
config = path.read_text()
expression = "execSync('git rev-parse HEAD').toString().trim()"
if config.count(expression) != 1:
    raise SystemExit('Review the revision lookup in the new upstream webpack config')
path.write_text(config.replace(expression, repr(sys.argv[2])))
PY
else
  if [[ ! -d "$SRC/.git" ]]; then
    git init -q "$SRC"
    git -C "$SRC" remote add origin https://github.com/Stremio/stremio-web.git
  fi
  if ! git -C "$SRC" cat-file -e "$PIN^{commit}" 2>/dev/null; then
    git -C "$SRC" fetch --depth 1 origin "$PIN"
  fi
  git -C "$SRC" checkout --detach -f "$PIN"
  git -C "$SRC" clean -fdx -e node_modules
fi

if [ -d "$ROOT/web/overlay" ]; then
  while IFS= read -r -d '' file; do
    rel="${file#"$ROOT/web/overlay/"}"
    mkdir -p "$SRC/$(dirname "$rel")"
    cp "$file" "$SRC/$rel"
  done < <(find "$ROOT/web/overlay" -type f -print0)
fi

cd "$SRC"
test "$(pnpm --version)" = "11.8.0"
if [[ "${PNPM_OFFLINE:-0}" == 1 ]]; then
  pnpm install --frozen-lockfile --offline
else
  pnpm install --frozen-lockfile
fi
