# Stremapk 0.1.0 — private test build

**Historical owner-only test.** This private pre-release originally carried an APK. That is not the current delivery procedure: [the release gate](licensing.md#private-delivery-a-tag-is-not-an-apk) permits a private source tag and text-only notes with hashes, not a hosted APK, even with no collaborators. Install only from the owner's own build machine. The historical asset is not clearance or precedent for any other copy; the owner should remove it and retain its hash.

## What this is

Historical owner-test snapshot (not a description of a later build): an unofficial
Android client with modified Stremio Web at `9f0c1362a2f642edeb95115488811a18470b8fb1`
in a WebView, with a native
Media3/ExoPlayer screen and an in-process libtorrent4j streaming server on
`127.0.0.1:11470`. Default Stremio addons are retained and Torrentio is
auto-installed once from its public manifest.

## Included

- Stremio sign-in flow (email/password; the official web UI). The login endpoint
  was exercised from the app origin and returned the expected API error for
  invalid credentials.
- Default Stremio addons plus Torrentio (`torrentio.strem.fun`) auto-install.
- Native player: play/pause, seek, buffered bar, back, subtitle track picker.
  No subtitle delay/size/position controls and no statistics/telemetry overlay;
  those were intentionally left out for the mobile player.
- OLED black surfaces, cold-white text, Stremio purple accent, hairline edges,
  JetBrains Mono Nerd Font Mono NL.
- Deep links (`stremio:///...`), boot gate that waits for the local server, and
  progress sync back to the Stremio core library.

## Build / verification

- JVM tests: 7 passed, 0 failed.
- Isolated two-peer libtorrent4j harness: magnet metadata, 1,048,753-byte full
  response, EOF/backward seek, suffix range, 416, 404, clean shutdown.
- Device streaming server: `GET /settings` 200, `GET /<hash>/1` returned
  `206 Partial Content`, `Content-Range: bytes 0-65535/901118290`,
  `Content-Type: video/mp4` (public-domain torrent).
- End-to-end on emulator: native player played the real public-domain torrent
  through the local server; core `libraryItem.state.timeOffset` advanced
  (49,372 ms, 209,408 ms, 269,422 ms across the session). Torrentio appeared in
  the installed addon list. Sign-in endpoint CORS/response verified.
- Release APK signed with the test key, installs and launches; local server
  handshake returns `baseUrl=http://127.0.0.1:11470/`.

## Known limits

- Test signing key (`CN=Stremapk Test`). A public release needs its own key and
  signing policy.
- Real account sign-in was not exercised with user credentials; the official
  upstream form and API path are in place. Social login popups are not enabled;
  email/password and guest login work.
- No transcoding or FFmpeg audio fallback: MKVs whose only audio is DTS/TrueHD
  may play silently on devices without those decoders.
- Subtitle adjustment UI is intentionally absent; external subtitle tracks are
  attached only when picked.
- The emulator used for QA is a host qemu build that occasionally segfaults on
  heavy WebView pages. That is an emulator fault; the app itself remained up.
  Test on a physical phone before drawing conclusions about device stability.

## Install

```sh
adb install -r Stremapk-0.1.0-universal.apk
```

Android 8.0+ (minSdk 26). The APK contains arm64-v8a, armeabi-v7a and x86_64
native libraries. Current size is about 69 MB.

## Source

The private repository and Web pin identify the shell and UI revisions for the
original test. They do not contain complete corresponding source for packaged
WASM and JNI binaries. This owner-only test is not a public source offer; see
[the distribution gate and required delivery contents](licensing.md).
