# Stremapk 0.5.0

An unofficial Android port of Stremio Web. Not affiliated with, sponsored by or endorsed by Stremio.

## What changed since 0.4.1

- The APK is about 25 MB instead of 65 MB. It still covers the same three processor types.
- The player has options for audio track, speed, Fit or Fill, and subtitle size, plus ten-second skip buttons and keyboard and headset keys.
- Tapping a finished download opens it (Android 10 or newer). A failed one offers Retry, which starts again from the beginning.
- A full disk during a download is reported at once instead of being retried as a network error.
- Live streams rejoin after falling behind, and the player says when the phone cannot decode the sound or picture.

## Install

On the phone, open <https://github.com/VeigaPunk/stremapk/releases/latest>, download `Stremapk-0.5.0.apk`, open it and allow the install. Android 8.0 or newer. It is signed with the same key as earlier releases, so it installs over them and keeps your data.

The release has two files: the APK and `SHA256SUMS.txt`.

The known limits listed in the [0.4.1 notes](release-notes-0.4.1.md) still apply, except that saving the same stream again now asks first and a full disk is handled.
