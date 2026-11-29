# Stremapk branding

Original marks for Stremapk. They are not Stremio's marks and are not derived
from them.

## The mark: `s▌`

A bold lowercase `s` followed by a block cursor in the accent colour: the first
letter of the name typed at a prompt, cursor waiting. The lockup is the whole
name typed, `stremapk▌`. The app icon is the mark on an OLED-black tile.

Why this concept (see `concepts/`, rendered and compared under circle,
squircle and rounded-square masks at 48–512 px on black, white and a mid-tone
photo background):

| Concept | Verdict |
|---|---|
| `1-prompt` `>_` | Best small-size read, but it is the generic terminal-app glyph and collides with Termux on the same home screen. Rejected. |
| `1b-prompt-block` `>▌` | Reads as a skip-to-next media button. Rejected. |
| `2-pieces` torrent piece map | Reads as a generic app grid at 48 px; the empty cells go muddy. Rejected. |
| `3-bracket` `[▌]` | Clean, but at 48 px the brackets thin out and it reads as a stop button. Its idea lives on in the empty-state art. |
| `4-seek` progress bar + playhead | Too thin at 48 px; a generic slider. Rejected. |
| **`5-monogram` `s▌`** | **Chosen.** Two shapes, high contrast, legible at 48 px and as a 16 px favicon, safe under every mask, and it says the name instead of borrowing a play symbol. The terminal idiom (JetBrains Mono, block cursor) is the app's own UI language. |

### Distance from the Stremio mark

Stremio's mark is a rotated square with a purple-to-blue gradient and a white
play triangle, with a wide-tracked lowercase sans logotype. Stremapk's mark has
no diamond, no triangle or play symbol, no gradient, and no container shape: it
is a letterform and an upright rectangle in flat colour. The wordmark is set in
a monospaced face at its default spacing. Nothing in `web/upstream/assets` was
used as source material.

## Colours

| Role | Value |
|---|---|
| Surface (tile, adaptive background) | `#000000` |
| Letterforms | cold white `#E7EFF9` |
| Cursor (the only accent) | `#7B5BF5` (rgb 123, 91, 245) |
| Monochrome / themed icon | single opaque colour; the system tints it |

No gradients, glow, gloss or shadows. On light surfaces, use the black tile
(`icon.svg`), not the bare mark.

## Clear space and minimum size

Let **c** be the cursor width (half a monospace cell). Keep at least **c** of
empty space on every side of the mark and of the lockup; nothing else may
enter it. Minimum sizes: mark 16 px tall, lockup 12 px cap height. Below
48 px the favicon uses a tighter tile (mark 80 % of the tile) so the `s` stays
open.

On the adaptive-icon canvas (108 × 108) the mark's box is 47.56 × 42.86,
centred, half-diagonal 32.0, inside the 66-unit safe circle.

## Files

| File | Use |
|---|---|
| `mark.svg` | Mark only, transparent, tight box. Master for every web raster. |
| `icon.svg` | Square app icon, mark on black, 108-unit adaptive geometry. |
| `wordmark.svg` | `stremapk` in JetBrains Mono Bold, outlined. |
| `lockup.svg` | `stremapk▌`, the sign-in lockup. |
| `art/*.svg` | Empty state, guest/user avatars, library and calendar placeholders. |
| `concepts/*.svg` | The explored concepts, kept for the record. |
| `outline.py` | Generates `mark.svg`, `icon.svg`, `wordmark.svg`, `lockup.svg` and the Android layers `ic_launcher_foreground.xml` / `ic_launcher_monochrome.xml` from the font (needs fontTools). |
| `export.sh` | Regenerates every raster from the SVG masters (needs rsvg-convert, ImageMagick 7, pngquant, oxipng). |

Raster outputs, all with the same names and pixel sizes as the upstream files
they shadow through `web/overlay`:

- `web/overlay/assets/images/`: `stremio_symbol.png` (256², nav bar),
  `logo.png` (670 × 195, sign-in lockup), `icon.png`, `icon_512x512.png`,
  `icon_196x196.png` (rounded tile), `maskable_icon*.png` (full bleed, mark in
  the W3C 80 % safe circle), `monochrome_icon_512x512.png`, `empty.png`,
  `anonymous.png`, `default_avatar.png`, `library_placeholder.png`,
  `calendar_placeholder.png`.
- `web/overlay/assets/favicons/favicon.ico` (16–256 px).
- `fastlane/metadata/android/en-US/images/icon.png` (512², store listing).

The avatars are opaque black squares because the web UI paints the avatar
circle cold white underneath; a transparent avatar would vanish. The upstream
placeholders carried a mascot and third-party film posters; these replacements
contain neither.

`web/overlay/manifest.json` replaces the upstream web manifest: name and short
name `Stremapk`, black theme and background, these icons, upstream
screenshots dropped (the APK build deletes them) and the dangling
`favicons/icon_256x256.ico` reference replaced with `favicons/favicon.ico`.

Regenerate:

```sh
python3 branding/outline.py   # only after changing the mark geometry
branding/export.sh
```

## Provenance and licence

Original work created for this project, licensed with the project (see
`LICENSE` at the repository root). The letterforms are outlines of
JetBrains Mono Bold (SIL Open Font License 1.1, see
`docs/licenses/JetBrainsMono-OFL.txt`); the OFL governs the font software, and
using its glyphs in artwork is permitted.
