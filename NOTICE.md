# Third-party notices

This application combines components under different free-software licenses.
The combined application is distributed under GPL-2.0 (see `LICENSE`).

| Component | Version / pin | License | Use |
|---|---|---|---|
| `Stremio/stremio-web` | `9f0c1362a2f642edeb95115488811a18470b8fb1` | GPL-2.0 | Bundled UI, auth, addon and core-bridge code |
| `Stremio/stremio-core` (via `@stremio/stremio-core-web`) | 0.67.3 | MIT | Core logic and addon protocol |
| `@stremio/stremio-video` | 0.1.1 | see upstream | Replaced at runtime by the native player; not used for playback |
| `org.libtorrent4j:libtorrent4j` | 2.1.0-35 | MIT (wrapper), libtorrent BSD-3-Clause | Torrent engine |
| `androidx.media3` | 1.8.0 | Apache-2.0 | Native playback |
| JetBrains Mono Nerd Font Mono NL | Nerd Fonts v3.5.1 | SIL OFL 1.1 | UI typeface |
| Torrentio | runtime manifest install | third-party | Optional addon, fetched from `torrentio.strem.fun` at runtime |

`stremio-native/stremio-android` and `perpetus/stremio-android` were inspected only
for architectural reference. No source code from those repositories is used; both
lack a license file.
