# Stremapk 0.5.0

An unofficial Android port of Stremio Web. Not affiliated with, sponsored by or endorsed by Stremio.

## What changed since 0.4.1

- The APK is about 25 MB instead of 65 MB. It still covers the same three processor types.
- The player has options for audio track, speed, Fit or Fill, and subtitle size, plus ten-second skip buttons and keyboard and headset keys.
- Tapping a finished download opens it (Android 10 or newer). A failed one offers Retry, which starts again from the beginning.
- A full disk during a download is reported at once instead of being retried as a network error.
- Live streams rejoin after falling behind, and the player says when the phone cannot decode the sound or picture.

## Install

On the phone, open the 0.5.0 release page, download `Stremapk-0.5.0.apk`, open it and allow the install. Android 8.0 or newer.

**Coming from 0.4.1 or older:** this release is signed with a new key, so Android will not install it over an older copy. Uninstall the old app first. That removes its data on the phone, including downloads and guest-mode library.

The release has two files: the APK and `SHA256SUMS.txt`.

The known limits listed in the [0.4.1 notes](release-notes-0.4.1.md) still apply, except that saving the same stream again now asks first and a full disk is handled.
