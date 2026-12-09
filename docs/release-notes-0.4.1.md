# Stremapk 0.4.1

An unofficial Android port of Stremio Web. Not affiliated with, sponsored by or endorsed by Stremio.

## What changed since 0.4.0

- The first download now starts however long you take to answer the notification prompt. In 0.4.0 it only started when the prompt was answered within a few seconds.
- The "Download complete" notification shows the name the file was saved under, for example `Film (1).mkv` when `Film.mkv` already exists.

The download button itself is described in the [0.4.0 notes](release-notes-0.4.0.md).

## Install

On the phone, open <https://github.com/VeigaPunk/stremapk/releases/latest>, download `Stremapk-0.4.1.apk`, open it and allow the install. Android 8.0 or newer. It is signed with the same key as earlier releases, so it installs over them and keeps your data.

The release has two files: the APK and `SHA256SUMS.txt`.

## Good to know

- Downloading the same stream again saves another copy; the app does not check for an earlier one.
- While the player was open, a torrent download ran well below the speed another client got from the same swarm.
- A torrent download needs free space for the file twice until it finishes: once in the app's torrent cache, once in `Download/Stremapk`.
- Android 15 or newer stops a background download after six hours in a day; it then has to be started again from the beginning.
- Stremio's core reports usage events to Stremio, and there is no switch to turn that off. See [privacy](privacy.md).
- Playing or downloading a torrent shows your IP address to the trackers and peers of that torrent.

## Tested

On an Android 16 emulator:

- With the 0.4.0 release APK, a 1080p torrent of Tears of Steel (CC BY, 210 MB): downloaded while it played, kept downloading after the player and the app were left, and the saved file is byte-identical to a copy of the same torrent fetched with another client. Cancelling from the player and from the notification left no partial file. A second, 571 MB torrent also matched its reference copy.
- With a release build of this revision, against a local test server: answering the notification prompt after seven seconds starts the download, and a second and third copy of the same stream are saved and reported as `(1)` and `(2)`.

Not tested: a physical phone, Android 8 and 9, the six-hour limit, a full disk, or a torrent that stalls for minutes in the middle of a download. One torrent with 8 MiB pieces did not start playing or downloading in the app within 80 seconds; the cause is not confirmed.
