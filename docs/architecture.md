# Architecture

## Process layout

```text
MainActivity (WebView)
  └── https://appassets.androidplatform.net/...   stremio-web bundle from APK assets
        ├── core worker (wasm)                    auth, addons, catalogs, library
        ├── fetch -> api.strem.io, addons         normal HTTPS
        └── fetch -> http://127.0.0.1:11470        streaming server (cleartext local)

StreamingServer (in-process, started by Application)
  └── 127.0.0.1:11470
        ├── GET /settings and capability endpoints   core handshake
        ├── POST /settings                          merge numeric settings; persist locally
        └── GET/HEAD /{infoHash}/{fileIdx}           keyed native-player range stream

PlayerActivity (native, launched from the web player route)
  └── ExoPlayer -> selected stream; adds X-Stremapk-Key on this server's URLs
```

The HTTP listener binds only to `127.0.0.1:11470`, **not** to a private app-only namespace. The core can read/write settings without the player key. `/network-info` returns `{"availableInterfaces":[]}`: no remote HTTPS endpoint is advertised. Before dispatch, [`checkCaller`](../android/app/src/main/java/dev/veigapunk/stremapk/server/StreamProtocol.kt#L47-L84) rejects a non-loopback `Host` or foreign `Origin` with 403 (missing `Host`: 400). The exact appassets origin is accepted even when the browser marks the request cross-site: the app and loopback are different origins. Without `Origin`, a present `Sec-Fetch-Site` other than `same-origin` or `none` gets 403. These browser checks are not authentication for other local apps. Torrent byte routes additionally require a random per-process key, not given to JavaScript. The boot probe waits for this process's bound listener before checking `/settings`; the native player attaches the key only while that listener is ready and only to `http://127.0.0.1:11470` (not `localhost` or IPv6).

The **peer** listener is separate. Opening the app starts the loopback HTTP server, not a BitTorrent session. The first authorized torrent request starts the peer session with DHT and OS-assigned ports on all interfaces. About 15 seconds after its last request, a torrent is paused. With no active or warm torrents, DHT is disabled; it resumes on the next torrent request. After first use the session and peer listeners remain until the server/process shuts down.

## Why a native player

The upstream web player needs a Node/FFmpeg streaming server for torrents and
relies on Chromium codecs. Android WebView cannot play Matroska reliably and has
no local transcoder. ExoPlayer handles MKV and the device's HEVC/H.264 decoders,
so the web `/player` route is replaced by a bridge that launches
`PlayerActivity`. The route stays mounted behind the native screen so the core
`Player` model remains loaded; native progress is reported to `window.core`.

## Authority boundaries

- Core/API/addon protocol: upstream `stremio-web` code. Do not reimplement.
- Catalog/meta/stream transport: addons, over HTTPS from the WebView.
- Torrent transport and file serving: `server/` only.
- Playback UI/decode: `player/` only.
- Theme and player-route bridge: `web/overlay/` only.

## Licensing

Treat the bundled UI, bridge and native player/server as a combined work for
release purposes. The Web UI pin alone is not complete corresponding source.
See the [owner-only release gate](licensing.md) for the license conflict and
required Android, Web, WASM/JNI, interface and build/installation sources.
