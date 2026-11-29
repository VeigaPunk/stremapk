# Stremapk

An unofficial Android port of Stremio Web. Not affiliated with, sponsored by or endorsed by Stremio.
For the official apps, visit [Stremio Downloads](https://www.stremio.com/downloads).

License: [GPL-2.0-only](LICENSE) for the port source; third-party components retain their own licenses (see [NOTICE.md](NOTICE.md)).

**Download:** The signed APK and its corresponding source archive are on the [Releases page](https://github.com/VeigaPunk/stremapk-android/releases). Verify both against the release's `SHA256SUMS.txt`. You can also build and run your own copy.

**Anti-features:** **Tracking** — the unmodified core can report usage by default. **NonFreeNet** — account and library sync use Stremio's hosted service. See [network and privacy](#network-and-privacy) and the [combined-binary licensing record](docs/licensing.md).

## What it is

Stremapk packages a pinned [Stremio Web](https://github.com/Stremio/stremio-web/tree/9f0c1362a2f642edeb95115488811a18470b8fb1) interface inside an Android WebView. You can browse catalogs and your library, select a stream from an addon, and play it with the native Media3 player. An in-process libtorrent4j server handles supported torrents. The project supplies no films, series or subscriptions. See [architecture](docs/architecture.md).

## Build from source

Install Git, Bash, GNU coreutils, tar, gzip, rsync, Python 3.12+, JDK 21, Android SDK platform 36 and Build Tools 35.0.0/36.0.0. Use Node 24.21.0, pnpm 11.8.0, Rust 1.95.0 with `wasm32-unknown-unknown`, wasm-pack 0.15.0 and Binaryen 130. The wrapper downloads Gradle 8.13. The first build also needs the pinned npm, Cargo and Maven dependencies; it does not need private credentials or signing keys.

Extract `Stremapk-0.2.1-source.tar.gz` and run `scripts/build-from-source.sh` inside `Stremapk-0.2.1/` with the SDK configured as below. The script uses the Web and core source trees inside the archive. Alternatively, build the same tag from Git:

```sh
git clone --branch v0.2.1 https://github.com/VeigaPunk/stremapk-android.git
cd stremapk-android
export ANDROID_HOME="$HOME/Android/Sdk"  # or configure android/local.properties
scripts/build-from-source.sh
```

The script verifies the Web and Rust source revisions, applies `web/overlay` to a disposable copy, rebuilds the core WASM and its matching JavaScript, bundles the Web UI, regenerates the notices, then assembles the Android release variant. Edit the overlay, not `web/upstream`. Android-only Gradle tasks do not build the web UI. Without `android/keystore.properties` the local build uses your debug key; to install on a connected device:

```sh
adb install -r android/app/build/outputs/apk/release/app-release.apk
```

For an unsigned verification build, run `scripts/build-from-source.sh -PunsignedRelease=true`. An unsigned APK must be signed to install.

## Network and privacy

Stremio handles sign-in and library sync. Its bundled core can send account-linked navigation, addon and playback events when signed in; notification and experiment events even as a guest; and qualifying seek reports in either mode. There is no telemetry switch. An addon receives the requests you make through it. Torrentio is optional; installing it contacts `torrentio.strem.fun`.

The first torrent request starts peer networking. Participating peers, trackers and DHT nodes can see your IP address and the requested torrent. Pieces can be uploaded while the stream is in use and for about 15 seconds afterward. Use only sources you may access and share. See [network recipients, storage and permissions](docs/fdroid.md#network-behavior-at-the-audited-pin) and **Settings > Help > Privacy and network**.

## English-only interface

The interface and calendar use English. Preferred audio and subtitle languages are separate settings.

## Third-party notices

[NOTICE.md](NOTICE.md) identifies the bundled components and the tools and assets in this source tree. **Settings > Help > Open-source licenses** displays the notices in a local build.

## Trademarks

Stremio is a trademark of its owner. Stremapk uses original project artwork for its identity and names the Stremio service to explain compatibility, not to imply sponsorship. See [branding and attribution](docs/branding.md).
