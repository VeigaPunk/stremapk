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
state for the whole session. The server's BitTorrent session (DHT on; UPnP,
NAT-PMP and local discovery off) starts with the server, so the DHT is warm
before the first torrent is picked; a torrent is paused about 15 seconds after
its last request.

Links: `stremio://` intents from other apps go to `ui.DeepLinkActivity`, which
forwards them to the running `MainActivity` (`launchMode="singleTop"`) and
finishes; a link closes an open player. The launcher icon resumes the app's task
as it was, player included.

| Method | Path | Response |
|---|---|---|
| GET | `/settings` | `{baseUrl, values, options}`; `baseUrl` is `http://127.0.0.1:11470/`; `values` includes `serverVersion` (the app's version name), `appPath`, `cacheRoot`, `cacheSize`, `btMaxConnections`, `btHandshakeTimeout`, `btRequestTimeout`, `btDownloadSpeedSoftLimit`, `btDownloadSpeedHardLimit`, `btMinPeersForStable`, `remoteHttps`, `transcodeProfile`, `proxyStreamsEnabled` |
| POST | `/settings` | JSON body up to 16 KiB, `{success: true}`. `cacheSize` (disk budget for idle torrent data; `null` is unlimited, `0` deletes after idle) and `btMaxConnections` take effect; the other profile numbers are stored and echoed. A rejected update makes the core mark the server offline for the session, so this route must not fail on valid input. |
| GET | `/network-info` | `{availableInterfaces: []}`. Empty on purpose: the server is loopback-only, and listing `127.0.0.1` would let a signed-in user pick it as a remote HTTPS endpoint. |
| GET | `/device-info` | `{availableHardwareAccelerations: []}` |
| GET | `/casting` | `[]` |
| GET | `/heartbeat` | `{success: true}`. On iOS, `/heartbeat` and `GET /settings` also carry an `X-Stremapk-Server: <version>` response header, which the iOS native port check requires so a foreign app on 11470 is not mistaken for this server; it is a response header only, so the page's own requests are unchanged. |
| GET | `/local-addon/manifest.json` | Manifest of the default "Local Files" addon (`org.stremio.local` 1.10.0, same resources as the descriptor bundled in stremio-core). This client does not search device files. |
| GET | `/local-addon/stream/{type}/{id}.json` | `{streams: []}`, so the default addon is a valid addon with no results instead of a 404 on every details page. Other `/local-addon/` paths are `404`. |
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
  "subtitlesLanguage": "eng",
  "requestHeaders": {"Referer": "https://…"},
  "contentType": "application/vnd.apple.mpegurl"
}
```

When the core player model is ready, `player.stream.content.url` is already the
local streaming URL (for torrents) and is the preferred `url` value; direct
streams use `stream.url` unchanged. `player.subtitles` is a flat array of
`{lang, url, id, origin}` when ready. Start position is milliseconds. The native
player never contacts addons.

`requestHeaders` and `contentType` come from the stream's
`behaviorHints.proxyHeaders` (`request`, and `response["content-type"]`); both are
optional and sent only for non-torrent streams. Upstream routes such streams
through the streaming server's `/proxy/d=<stream origin>&h=…` route; this client
has no proxy, so the native player applies the headers itself with the same scope:

- `PlayerPayload.parse` keeps string members whose name is an RFC 9110 token of at
  most 64 characters and whose value (trimmed) is at most 2048 characters of
  visible ASCII, space or tab (no CR, LF or other control characters). It drops
  `Host`, `Content-Length`, `Content-Encoding`, `Transfer-Encoding`, `Connection`,
  `Keep-Alive`, `TE`, `Trailer`, `Upgrade`, `Expect`, `Range`, `If-Range`,
  `Accept-Encoding`, every `Proxy-*` name and `X-Stremapk-Key` (any case), and a
  repeated name after its first use. At most 16 headers and 8192 name+value
  characters are kept, in input order.
- A request carries them only while every hop, the URL asked for and each
  redirect target, has the stream URL's origin (scheme, host and port). Segments
  and playlists on that origin get them; other hosts, a redirect away from the
  origin (and anything after it), subtitle URLs and loopback hosts, including
  this streaming server, never do. An addon `User-Agent` replaces the player's.

Stream type: an HLS or DASH `contentType`, then a URL path ending in
`.m3u8`/`.m3u`/`.mpd` (or a query such as `format=m3u8`, `type=dash`), selects the
adaptive source; anything else starts progressive with no extra request. If the
progressive source finds no known container, the player retries once as HLS or
DASH according to the response `Content-Type` (HLS or DASH type; XML means DASH;
text, `application/octet-stream` or none means HLS). Torrent streams are always
progressive.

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
- Settings > Streaming shows the server URL list, cache size and torrent profile
  only; the remote HTTPS endpoint, remote URL, caching drive and transcoding
  profile rows and their search entries are removed, because this server is
  loopback-only and has no transcoder.
- Offer Torrentio once per account on the Board (`src/App/TorrentioPrompt.js`,
  mounted in `src/App/App.js`). Nothing is fetched from `torrentio.strem.fun` and
  nothing is installed until the user taps Install; that fetches
  `https://torrentio.strem.fun/manifest.json` and dispatches `InstallAddon`.
  The answer is kept in `localStorage` as `stremapk.torrentio.choice.<account>`.
  An installed Torrentio, or a `stremapk.torrentio.seen.<account>` left by a
  version that installed it automatically, also suppresses the offer.
- Theme is appended via `src/App/styles.less` or an imported `theme.less`; font
  files live in `src/assets/fonts/` and the APK web assets.
- Do not change core logic, addon protocol, or the bridge contract.

## 5. Downloads

The player's Download button starts `download.StreamDownloadService`, a foreground
service with type `dataSync`. It reads `payload.url` through
`player.StreamDataSources`, the player's own HTTP stack: the stream key for the
local streaming server, and addon headers only on the stream origin. After an
interrupted read it resumes with `Range` from the bytes already written.
Progressive streams only: HLS, DASH and live streams are refused. On Android 10+
the file is written through MediaStore to `Download/Stremapk`; on Android 8-9 to
the app's external `Download` folder. One download runs at a time.

A tap on the "Download complete" notification opens the file in an app the user picks
(Android 10+). "Download failed" offers Retry, which starts the same request from the
beginning; its intent carries the payload without subtitles, trackers and poster.
