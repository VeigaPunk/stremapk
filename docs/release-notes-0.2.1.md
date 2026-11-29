# Stremapk 0.2.1

An unofficial Android port of Stremio Web. Not affiliated with, sponsored by or endorsed by Stremio. [Official apps](https://www.stremio.com/downloads).

Private release for the owner’s own Android devices, version 0.2.1 (code 3). The signed APK, corresponding source archive and checksums are attached together in [VeigaPunk/stremapk](https://github.com/VeigaPunk/stremapk/releases/tag/v0.2.1). Compared with 0.2.0, the Rust core and its JavaScript bindings are built from pinned source rather than using the npm binary. The core’s network behavior is unchanged.

| Release file | Purpose |
|---|---|
| `Stremapk-0.2.1-universal.apk` | Signed Android application, `dev.veigapunk.stremapk`, Android 8.0+ |
| `Stremapk-0.2.1-source.tar.gz` | Matching source archive with project, Web, core, build scripts and dependency sources |
| `SHA256SUMS.txt` | SHA-256 hashes of the release files |

Sign in as the owner to download both artifacts from [Releases](https://github.com/VeigaPunk/stremapk/releases). To build your own, extract the source archive, enter `Stremapk-0.2.1/` and follow [Build from source](building.md). Use `scripts/build-from-source.sh -PunsignedRelease=true` for a build without signing credentials. The app's license declaration is GPL-2.0-only; see [component notices](NOTICE.md) and the [combined-binary licensing and source record](licensing.md).

**Before use:** `Tracking` — the bundled core can send account-linked usage events when signed in, notification/experiment events even as a guest, and qualifying seek reports in either mode. There is no telemetry switch. `NonFreeNet` — sign-in and library sync use Stremio's hosted service. Addons receive your requests; installing optional Torrentio contacts `torrentio.strem.fun`. With torrent playback, participating trackers, DHT nodes and peers see your IP and torrent identifier. Peers may receive pieces while a request is active or during the roughly 15-second idle grace period.

## What was checked

The debug and unsigned release builds each contained the source-built WASM, and the webpack source maps matched the staged JavaScript glue. Separate archive assemblies produced identical bytes, and repeat builds from the extracted archive produced matching unsigned APKs with populated dependency caches. The JVM unit tests and targeted F-Droid metadata lint passed. These are build and packaging checks, not device tests.

## Known limitations

Known limitations include a slower first torrent, no extra addon proxy headers or pasted magnet searches, no `/local-addon` route, app-wide cleartext allowance and a frame-wide JS bridge. Background playback, casting and transcoding are not supported.
