# Licensing

This is an engineering record, not legal advice.

## The port

Stremapk's source is **GPL-2.0-only** ([LICENSE](../LICENSE)). It modifies Stremio Web, which its authors release under the GPL, version 2: the [pinned README](https://github.com/Stremio/stremio-web/blob/9f0c1362a2f642edeb95115488811a18470b8fb1/README.md#-license) and [LICENSE.md](https://github.com/Stremio/stremio-web/blob/9f0c1362a2f642edeb95115488811a18470b8fb1/LICENSE.md) name version 2 and grant no "or any later version" option, so the port cannot move to GPLv3. Modified upstream files keep their notices and carry a dated change notice.

## Third-party components

| Component | License | Text |
|---|---|---|
| Stremio core (`stremio-core-web` 0.67.3, built from source) and its Rust crates | MIT, plus each crate's license | `wasm-inventory.txt`, `dependency-notices.txt` |
| Stremio Web's npm dependencies | Mostly MIT; `react-aria`, `react-stately` and `filter-invalid-dom-props` are Apache-2.0 | `web-inventory.txt`, `dependency-notices.txt` |
| AndroidX, Jetpack Compose, Media3 1.8.0, Kotlin, coroutines | Apache-2.0 | `Apache-2.0.txt`, `gradle-inventory.txt` |
| libtorrent4j 2.1.0-39 with libtorrent, Boost, OpenSSL 3.5.5 and others | MIT, BSD, BSL-1.0, Apache-2.0 (OpenSSL 3), MPL-2.0 (libdatachannel, libjuice) | `libtorrent4j-MIT.txt`, `libtorrent-BSD-3.txt`, `supplemental-notices.txt` |
| JetBrains Mono Nerd Font, Plus Jakarta Sans, Twemoji flags, Roboto; Big Buck Bunny subtitle preview | OFL-1.1 with the Nerd Fonts glyph licenses, MIT and CC BY 4.0 (flags), Roboto's embedded notice; CC BY 3.0 (preview) | `JetBrainsMono-OFL.txt`, `supplemental-notices.txt` |
| Player control icons adapted from Material Design Icons | Apache-2.0 | `NOTICE.txt` |

All texts are in [`android/app/src/main/assets/licenses/`](../android/app/src/main/assets/licenses/), ship inside the APK and are readable in Settings > Help. [NOTICE](NOTICE.md) lists the credits and pinned sources. `scripts/license-inventory.py` regenerates the inventories ([building](building.md#license-inventories)).

## Open question: GPL-2.0-only with Apache-2.0

The FSF considers Apache-2.0 [not compatible with GPL version 2](https://www.gnu.org/licenses/license-list.html#apache2), and the [Apache Software Foundation agrees](https://www.apache.org/licenses/GPL-compatibility.html). The APK combines GPL-2.0-only code with Apache-2.0 code on both sides: the Android libraries and OpenSSL in the native part, and Apache-2.0 npm packages inside the web bundle. [GPLv2 §2](../LICENSE) asks for the combined work to be licensed as a whole under the GPL, and its system-library exception does not cover libraries shipped inside the APK. No linking exception from Stremio Web's copyright holders exists. This is **unresolved**: resolving it would take such an exception, or replacing the Apache-2.0 parts.

## Distribution

Builds are private. The APK is attached to a release in the private repository [VeigaPunk/stremapk](https://github.com/VeigaPunk/stremapk/releases) for the owner's own devices and is not distributed to anyone else. The GPL lets anyone run and modify the program; its source obligations apply when copies are distributed ([FSF FAQ](https://www.gnu.org/licenses/gpl-faq.html#GPLRequireSourcePostedPublic)). If builds are ever given to others, offer the matching source with them: `scripts/make-source-archive.sh` packages the project, the pinned Stremio Web and core trees and the dependency sources ([building](building.md#optional-source-archive)).
