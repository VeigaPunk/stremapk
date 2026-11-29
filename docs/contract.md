# Integration contracts

These interfaces connect the WebView, native player and streaming server.

## 1. Streaming server (server/)

Bind `127.0.0.1:11470`. CORS: `Access-Control-Allow-Origin: *`, allow `Range`.
Responses must satisfy `stremio-core`'s `SettingsResponse` shape.

Callers: loopback is reachable by every app and browser page on the device, so
the server refuses (`403`) any request whose `Origin` is not
`https://appassets.androidplatform.net`, whose `Sec-Fetch-Site` is cross-site,
or whose `Host` is not loopback. Torrent routes additionally require the
header `X-Stremapk-Key` with a per-launch value that only the native player
holds (`StreamingServer.streamKey`); the web bundle never sees it.

Startup API: `StreamingServer.start(context)` initiates the server and
`StreamingServer.awaitReady(timeoutMs: Long): Boolean` (call from
`Dispatchers.IO`, never the main thread) returns true only once the socket is
bound and `/settings` can be served. The shell must await readiness before
loading the web bundle, otherwise the core caches a failed streaming-server
state for the whole session.

| Method | Path | Response |
|---|---|---|
| GET | `/settings` | `{baseUrl, values, options}`; `baseUrl` is `http://127.0.0.1:11470/`; `values` includes `serverVersion`, `appPath`, `cacheRoot`, `cacheSize`, `btMaxConnections`, `btHandshakeTimeout`, `btRequestTimeout`, `btDownloadSpeedSoftLimit`, `btDownloadSpeedHardLimit`, `btMinPeersForStable`, `remoteHttps`, `transcodeProfile`, `proxyStreamsEnabled` |
| POST | `/settings` | JSON body up to 16 KiB, `{success: true}`. `cacheSize` (disk budget for idle torrent data; `null` is unlimited, `0` deletes after idle) and `btMaxConnections` take effect; the other profile numbers are stored and echoed. A rejected update makes the core mark the server offline for the session, so this route must not fail on valid input. |
| GET | `/network-info` | `{availableInterfaces: []}`. Empty on purpose: the server is loopback-only, and listing `127.0.0.1` would let a signed-in user pick it as a remote HTTPS endpoint. |
| GET | `/device-info` | `{availableHardwareAccelerations: []}` |
| GET | `/casting` | `[]` |
| GET | `/heartbeat` | `{success: true}` |
| GET, HEAD | `/{infoHash}/{fileIdx}` | Requires `X-Stremapk-Key`. File bytes, `200`/`206`/`416`, `Content-Range`, `Accept-Ranges: bytes`. A `Range` with an unknown unit or several ranges is ignored (`200`). `infoHash` is 40 hex or 32 base32 characters; a trailing file name is allowed; `/{infoHash}/{fileIdx}/stats.json` is `404`. |

`HEAD` is accepted wherever `GET` is.

`fileIdx` may be `-1` (choose largest file). Query `tr` may repeat; `f` may
repeat (filename must-include hints). Unknown torrent: add magnet from
`infoHash` + `tr`, wait for metadata, then serve. If peers/metadata are
unavailable, return `503` with a plain-text reason; never hang a request forever.

## 2. Web -> native bridge (`window.StremioNative`)

Exposed by `MainActivity` via `addJavascriptInterface`. Frames from other
origins are not allowed to load, since the interface is visible to every frame.

```ts
interface StremioNative {
  play(payloadJson: string): void;
  version(): string;   // app versionName
  closePlayer(): void;
  openExternal(url: string): void;
  isNative(): boolean; // "true"
}
```

`play` payload:

```json
{
  "url": "http://127.0.0.1:11470/<hash>/<idx>?tr=...",
  "title": "Movie or Episode title",
  "subtitle": "Series / season line",
  "poster": "https://...",
  "startPositionMs": 0,
  "isTorrent": true,
  "infoHash": "…",
  "fileIdx": 0,
  "trackers": ["udp://…"],
  "subtitles": [{"url": "https://…", "lang": "eng", "label": "English", "mimeType": "application/x-subrip"}],
  "audioLanguage": "eng",
  "subtitlesLanguage": "eng"
}
```

When the core player model is ready, `player.stream.content.url` is already the
local streaming URL (for torrents) and is the preferred `url` value; direct
streams use `stream.url` unchanged. `player.subtitles` is a flat array of
`{lang, url, id, origin}` when ready. Start position is milliseconds. The native
player never contacts addons.

## 3. Native -> web progress

After `PlayerActivity` starts, it calls into the same WebView:

```js
window.core.dispatch({ action: 'Player', args: { action: 'TimeChanged',
  args: { time: 123000, duration: 4567000, device: 'android' } } }, 'player');
```

`time` and `duration` are **milliseconds**, matching
`player.libraryItem.state.timeOffset` and the upstream video state. On end:
`{action:'Player', args:{action:'Ended'}}`. On pause: `PausedChanged` with
`{paused: true|false}`. The player route must remain mounted while the native
screen is open.

## 4. Web overlay (web/overlay/)

- Replace `src/routes/Player/Player.js` with a bridge screen. It still uses
  `usePlayer` to load the core player model, then calls `StremioNative.play`.
- Offer Torrentio once per account on the Board (`src/App/TorrentioPrompt.js`),
  unless an addon with a transport URL on `torrentio.strem.fun` or id
  `com.stremio.torrentio.addon` is present. No request to that host and no
  `InstallAddon` dispatch happens before the user taps Install; declining is
  remembered per account.
- Theme is appended via `src/App/styles.less` or an imported `theme.less`; font
  files live in `src/assets/fonts/` and the APK web assets.
- Do not change core logic, addon protocol, or the bridge contract.
