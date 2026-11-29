# Stremapk

A minimal Android client for Stremio, built as a WebView shell around the official
GPL-2.0 `stremio-web` UI plus a native Android streaming/player layer.

## What it is

- **UI, auth, addons, catalogs, library:** official `Stremio/stremio-web` at a pinned
  commit, built locally and served from APK assets.
- **Playback:** native Android `Media3/ExoPlayer` screen, not the desktop web player.
  The web player route is replaced by a small bridge screen.
- **Torrents:** a local Stremio-compatible streaming server on `127.0.0.1:11470`
  backed by `libtorrent4j`, serving range requests to ExoPlayer.
- **Default addons:** the official Stremio defaults plus Torrentio, installed once
  after the core starts if it is absent.
- **Theme:** Stremio core palette, OLED black surfaces, cold-white text,
  JetBrains Mono Nerd Font Mono NL, minimal surfaces.

## Build

```sh
scripts/fetch-fonts.sh
scripts/fetch-web.sh
scripts/build-web.sh
scripts/build-apk.sh
```

The APK lands in `android/app/build/outputs/apk/release/`.

`scripts/build-apk.sh` uses the keystore from `android/keystore.properties` when
present; otherwise it builds a debug-signed test APK (installable, but not a
release artifact for distribution).

## Legal

The app is distributed under GPL-2.0 because it bundles `stremio-web` (GPL-2.0).
See `LICENSE`, `NOTICE.md`, and `docs/licensing.md`. This project is not affiliated
with Stremio. Torrentio is a third-party addon; it is not bundled, only installed
from its public manifest at runtime.

## Status

Private test track. The release APK is published as a GitHub pre-release for
device testing.
