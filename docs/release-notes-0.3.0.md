# Stremapk 0.3.0

An unofficial Android port of Stremio Web. Not affiliated with, sponsored by or endorsed by Stremio.

## What changed since 0.1.0

- New icon and artwork: launcher icon, avatars and empty-state images are Stremapk's own.
- A more polished interface, in English only. Audio and subtitle language preferences still work.
- Torrentio is installed automatically, as in 0.1.0.
- Native player: double tap to seek ten seconds, and your preferred audio and subtitle languages are picked when a stream starts.
- The local streaming server refuses requests from websites, serves torrent data only to the built-in player, and Settings > Streaming changes (cache size, connection limit) now take effect.
- Torrent library updated to libtorrent4j 2.1.0-39, which loads on devices with 16 KB memory pages.
- Stremio's core is built from source instead of using the prebuilt npm package.

## Install

On the phone, open <https://github.com/VeigaPunk/stremapk/releases/latest>, download `Stremapk-0.3.0.apk`, open it and allow the install. Android 8.0 or newer. It is signed with the same key as 0.1.0, so it installs over 0.1.0 and keeps your data.

The release has two files: the APK and `SHA256SUMS.txt`.

## Good to know

- Stremio's core reports usage events to Stremio, and there is no switch to turn that off. See [privacy](privacy.md).
- Playing a torrent shows your IP address to the trackers and peers of that torrent.
