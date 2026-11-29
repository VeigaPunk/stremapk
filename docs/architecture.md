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
        ├── /settings, /network-info, /device-info, /casting   core handshake
        └── /{infoHash}/{fileIdx}?tr=...&f=...                  range stream

PlayerActivity (native, launched from the web player route)
  └── ExoPlayer -> http://127.0.0.1:11470/{infoHash}/{fileIdx}
```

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

`stremio-web` is GPL-2.0. The WebView shell, bridge, server and player are a
combined work with it and are therefore GPL-2.0. Source for the exact release is
this repository plus the pinned upstream commit recorded in `NOTICE.md`.
