#!/usr/bin/env bash
# Regenerate every Stremapk brand raster from the SVG masters in branding/.
# Needs rsvg-convert (librsvg), magick (ImageMagick 7), pngquant and oxipng.
# Vector masters come from branding/outline.py; run that first after changing
# the mark geometry.
set -euo pipefail
BRAND="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(dirname "$BRAND")"
IMG="$ROOT/web/overlay/assets/images"
FAV="$ROOT/web/overlay/assets/favicons"
STORE="$ROOT/fastlane/metadata/android/en-US/images"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$IMG" "$FAV" "$STORE"

BLACK='#000000'

# mark_on SIZE RATIO BG OUT: the mark, RATIO x SIZE wide, centred on a SIZE
# square filled with BG ("none" for transparent).
mark_on() {
  local size=$1 ratio=$2 bg=$3 out=$4 w
  w=$(awk -v s="$size" -v r="$ratio" 'BEGIN { printf "%d", s * r + 0.5 }')
  rsvg-convert -w "$w" "$BRAND/mark.svg" -o "$TMP/mark.png"
  magick "$TMP/mark.png" -background "$bg" -gravity center -extent "${size}x${size}" "$out"
}

# tile SIZE RATIO RADIUS OUT: black rounded-square tile, transparent corners.
tile() {
  local size=$1 ratio=$2 radius=$3 out=$4 r
  r=$(awk -v s="$size" -v k="$radius" 'BEGIN { printf "%.2f", s * k }')
  mark_on "$size" "$ratio" "$BLACK" "$TMP/tile.png"
  magick "$TMP/tile.png" \
    \( -size "${size}x${size}" xc:black -fill white \
       -draw "roundrectangle 0,0,$((size - 1)),$((size - 1)),$r,$r" \) \
    -alpha off -compose CopyOpacity -composite "$out"
}

# Launcher view: the mark spans 47.56 of the 72 visible adaptive units.
LAUNCHER=0.66
# Full-bleed maskable art: mark spans 47.56 of 84 units, inside the W3C 80% safe circle.
MASKABLE=0.566

# Nav-bar symbol (shown ~40 px on black) and the sign-in lockup.
mark_on 256 0.906 none "$IMG/stremio_symbol.png"
rsvg-convert -w 640 "$BRAND/lockup.svg" -o "$TMP/lockup.png"
magick "$TMP/lockup.png" -background none -gravity center -extent 670x195 "$IMG/logo.png"

# Web app icons.
tile 512 "$LAUNCHER" 0.2 "$IMG/icon.png"
tile 512 "$LAUNCHER" 0.2 "$IMG/icon_512x512.png"
tile 196 "$LAUNCHER" 0.2 "$IMG/icon_196x196.png"
mark_on 512 "$MASKABLE" "$BLACK" "$IMG/maskable_icon.png"
mark_on 512 "$MASKABLE" "$BLACK" "$IMG/maskable_icon_512x512.png"
mark_on 196 "$MASKABLE" "$BLACK" "$IMG/maskable_icon_196x196.png"
mark_on 512 "$MASKABLE" none "$TMP/mono.png"
magick "$TMP/mono.png" -fill white -colorize 100 "$IMG/monochrome_icon_512x512.png"

# Empty states, avatars and placeholders.
for art in empty:300:300 anonymous:792:792 default_avatar:1398:1398 \
           library_placeholder:500:286 calendar_placeholder:500:286; do
  IFS=: read -r name w h <<<"$art"
  rsvg-convert -w "$w" -h "$h" "$BRAND/art/$name.svg" -o "$IMG/$name.png"
done

# Store listing icon (F-Droid / fastlane).
tile 512 "$LAUNCHER" 0.2 "$STORE/icon.png"

# Favicon: small sizes get a larger mark and tighter corners to stay legible.
ico=()
for s in 16 32 48 64 128 256; do
  if [ "$s" -le 32 ]; then tile "$s" 0.8 0.15 "$TMP/fav$s.png"
  else tile "$s" "$LAUNCHER" 0.2 "$TMP/fav$s.png"; fi
  ico+=("$TMP/fav$s.png")
done
magick "${ico[@]}" "$FAV/favicon.ico"

pngs=("$IMG"/*.png "$STORE/icon.png")
pngquant --quality 85-100 --speed 1 --strip --force --ext .png -- "${pngs[@]}"
oxipng -q -o max --strip safe -- "${pngs[@]}"

for f in "${pngs[@]}" "$FAV/favicon.ico"; do
  printf '%s\t%s\n' "${f#"$ROOT/"}" "$(magick identify -format '%wx%h ' "$f")"
done
