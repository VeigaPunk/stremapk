# Branding

Stremapk uses its own name, icon and artwork, and names Stremio in plain text only where the reader needs to know whose service, account, addon protocol, code or terms are involved. Wherever the app describes itself it says: “An unofficial Android port of Stremio Web. Not affiliated with, sponsored by or endorsed by Stremio.” This is the project's own conservative policy, not a legal opinion or a trademark clearance.

## Rules

- **No Stremio logo, symbol, wordmark, mascot or lookalike** in the launcher icon, splash, in-app marks, avatars, placeholders, favicon or listing art. [Stremio's terms §7.10](https://www.stremio.com/tos) reserve their logos and trademarks; the GPL source grant in §7.11 covers code, not marks.
- **Never call the app “Stremio”**, “Stremio Android” or “Stremio <anything>”, and never “official”. “Stremio” is a registered US trademark ([USPTO 87862892](https://tsdr.uspto.gov/statusview/sn87862892)). “Stremapk” itself is not a cleared trademark.
- **Plain-text compatibility uses are fine**: the unofficial statement, “Stremio account”, sign-in and terms text, addon protocol names, and copyright notices. Do not rename a Stremio account to a “Stremapk account”.

## Where the identity lives

- Masters, exporters and provenance: [`branding/README.md`](../branding/README.md#provenance-and-licence). The launcher, adaptive and monochrome layers, web icons, avatars, placeholders and favicon are generated from them and are project work under the port license; the letter outlines derive from JetBrains Mono Bold.
- `web/overlay/` replaces the upstream identity images and manifest metadata; `web/overlay/src/index.js` bundles only the English dictionary and changes the UI's self-references to Stremapk without changing service or account names.
- Third-party fonts, the subtitle preview image and the player control icons keep their own licenses: see [NOTICE](NOTICE.md).
