#!/usr/bin/env bash
# Copy web/overlay over an existing web/upstream checkout without re-fetching.
# For fast iteration; scripts/fetch-web.sh remains the clean, pinned path.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/web/upstream"
[ -d "$SRC/.git" ] || { echo "Run scripts/fetch-web.sh first" >&2; exit 1; }
git -C "$SRC" checkout -q -f HEAD
git -C "$SRC" clean -qfd -e node_modules -e build
cp -a "$ROOT/web/overlay/." "$SRC/"
