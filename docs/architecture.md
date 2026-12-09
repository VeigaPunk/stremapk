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

StreamDownloadService (foreground service, started by the player's download button)
  └── the player's HTTP stack -> selected stream -> Download/Stremapk
```

The HTTP listener binds only to `127.0.0.1:11470`. It refuses a foreign `Origin` or a non-loopback `Host`, and torrent byte routes also need a per-launch key that only the native player sends, never JavaScript. Other apps on the device can still reach the settings endpoints. `/network-info` lists no interfaces, so no remote HTTPS endpoint is offered. The app waits for its own listener before loading the web bundle. Details: [contract](contract.md).

The **peer** side is separate: libtorrent opens its own TCP/uTP and DHT sockets on OS-assigned ports on all interfaces. The BitTorrent session starts with the app, with the DHT on and UPnP, NAT-PMP and local peer discovery off, so the first stream starts quickly. A torrent is paused about 15 seconds after its last request.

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
- Theme, player-route bridge and the automatic Torrentio install: `web/overlay/` only.

## Licensing

The UI, bridge and native player/server ship in one APK. See [licensing](licensing.md) for the component licenses and the open GPL-2.0/Apache-2.0 question.
