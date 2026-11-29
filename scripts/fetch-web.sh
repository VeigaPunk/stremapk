#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PIN="9f0c1362a2f642edeb95115488811a18470b8fb1"
SRC="$ROOT/web/upstream"

if [ ! -d "$SRC/.git" ]; then
  git clone https://github.com/Stremio/stremio-web.git "$SRC"
fi

git -C "$SRC" fetch origin "$PIN" --depth 1 2>/dev/null || git -C "$SRC" fetch origin
git -C "$SRC" checkout -f "$PIN"
git -C "$SRC" clean -fdx -e node_modules

if [ -d "$ROOT/web/overlay" ]; then
  while IFS= read -r -d '' file; do
    rel="${file#"$ROOT/web/overlay/"}"
    mkdir -p "$SRC/$(dirname "$rel")"
    cp "$file" "$SRC/$rel"
  done < <(find "$ROOT/web/overlay" -type f -print0)
fi

cd "$SRC"
pnpm install --frozen-lockfile
