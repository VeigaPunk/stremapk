# Stremapk 0.2.0

Internal build (versionCode 2, tag `v0.2.0`). It was tested locally and never shipped as an APK release; 0.3.0 carries its changes.

- Original icon, avatars and placeholders; the unofficial-port statement on the sign-in screen, in Settings > Help and in the listing texts.
- English-only interface.
- Torrentio offered once per account instead of installed automatically. 0.3.0 reverts this.
- Local server hardened: requests from other web origins or with a non-loopback `Host` are refused, torrent routes need a per-launch key that only the built-in player sends, `POST /settings` is accepted, and the cache size is a real disk budget.
- Torrent networking started on the first torrent request instead of at launch; UPnP, NAT-PMP and local peer discovery off.
- Safer `stremio://` links, external links limited to http, https and mailto, a notice for outdated system WebViews, and account data excluded from backup and device transfer.
- Player: double-tap seek and preferred audio and subtitle languages.
- libtorrent4j 2.1.0-39 instead of 2.1.0-35. Measured with `llvm-readelf -lW`: the arm64-v8a and x86_64 `libtorrent4j.so` LOAD segments are aligned to `0x4000` (16 KiB; `0x1000` in -35), armeabi-v7a stays at `0x1000`; the bundled OpenSSL is 3.5.5.
