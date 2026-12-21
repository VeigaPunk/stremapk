# Building Stremapk

## Tools

Linux with Bash, Git, GNU coreutils and tar, gzip, rsync and Python 3.12+, plus:

- OpenJDK 21 and the Android SDK (platform 36, Build Tools 35.0.0 for the Android Gradle Plugin, 36.0.0 for `aapt`/`apksigner`). The Gradle wrapper selects Gradle 8.13.
- Node 24.21.0 and pnpm 11.8.0.
- Rust 1.95.0 with the `wasm32-unknown-unknown` target (`rustup toolchain install 1.95.0 --profile minimal --target wasm32-unknown-unknown`), wasm-pack 0.15.0 and `wasm-opt` from Binaryen 130. wasm-pack fetches the wasm-bindgen CLI matching the core's `Cargo.lock`.

`fetch-web.sh` and `build-core.sh` check the pnpm, Node, Rust, wasm-pack and Binaryen versions and stop if one differs.

## From a clean clone to an installed APK

The repository is private; clone it with an account that can read it.

```sh
git clone https://github.com/VeigaPunk/stremapk.git
cd stremapk
export ANDROID_HOME="$HOME/Android/Sdk"   # or set sdk.dir in android/local.properties
scripts/build-from-source.sh
```

The APK is `android/app/build/outputs/apk/release/app-release.apk`. Copy it to the phone, open it and allow the install (Android 8.0 or newer).

Signing: with `android/keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) the release is signed with that key. Without it the build uses your local debug key, which cannot install over a copy signed with the release key. `STREMAPK_KEYSTORE_PASSWORD=… scripts/make-keystore.sh` creates a local test key; it never replaces an existing one.

Developers can install with `adb install -r android/app/build/outputs/apk/release/app-release.apk` instead.

## What the build does

1. Checks the two bundled font files against `scripts/fonts.sha256` and their Android copies.
2. `fetch-web.sh` fetches Stremio Web at `9f0c1362a2f642edeb95115488811a18470b8fb1`, verifies its tree, copies `web/overlay/` over it into the disposable `web/upstream/` and installs the locked dependencies.
3. `build-web.sh` runs `build-core.sh`, which builds Stremio core at `9d3dee7f58f5a8931039d220a27c4590769231c8` from source with its Cargo and npm locks and stages the WASM and JavaScript glue. Webpack then builds the web bundle into `android/app/src/main/assets/web/`. The script fails if the bundled WASM differs from the one just built, or if it is the npm prebuilt one.
4. `license-inventory.py` regenerates the license inventories.
5. Gradle builds the release APK.

The first build downloads from GitHub, npm, crates.io, Google Maven and Maven Central. With every cache already filled, `PNPM_OFFLINE=1 npm_config_offline=true CARGO_NET_OFFLINE=true scripts/build-from-source.sh --offline` builds offline. Gradle alone (`./gradlew assemble…`) packages whatever is in `assets/web/`; it does not rebuild the web bundle.

Tests and the debug variant, after the web bundle exists:

```sh
cd android && ./gradlew :app:testDebugUnitTest :app:assembleDebug
```

## Code and resource shrinking

The release build runs R8 and the resource shrinker; the debug build does not, so a missing keep rule shows only in a release APK. Names are not obfuscated. [`proguard-rules.pro`](../android/app/proguard-rules.pro) holds the rules for the JavaScript bridge and libtorrent4j's JNI callbacks and explains each. `scripts/check-shrunk-apk.py [APK]` (needs `readelf`) fails when a class or member that the manifest, JavaScript, JNI or reflection looks up by name is missing from a release APK; it reads the APK and runs nothing. After a dependency change, run it and check on a release build that the web app loads, a torrent, an HLS and a DASH stream play, a subtitle can be picked and a download finishes.

## Unsigned build

`scripts/build-from-source.sh -PunsignedRelease=true` (or `./gradlew -PunsignedRelease=true :app:assembleRelease`) writes `app-release-unsigned.apk` and needs no key. Use it to compare builds: compare unsigned APKs from the same revision and tools.

## License inventories

`scripts/license-inventory.py` (run with `RUSTUP_TOOLCHAIN=1.95.0` after `fetch-web.sh` and `build-web.sh`) rewrites the inventories and `dependency-notices.txt` in `android/app/src/main/assets/licenses/` from the web bundle's source maps, the Gradle release runtime classpath and the core's Cargo graph. The full build runs it. `NOTICE.txt`, `README.txt`, `index.json` and `supplemental-notices.txt` are maintained by hand; review them when a dependency changes.

## Optional source archive

```sh
scripts/make-source-archive.sh HEAD /path/to/empty/dir   # or a release tag, e.g. v0.3.0
```

It writes `Stremapk-<version>-source.tar.gz` from the committed tree (not uncommitted changes), with the pinned Stremio Web and core trees and the checksum-listed dependency sources in [`scripts/source-inputs.tsv`](../scripts/source-inputs.tsv). The archive is byte-for-byte repeatable for one revision. To build from it, extract it and run `scripts/build-from-source.sh` inside. It is not part of the release.

## Release

1. Set `versionName` and `versionCode` in `android/app/build.gradle.kts`, commit and tag `v<version>`.
2. Build with the release key in `android/keystore.properties` (the key that signed 0.1.0) and check it with `apksigner verify --print-certs` and `scripts/check-shrunk-apk.py`.
3. In `dist/`: copy the APK as `Stremapk-<version>.apk` (one APK with all three ABIs) and run `sha256sum Stremapk-<version>.apk > SHA256SUMS.txt`.
4. Create a normal (not pre-release) GitHub release for the tag in the private repository with exactly those two files.

The signing key and its passwords never go into the repository.
