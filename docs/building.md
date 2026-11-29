# Building Stremapk

## Start with a release or a clean clone

While signed in as the repository owner, download `Stremapk-0.2.1-source.tar.gz` and `SHA256SUMS.txt` from the same [release](https://github.com/VeigaPunk/stremapk/releases/latest). Verify the source archive's checksum before extracting:

```sh
sha256sum --ignore-missing -c SHA256SUMS.txt
tar -xzf Stremapk-0.2.1-source.tar.gz
cd Stremapk-0.2.1
```

Alternatively, clone the private release tag using an authenticated Git client: `git clone --branch v0.2.1 https://github.com/VeigaPunk/stremapk.git && cd stremapk`.

Use a Linux/Unix build environment with Bash, Git, GNU coreutils/tar, gzip, rsync, Python 3.12+, OpenJDK 21 and Android SDK platform 36 and Build Tools 35.0.0/36.0.0. Put Node 24.21.0, npm (tested: 11.19.0), pnpm 11.8.0, wasm-pack 0.15.0 and `wasm-opt` (Binaryen 130) on `PATH`. Install Rust 1.95.0 including `wasm32-unknown-unknown` (e.g. `rustup toolchain install 1.95.0 --profile minimal --target wasm32-unknown-unknown`). The locked wasm-bindgen crate/CLI is 0.2.121; wasm-pack can acquire the matching CLI. The Gradle wrapper selects 8.13. Upstream core CI used wasm-pack 0.14.0; this project uses 0.15.0.

```sh
export ANDROID_HOME="$HOME/Android/Sdk"  # or set sdk.dir in android/local.properties
scripts/build-from-source.sh
adb install -r android/app/build/outputs/apk/release/app-release.apk
```

This builds the release variant. Without `android/keystore.properties` it uses your local debug key for installation. It cannot update a copy signed by another key. Do not publish a debug-key build as a project release. `scripts/make-keystore.sh` is optional for local testing: it requires `STREMAPK_KEYSTORE_PASSWORD` in the environment, creates a restricted local **test** key and properties file, and won't replace a configured signing identity. You do not need the project's private signing credentials to build or run the app.

## What the build does

1. Check both bundled font faces against their recorded hashes and corresponding Android copies.
2. Verify Stremio Web `9f0c1362a2f642edeb95115488811a18470b8fb1` and core `9d3dee7f58f5a8931039d220a27c4590769231c8`. The release archive supplies complete source trees; Git builds use pinned objects. For a `.git`-free input, the script reconstructs the source tree hash and requires the known tree for that commit. It applies `web/overlay` to disposable `web/upstream`; do not edit that copy.
3. Install the frozen Web lock. Build unmodified `stremio-core-web` from its Cargo/npm locks with Rust/wasm-pack and Babel. Stage `worker.js`, `bridge.js`, `stremio_core_web.js` and `stremio_core_web_bg.wasm` by replacing local files, never overwriting pnpm's store hard links. Unchanged inputs reuse checksummed core outputs. Webpack emits the bundle; the build compares its WASM to the staged bytes and fails on the known npm prebuilt hash. This is **not** a telemetry-removal build.
4. Regenerate the dependency inventories and notices from the build's source maps, Gradle artifacts and actual locked wasm32 graph. Gradle then packages the APK. Running `assemble` alone does not rebuild the Web/core payload.

The first build needs verified dependencies: pnpm/npm (including GitHub tarballs), Cargo/crates.io and a pinned Git dependency, Gradle distributions/plugins, Google Maven and Maven Central. SDK, JDK, Rust and wasm-pack tools must already be provisioned or obtained from their official sources. The release archive provides source material, **not** a binary dependency cache. For an offline build with all caches already populated use `PNPM_OFFLINE=1 npm_config_offline=true CARGO_NET_OFFLINE=true scripts/build-from-source.sh --offline -PunsignedRelease=true`; otherwise missing inputs must be fetched first. See [F-Droid provisioning](fdroid.md#build-recipe-and-how-to-check-it).

## Unsigned verification and release source

`scripts/build-from-source.sh -PunsignedRelease=true` builds `android/app/build/outputs/apk/release/app-release-unsigned.apk` without release credentials. Compare **unsigned** APKs made from identical revisions/toolchains before comparing signing certificates. Repeated builds on one host are not proof of cross-host reproducibility. For the JVM tests and debug variant, run `cd android && ./gradlew :app:testDebugUnitTest :app:assembleDebug` after building the web assets.

From a checkout of the release tag, run `scripts/make-source-archive.sh v0.2.1`. It writes `dist/Stremapk-0.2.1-source.tar.gz`; it uses the committed tree, not uncommitted changes. It adds `SOURCE_REVISION`, the pinned Web and core sources (also used by the archive build path), and a [checksum-locked dependency source collection](../scripts/source-inputs.tsv). It excludes `.git`, dependency install directories, prior APKs, local config and signing material. [License and source-coverage details](licensing.md#source-archive-and-obligations).

For the private release, use the project's release signing configuration, verify the **signed** local APK with `apksigner verify --print-certs`, copy it as `dist/Stremapk-0.2.1-universal.apk`, and in `dist/` run `sha256sum Stremapk-0.2.1-universal.apk Stremapk-0.2.1-source.tar.gz > SHA256SUMS.txt`. Attach only those three files to the release in the private repository, and verify them against the downloaded copies. The checksums identify the artifacts; the signing key and its passwords never belong in the repository or archive.
