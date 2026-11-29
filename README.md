# Stremapk

An unofficial Android port of Stremio Web. Not affiliated with, sponsored by or endorsed by Stremio. The official apps are at <https://www.stremio.com/downloads>.

## Download

**[Get the latest APK](https://github.com/VeigaPunk/stremapk/releases/latest)**

Download `Stremapk-<version>-universal.apk` from the release page, open it on your phone and allow the install. It needs Android 8.0 or newer. The matching source archive and checksums are on the same page.

## How it works

- The interface is Stremio's own web app, bundled inside the APK and shown full screen. It is in English only.
- You sign in with your Stremio account or continue as a guest. Catalogs, your library and addons come from Stremio's service and from the addons you choose.
- Video plays in a native Android player rather than in the web view.
- Torrent streams are handled by a small torrent engine inside the app, so nothing else has to be installed.
- No films or series are included. Community addons such as Torrentio are optional and are installed only when you ask for them.

## Documentation

Everything technical lives in [`docs/`](docs/README.md):

- [Privacy and network behavior](docs/privacy.md): what the app contacts and when, including the usage reporting built into Stremio's core.
- [Build and install from source](docs/building.md)
- [License and source record](docs/licensing.md) and [third-party notices](docs/NOTICE.md)
- [Architecture](docs/architecture.md)

Stremapk is free software under the [GNU General Public License, version 2](LICENSE).
