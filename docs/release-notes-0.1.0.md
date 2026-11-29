# Stremapk 0.1.0

First private build (versionCode 1, tag `v0.1.0`), released as `Stremapk-0.1.0-universal.apk` on the private [releases page](https://github.com/VeigaPunk/stremapk/releases).

- Stremio Web at `9f0c1362a2f642edeb95115488811a18470b8fb1` in a WebView, with the prebuilt npm core.
- Native Media3/ExoPlayer player: play/pause, seek, buffered bar, subtitle track picker.
- In-process libtorrent4j 2.1.0-35 streaming server on `127.0.0.1:11470`, started with the app.
- Default Stremio addons plus Torrentio, installed automatically once per account.
- OLED black theme with JetBrains Mono.
- Email/password and guest sign-in; no social login popups.

Limits at the time: no transcoding (MKVs whose only audio is DTS/TrueHD may play silently), no subtitle delay/size controls, and the 64-bit torrent library did not load on 16 KB-page devices.
