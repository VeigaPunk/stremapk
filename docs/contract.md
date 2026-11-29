# Integration contracts

These are the only cross-owner interfaces. Change them here first.

## 1. Streaming server (server/)

Bind `127.0.0.1:11470`. CORS: `Access-Control-Allow-Origin: *`, allow `Range`.
Responses must satisfy `stremio-core`'s `SettingsResponse` shape.

Startup API: `StreamingServer.start(context)` initiates the server and
`StreamingServer.awaitReady(timeoutMs: Long): Boolean` (call from
`Dispatchers.IO`, never the main thread) returns true only once the socket is
bound and `/settings` can be served. The shell must await readiness before
loading the web bundle, otherwise the core caches a failed streaming-server
state for the whole session.

| Method | Path | Response |
|---|---|---|
| GET | `/settings` | `{baseUrl, values, options}`; `baseUrl` is `http://127.0.0.1:11470/`; `values` includes `serverVersion`, `appPath`, `cacheRoot`, `cacheSize`, `btMaxConnections`, `btHandshakeTimeout`, `btRequestTimeout`, `btDownloadSpeedSoftLimit`, `btDownloadSpeedHardLimit`, `btMinPeersForStable`, `remoteHttps`, `transcodeProfile`, `proxyStreamsEnabled` |
| GET | `/network-info` | `{availableInterfaces: ["127.0.0.1"]}` |
| GET | `/device-info` | `{availableHardwareAccelerations: []}` |
| GET | `/casting` | `[]` |
| GET | `/heartbeat` | `{success: true}` |
| GET | `/{infoHash}/{fileIdx}` | file bytes, `200`/`206`, `Content-Range`, `Accept-Ranges: bytes` |

`fileIdx` may be `-1` (choose largest file). Query `tr` may repeat; `f` may
repeat (filename must-include hints). Unknown torrent: add magnet from
`infoHash` + `tr`, wait for metadata, then serve. If peers/metadata are
unavailable, return `503` with a plain-text reason; never hang a request forever.

## 2. Web -> native bridge (`window.StremioNative`)

Exposed by `MainActivity` via `addJavascriptInterface`.

```ts
interface StremioNative {
  play(payloadJson: string): void;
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
