#!/usr/bin/env bash
# Build the pinned Web UI + Android shell without using stale generated assets.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
export LC_ALL=C TZ=UTC RUSTUP_TOOLCHAIN=1.95.0
for arg in "$@"; do
  if [[ $arg == --offline ]]; then export STREMAPK_GRADLE_OFFLINE=1; fi
done
# Fonts are version-controlled inputs, not downloads at build time.
(cd web/overlay/assets/fonts && sha256sum --check "$ROOT/scripts/fonts.sha256")
for weight in Regular Bold; do
  cmp "web/overlay/assets/fonts/JetBrainsMonoNLNerdFontMono-$weight.ttf" \
      "android/app/src/main/res/font/jetbrains_mono_nl_${weight,,}.ttf"
done
scripts/fetch-web.sh
scripts/build-web.sh
scripts/license-inventory.py
exec scripts/build-apk.sh "$@"
