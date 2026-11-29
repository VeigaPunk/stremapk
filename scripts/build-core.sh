#!/usr/bin/env bash
# Build unmodified stremio-core-web and replace the four npm runtime payloads.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/scripts/pinned-sources.sh"
export TZ=UTC LC_ALL=C RUSTUP_TOOLCHAIN=1.95.0
[[ $(rustc --version) == 'rustc 1.95.0 '* && $(node --version) == v24.21.0 && $(wasm-pack --version) == 'wasm-pack 0.15.0' && $(wasm-opt --version) == 'wasm-opt version 130' ]] || {
  echo 'Required: Rust 1.95.0 + wasm32-unknown-unknown, Node 24.21.0, wasm-pack 0.15.0, Binaryen 130' >&2; exit 1;
}
input=${STREMIO_CORE_SOURCE:-}
if [[ -z $input && -d $ROOT/sources/stremio-core ]]; then input="$ROOT/sources/stremio-core"; fi
mkdir -p "$ROOT/build/core-cache"
tmp=$(mktemp -d "$ROOT/build/core-cache/.stage.XXXXXXXX"); trap 'rm -rf "$tmp"' EXIT
# Verify the pinned source tree even for a cache hit. The archived payload need
# not be re-downloaded; git objects or the supplied source archive suffice.
source_tar stremio-core "$CORE_PIN" "$CORE_TREE" "$input" > "$tmp/source.tar"
sig=$( { printf '%s\n' "$CORE_PIN"; rustc -Vv; node -v; npm -v; wasm-pack -V; wasm-opt --version; sha256sum < "$0"; } | sha256sum | cut -d' ' -f1)
cache="$ROOT/build/core-cache/$sig"
files=(stremio_core_web.js worker.js bridge.js wasm_build/stremio_core_web_bg.wasm)
if ! (cd "$cache" 2>/dev/null && sha256sum --check --status sources.sha256 && cd stremio-core-web && sha256sum --check --status ../outputs.sha256); then
  src="$tmp/source"; mkdir "$src"; tar -xf "$tmp/source.tar" -C "$src"
  (cd "$src" && find . -type f -print0 | sort -z | xargs -0 sha256sum) > "$tmp/sources.sha256"
  mv "$tmp/sources.sha256" "$src/"
  cd "$src/stremio-core-web"
  export CARGO_TARGET_DIR="$ROOT/build/core-target"
  grep -A1 '^name = "wasm-bindgen"$' ../Cargo.lock | grep -qx 'version = "0.2.121"'
  npm ci --prefer-offline --no-audit --no-fund
  wasm-pack build --no-typescript --no-pack --out-dir wasm_build --release --target web -- --locked
  for pair in wasm_build/stremio_core_web.js src/worker.js src/bridge.js; do
    ./node_modules/.bin/babel "$pair" --config-file ./.babelrc --out-file "${pair##*/}"
  done
  sha256sum "${files[@]}" > ../outputs.sha256
  if [[ -e $cache ]]; then mv -T "$cache" "$tmp/replaced"; fi
  mv -T "$src" "$cache"
fi
# Stable location for the inventory tool; no work-in-progress is published.
ln -s "$cache" "$tmp/current"
if [[ -d $ROOT/build/stremio-core && ! -L $ROOT/build/stremio-core ]]; then mv -T "$ROOT/build/stremio-core" "$tmp/old"; fi
if [[ $(readlink "$ROOT/build/stremio-core" || :) != "$cache" ]]; then mv -Tf "$tmp/current" "$ROOT/build/stremio-core"; fi
cd "$cache/stremio-core-web"
pkg=$(realpath "$ROOT/web/upstream/node_modules/@stremio/stremio-core-web")
[[ $pkg == "$ROOT/web/upstream/node_modules/"* && -f $pkg/package.json ]] || { echo 'Run fetch-web.sh first' >&2; exit 1; }
for f in "${files[@]}"; do
  dest="$pkg/${f##*/}"; cmp -s "$f" "$dest" && continue
  # Do not truncate pnpm's hard links into its content-addressed store.
  install -m644 "$f" "$tmp/payload"; mv -Tf "$tmp/payload" "$dest"
done
sha256sum "$pkg/stremio_core_web_bg.wasm"
