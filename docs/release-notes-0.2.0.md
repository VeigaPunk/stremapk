# Stremapk 0.2.0 — owner-only local test build

**This is an unofficial Android port of Stremio Web. Stremapk is not affiliated with, sponsored by or endorsed by Stremio.** For the official Android apps, see <https://www.stremio.com/downloads>.

**Owner-only local test build. No APK is hosted or offered for redistribution. Install from the owner's build machine. Combined-binary distribution has not been cleared.** The reasons and the conditions for lifting this are in [the release gate](licensing.md#private-delivery-a-tag-is-not-an-apk) and [the 0.2.0 review](review-0.2.0.md).

## Before installing

- Sign-in, library sync and the default catalogs use Stremio's service under its own terms and privacy policy.
- The bundled Stremio core can send account-linked navigation, addon and playback events when you are signed in, notification and experiment events even as a guest, and seek reports for some videos in either mode. There is no switch for this yet.
- An addon receives the requests you make through it. Torrentio is a third-party community addon; it is offered once and installed only if you tap Install.
- Playing a torrent exposes your IP address and the torrent you request to trackers, DHT nodes and peers, and parts of it can be uploaded to peers while the stream is in use and for about 15 seconds after.

## What changed since 0.1.0

- **Identity.** Original icon, in-app marks, avatars and placeholders; no Stremio logo or mascot. The sign-in screen, Settings > Help and the listing texts open with the unofficial-port statement.
- **English-only interface.** Only the English dictionary is bundled and the UI-language selector is gone; other languages are left to forks. Subtitle and audio language preferences are separate settings and still work.
- **Torrentio is opt-in.** 0.1.0 installed it automatically. 0.2.0 asks once per account on the Board, names `torrentio.strem.fun`, and contacts it only after Install.
- **Local streaming server.**
  - Requests from other web origins or with a non-loopback `Host` are refused, and torrent routes need a per-launch key that only the built-in player sends, and only while this app holds the listener.
  - Settings > Streaming changes are accepted instead of putting the server offline for the session; the cache size is a real disk budget for idle torrent data (default 2 GiB).
  - The torrent session, its peer sockets and the DHT start with the first torrent stream, not with the app. The DHT stops again when no torrent is in use; the listening sockets then stay open until the app process ends.
  - UPnP, NAT-PMP and local peer discovery are off.
- **Shell.** Hostile `stremio://` links can no longer start playback or repoint the app at another local server; only http, https and mailto links leave the app; an outdated system WebView gets a notice instead of a black page; account data is excluded from cloud backup and device transfer.
- **Player.** Double tap seeks ten seconds; preferred audio and subtitle languages are passed to the native player; Settings > Player shows only what the native player honours.
- **16 KB page devices.** libtorrent4j 2.1.0-39 replaces 2.1.0-35, whose 64-bit library could not load on 16 KB-page devices.
- **Help.** Privacy and network disclosures, source links and every packaged license text.

## Build record

| | |
|---|---|
| Version | 0.2.0 (versionCode 2), `dev.veigapunk.stremapk` |
| APK built from | `5ed88394c01a7f04fb0ef08d7f948135c85df042`; tag `v0.2.0` adds only this file on top |
| Stremio Web pin | `9f0c1362a2f642edeb95115488811a18470b8fb1`, patched through `web/overlay/` |
| Core (prebuilt wasm) | `@stremio/stremio-core-web` 0.67.3, gitHead `9d3dee7f58f5a8931039d220a27c4590769231c8` |
| Variant | release, not debuggable, minSdk 26, targetSdk 36, ABIs arm64-v8a, armeabi-v7a, x86_64 |
| APK SHA-256 | `76199b3cc2c4c0cf7e1c33b0dc7309abf2cb9342c6fa23d92bc518202075533a` (64,950,665 bytes) |
| Signing certificate | `CN=Stremapk Test, O=Stremapk, C=BR`, SHA-256 `c543ea71007cc200567a14a7892dd830cdd6d96471d31207c65dfcd38d099622` |

The build is not bit-for-bit reproducible at this commit (`classes2.dex` and the baseline profile differ between clean builds), so the hash identifies this one APK, which exists only on the owner's machine.

Install over USB from that machine:

```sh
adb install -r dist/Stremapk-0.2.0-universal.apk
```

The certificate is the same one 0.1.0 was signed with, so it installs over 0.1.0 and keeps its data.

## What was checked

- JVM unit tests: 27 passed. Device tests on an Android 16 x86_64 emulator: 7 passed.
- Release APK on the emulator: boots to the Board; `/settings` answers 200; a torrent route without the key answers 403.
- Debug build of the same source on the emulator: no UDP socket before the first torrent request and two after; a foreign `Origin` gets 403; `/network-info` lists no interfaces; a freely licensed torrent (Sintel) returned its first bytes as `206` 17.5 seconds after a cold start.
- Earlier in the same review, before the torrent session was made lazy: playback of that torrent in the native player, rotation, font scale and the port-in-use boot message.

Not checked: any physical phone, a 16 KB-page device, sign-in with a real account, Facebook or Apple sign-in, an old system WebView, device-to-device transfer, and native playback on the release variant after the lazy-session change.

## Known limits

- The first torrent after the app starts takes longer to begin than later ones, because peer networking is no longer started at launch.
- Addon streams that need extra request headers (`behaviorHints.proxyHeaders`) fail; pasting a magnet link into search is not supported.
- The default Local Files addon expects a server route (`/local-addon`) this client does not provide, so it probably cannot load; inferred from the route list, not tested.
- The JavaScript bridge is visible to every frame; frames from other origins are blocked from loading instead.
- Cleartext HTTP stays allowed app-wide, because the local server and some addon streams use it.
- No background playback, casting or transcoding.
