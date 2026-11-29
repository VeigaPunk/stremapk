# Third-party notices

This application combines components under different free-software licenses.
The bundled Stremio Web UI subjects the combined application to GPL-2.0 (see
`LICENSE`). **Owner-only testing; not for public distribution.** Compatibility
with the bundled Apache-2.0 components has not been established. Do not send
APKs to external testers or publish binaries until the [release gate](docs/licensing.md) is resolved.

| Component | Version / pin | License | Use |
|---|---|---|---|
| `Stremio/stremio-web` | `9f0c1362a2f642edeb95115488811a18470b8fb1` | GPL-2.0 | Bundled UI, auth, addon and core-bridge code |
| `Stremio/stremio-core` (via `@stremio/stremio-core-web`) | 0.67.3 | MIT | Core logic and addon protocol |
| `@stremio/stremio-video` | 0.1.1 | MIT per the [published package declaration](https://registry.npmjs.org/@stremio%2fstremio-video/0.1.1) | Upstream dependency; this app's player route launches the native player |
| `org.libtorrent4j:libtorrent4j` | 2.1.0-35 | MIT (wrapper), libtorrent BSD-3-Clause | Torrent engine |
| `androidx.media3` | 1.8.0 | Apache-2.0 | Native playback |
| JetBrains Mono Nerd Font Mono NL | Nerd Fonts v3.5.1 | SIL OFL 1.1 | UI typeface |
| Torrentio | runtime manifest install | third-party | Optional addon, fetched from `torrentio.strem.fun` at runtime |

See the [JetBrains Mono license text](docs/licenses/JetBrainsMono-OFL.txt) accompanying the font resources.

`stremio-native/stremio-android` and `perpetus/stremio-android` were inspected only
for architectural reference. No source code from those repositories is used; both
lack a license file.
