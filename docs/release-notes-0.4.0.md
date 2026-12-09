# Stremapk 0.4.0

An unofficial Android port of Stremio Web. Not affiliated with, sponsored by or endorsed by Stremio.

## What changed since 0.3.0

- Download button in the native player: it saves the video you are watching to `Download/Stremapk` on the phone (Android 10 or newer; on Android 8 and 9 to the app's own `Download` folder).
- The download is fetched from the same source as playback, torrent or direct link, and keeps running after you leave the player. A notification shows progress and has a Cancel action; in the player, tap the button twice to cancel.
- An interrupted download resumes where it stopped instead of starting over.
- One download runs at a time. HLS, DASH and live streams cannot be downloaded.

## New permissions

- `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_DATA_SYNC`: a download continues after you leave the player.
- `POST_NOTIFICATIONS`: download progress. Android 13 or newer asks on the first download; the download runs whatever you answer.

No storage permission is needed. See [privacy](privacy.md).

## Install

On the phone, open <https://github.com/VeigaPunk/stremapk/releases/latest>, download `Stremapk-0.4.0.apk`, open it and allow the install. Android 8.0 or newer. It is signed with the same key as 0.1.0 and 0.3.0, so it installs over them and keeps your data.

The release has two files: the APK and `SHA256SUMS.txt`.

## Good to know

- A torrent download needs free space for the file twice until it finishes: once in the app's torrent cache, once in `Download/Stremapk`.
- Android 15 or newer stops a background download after six hours in a day; it then has to be started again from the beginning.
- Stremio's core reports usage events to Stremio, and there is no switch to turn that off. See [privacy](privacy.md).
- Playing or downloading a torrent shows your IP address to the trackers and peers of that torrent.

## Tested

On an Android 16 emulator with the debug build of this revision, against a local test server: downloading a direct MKV stream while it plays (the saved file is byte-identical to the source), resuming with `Range` after two stalled connections, addon request headers sent on the download request, a download continuing after the player is closed, cancelling from the player with no partial file left, and the file extension taken from the player when the server names none. Not tested at release time: downloading a torrent stream, a physical phone, Android 8 and 9, or the six-hour limit.
