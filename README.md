# Stremapk

An independent, unofficial Android client for Stremio. It is not affiliated with, sponsored by or endorsed by Stremio. **Owner-only development builds: install from the owner's machine. No APK for testers, stores, or GitHub Releases, even private.** A private tag and text-only notes may identify the tested source and local APK hash. See the [delivery rules](docs/licensing.md#private-delivery-a-tag-is-not-an-apk).

The app packages a pinned, modified [Stremio Web](https://github.com/Stremio/stremio-web/tree/9f0c1362a2f642edeb95115488811a18470b8fb1) interface in a WebView. **The interface is English only; audio and subtitle language preferences are separate.** A native Media3 player handles playback, and an in-process libtorrent4j server on loopback serves supported torrent streams. Accounts and libraries use Stremio's services; community addons are independent providers. No movies, series or subscriptions are included. See the [architecture](docs/architecture.md) and [network disclosures](docs/fdroid.md#network-behavior-at-the-audited-pin).

**Before installing:** Stremio's bundled core can send account-linked navigation, addon and playback events when signed in, notification/experiment events even as a guest, and qualifying seek reports in either mode. There is no telemetry switch. Addons receive the requests you make through them. Playing a torrent exposes your IP address and torrent identifier to participating peers, trackers and DHT nodes. Your device can upload pieces to peers while the stream is in use and briefly after its last request. See the [device and network review](docs/review-0.2.0.md#device-and-network-boundaries).

## Build from a clean clone

Use Git, Bash, GNU coreutils, Python 3, JDK 21, Android SDK platform 36 and Build Tools 35.0.0/36.0.0. Use Node 24.21.0 and pnpm 11.8.0 on PATH (on the development host, `export PATH="$HOME/.local/share/fnm/aliases/default/bin:$PATH"`). The Gradle 8.13 wrapper is tracked. The first build needs network access for the pinned web source, npm dependencies, wrapper and Google/Maven Central artifacts. The two font faces are tracked: no font download or release signing credentials are needed.

```sh
export ANDROID_HOME="$HOME/Android/Sdk"  # or configure android/local.properties
scripts/build-from-source.sh
```

This replaces the **disposable** `web/upstream` checkout with the pinned sources plus `web/overlay`, installs the frozen pnpm lock, builds and copies the web assets, then builds the APK at `android/app/build/outputs/apk/release/`. Edit overlays, not that checkout. For an isolated build without developer signatures use `scripts/build-from-source.sh -PunsignedRelease=true`. An unsigned APK must be signed to install. The ordinary release task retains local behavior: it uses `android/keystore.properties` when available or the debug key otherwise. A debug-signed APK is not a release credential. An Android-only `assemble` does **not** build the JS bundle.

`GPL-2.0-only` is the conservative source declaration for this port, **not clearance for the combined APK**. See [LICENSE](LICENSE), [notices](NOTICE.md), [brand rules](docs/branding.md), [license evidence and source delivery](docs/licensing.md), and [F-Droid assessment and disabled recipe](docs/fdroid.md).
