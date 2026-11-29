#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VERSION="3.5.1"
URL="https://github.com/ryanoasis/nerd-fonts/releases/download/v${VERSION}/JetBrainsMono.zip"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

curl -fsSL "$URL" -o "$TMP/JetBrainsMono.zip"
unzip -q -j "$TMP/JetBrainsMono.zip" 'JetBrainsMonoNLNerdFontMono-Regular.ttf' \
    'JetBrainsMonoNLNerdFontMono-Bold.ttf' -d "$TMP"
(cd "$TMP" && sha256sum --check "$ROOT/scripts/fonts.sha256")
mkdir -p "$ROOT/web/overlay/assets/fonts" "$ROOT/android/app/src/main/res/font"
for weight in Regular Bold; do
  face="JetBrainsMonoNLNerdFontMono-$weight.ttf"
  cp "$TMP/$face" "$ROOT/web/overlay/assets/fonts/$face"
  cp "$TMP/$face" "$ROOT/android/app/src/main/res/font/jetbrains_mono_nl_${weight,,}.ttf"
done
echo "Fonts: $ROOT/web/overlay/assets/fonts and android/app/src/main/res/font"
