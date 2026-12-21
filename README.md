# Stremapk

An unofficial Android port of Stremio Web. Not affiliated with, sponsored by or endorsed by Stremio. The official apps are at <https://www.stremio.com/downloads>.

## Download

**[Get the latest APK](https://github.com/VeigaPunk/stremapk/releases/latest)**

Open the release page on your phone, download `Stremapk-<version>.apk`, open it and allow the install. It needs Android 8.0 or newer. Checksums are on the same page.

## How it works

- The interface is Stremio's own web app, bundled inside the APK and shown full screen. It is in English only.
- You sign in with your Stremio account or continue as a guest. Catalogs, your library and addons come from Stremio's service and from the addons you choose.
- Video plays in a native Android player rather than in the web view.
- In the player you can pick the audio track and subtitles, set the subtitle size and playback speed, and fill the screen.
- The player's download button saves the video you are watching to the phone's `Download/Stremapk` folder.
- Torrent streams are handled by a small torrent engine inside the app, so nothing else has to be installed.
- No films or series are included. Torrentio, a community addon, is installed automatically on first run; you can remove it under Addons.

## Documentation

Everything technical lives in [`docs/`](docs/README.md):

- [Privacy and network behavior](docs/privacy.md): what the app contacts and when, including the usage reporting built into Stremio's core.
- [Build and install from source](docs/building.md)
- [Licensing](docs/licensing.md) and [third-party notices](docs/NOTICE.md)
- [Architecture](docs/architecture.md)

Stremapk is free software under the [GNU General Public License, version 2](LICENSE).
