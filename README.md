# Stremapk

An unofficial Android port of Stremio Web. Not affiliated with, sponsored by or endorsed by Stremio. The official apps are at <https://www.stremio.com/downloads>.

[![Stremapk: the Sintel page and the native player](docs/showcase/card.png)](docs/showcase/README.md)

## Download

**[Download the latest APK](https://github.com/VeigaPunk/stremapk/raw/downloads/Stremapk-0.5.1.apk)**

Tap the link on your phone, then open the file and allow the install. It needs Android 8.0 or newer. The checksum is on the [`downloads` branch](https://github.com/VeigaPunk/stremapk/tree/downloads).

## iPhone and iPad

[`ios/`](ios) holds an iPhone app (iOS 16 or newer) around the same web interface and the same torrent library, with VLC's player. The `iOS` workflow builds an unsigned IPA to sideload with SideStore, AltStore or Sideloadly. Saved videos are in the Files app under Stremapk. Two things differ from Android: iOS stops the app soon after you leave it, so playback pauses and unfinished downloads stop, and torrents reach only UDP and plain HTTP trackers, not HTTPS ones.

## How it works

- The interface is Stremio's own web app, bundled inside the APK and shown full screen. It is in English only.
- You sign in with your Stremio account or continue as a guest. Catalogs, your library and addons come from Stremio's service and from the addons you choose.
- Video plays in a native Android player rather than in the web view.
- In the player you can pick the audio track and subtitles, set the subtitle size and playback speed, and fill the screen.
- The player's download button saves the video you are watching to the phone's `Download/Stremapk` folder.
- Torrent streams are handled by a small torrent engine inside the app, so nothing else has to be installed.
- No films or series are included. Torrentio, a community addon, is offered once and added only if you accept. Use only sources you have permission to access and share.

## Documentation

Everything technical lives in [`docs/`](docs/README.md):

- [Privacy and network behavior](docs/privacy.md): what the app contacts and when, including the usage reporting built into Stremio's core.
- [Build and install from source](docs/building.md)
- [Licensing](docs/licensing.md) and [third-party notices](docs/NOTICE.md)
- [Architecture](docs/architecture.md)

Stremapk is free software under the [GNU General Public License, version 2](LICENSE).
