# Stremapk 0.2.1

An unofficial Android port of Stremio Web. Not affiliated with, sponsored by or endorsed by Stremio. [Official apps](https://www.stremio.com/downloads).

This is the first public release from [stremapk-android](https://github.com/VeigaPunk/stremapk-android). Compared with 0.2.0, the Android version is 0.2.1 (code 3), Help points to the public repository, and the bundled Rust core and its JS bindings are built from pinned source instead of using the npm binary. The core's network behavior has not been patched.

| Release file | Purpose |
|---|---|
| `Stremapk-0.2.1-universal.apk` | Signed Android application, `dev.veigapunk.stremapk`, Android 8.0+ |
| `Stremapk-0.2.1-source.tar.gz` | Matching source archive with project, Web, core, build scripts and dependency sources |
| `SHA256SUMS.txt` | SHA-256 hashes of the release files |

Download both artifacts from [Releases](https://github.com/VeigaPunk/stremapk-android/releases). To build your own, extract the source archive, enter `Stremapk-0.2.1/` and follow [Build from source](../README.md#build-from-source). Use `scripts/build-from-source.sh -PunsignedRelease=true` for a build without signing credentials. The app's license declaration is GPL-2.0-only; see [component notices](../NOTICE.md) and the [combined-binary licensing and source record](licensing.md).

**Before use:** `Tracking` — the bundled core can send account-linked usage events when signed in, notification/experiment events even as a guest, and qualifying seek reports in either mode. There is no telemetry switch. `NonFreeNet` — sign-in and library sync use Stremio's hosted service. Addons receive your requests; installing optional Torrentio contacts `torrentio.strem.fun`. With torrent playback, participating trackers, DHT nodes and peers see your IP and torrent identifier. Peers may receive pieces while a request is active or during the roughly 15-second idle grace period.

**Verification scope:** [0.2.0's test record](release-notes-0.2.0.md#what-was-checked) includes 27 JVM tests, 7 Android 16 x86_64 emulator tests, Board startup and a keyed-route rejection on release, and a partial-content torrent read on debug. Native playback was exercised earlier, before the lazy-session change. These are historical results, not device tests of the rebuilt 0.2.1 core. That record did not establish physical-device or 16 KiB-device behavior, real-account/social sign-in, old WebView compatibility, device transfer or post-change native playback on the release variant.

Known limitations include a slower first torrent, no extra addon proxy headers or pasted magnet searches, no `/local-addon` route, app-wide cleartext allowance and a frame-wide JS bridge. Background playback, casting and transcoding are not supported.
