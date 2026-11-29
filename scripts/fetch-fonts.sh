#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VERSION="3.5.1"
URL="https://github.com/ryanoasis/nerd-fonts/releases/download/v${VERSION}/JetBrainsMono.zip"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

curl -fsSL "$URL" -o "$TMP/JetBrainsMono.zip"
mkdir -p "$ROOT/web/overlay/assets/fonts" "$ROOT/android/app/src/main/res/font"
unzip -q -j "$TMP/JetBrainsMono.zip" 'JetBrainsMonoNLNerdFontMono-Regular.ttf' -d "$ROOT/web/overlay/assets/fonts"
unzip -q -j "$TMP/JetBrainsMono.zip" 'JetBrainsMonoNLNerdFontMono-Bold.ttf' -d "$ROOT/web/overlay/assets/fonts"
cp "$ROOT/web/overlay/assets/fonts/JetBrainsMonoNLNerdFontMono-Regular.ttf" \
   "$ROOT/android/app/src/main/res/font/jetbrains_mono_nl_regular.ttf"
cp "$ROOT/web/overlay/assets/fonts/JetBrainsMonoNLNerdFontMono-Bold.ttf" \
   "$ROOT/android/app/src/main/res/font/jetbrains_mono_nl_bold.ttf"
echo "Fonts: $ROOT/web/overlay/assets/fonts and android/app/src/main/res/font"
