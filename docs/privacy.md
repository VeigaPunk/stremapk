# Privacy and network behavior

What Stremapk 0.5.1 contacts, and when. Stremapk has no servers of its own. These are findings from the source at the pinned revisions, not a packet capture.

## Who the app talks to

| Recipient | When | What it receives |
|---|---|---|
| Stremio API, `api.strem.io` | Sign-in, library and addon sync, catalogs from the default addons | Your account requests, as in the official app. [Stremio's privacy policy](https://www.stremio.com/privacy) applies. |
| Stremio API, `POST /api/events` | Every 30 seconds while signed in, if events are queued | Usage events linked to your account and installation: navigation, addon installs and removals, library and playback state. Source: [env.rs](https://github.com/Stremio/stremio-core/blob/9d3dee7f58f5a8931039d220a27c4590769231c8/stremio-core-web/src/env.rs#L73-L253), [analytics.rs](https://github.com/Stremio/stremio-core/blob/9d3dee7f58f5a8931039d220a27c4590769231c8/src/analytics.rs#L90-L170). |
| Stremio API, `/config`, `/api/getGeo`, `/api/configEvents` | Signed in or guest | Remote configuration, and events when a Stremio notification or experiment is shown or used. Source: [update_remote_config.rs](https://github.com/Stremio/stremio-core/blob/9d3dee7f58f5a8931039d220a27c4590769231c8/src/models/ctx/update_remote_config.rs#L273-L419). |
| Stremio API, `POST /api/seekLog` | Signed in or guest, for some series episodes after seeking | Video hash, item ID, hashed stream name, duration and seek intervals. Source: [player.rs](https://github.com/Stremio/stremio-core/blob/9d3dee7f58f5a8931039d220a27c4590769231c8/src/models/player.rs#L1628-L1694). |
| Torrentio, `torrentio.strem.fun` | Only if you accept the one-time offer or add it yourself: the app downloads `https://torrentio.strem.fun/manifest.json` and installs the addon. After that, whenever you open a title. | The manifest request, then the type and ID of each title you open. When signed in, the installed addon is synced to your Stremio account. Torrentio is a community addon, not part of Stremio or Stremapk. |
| Other addons | When you browse or open a title | The catalog, search and stream requests you make through that addon. |
| Stream and subtitle hosts | When you play a stream | The native player requests the stream you picked (with its HLS/DASH segments) and at most one external subtitle at a time, with the User-Agent `Stremapk/<version>`. The Download button requests the same stream URL again, with the same headers, to save it. |
| BitTorrent trackers, DHT nodes and peers | The BitTorrent session and its DHT start with the app; trackers and peers of a torrent are contacted while you play it. | Your IP address, and for a torrent you play its info-hash. Pieces may be uploaded to peers, without a rate cap, while the stream is in use and for about 15 seconds after. |

There is no switch for the usage reporting: it is built into Stremio's core, which Stremapk builds unmodified. Guest mode stops `/api/events`, not the other reports. Sentry error reporting in Stremio Web is not initialized because the build sets no DSN.

## Torrents

DHT bootstrap uses `dht.libtorrent.org`, `router.bittorrent.com`, `router.utorrent.com` and `dht.transmissionbt.com` ([libtorrent4j](https://github.com/aldenml/libtorrent4j/blob/v2.1.0-39/src/main/java/org/libtorrent4j/SessionManager.java#L1137-L1145)). Streams without trackers use `tracker.opentrackr.org` and `open.demonii.com`. Peer connections use TCP and uTP on OS-assigned ports on all interfaces. UPnP, NAT-PMP and local peer discovery are off. A torrent is paused about 15 seconds after its last request; when every torrent is idle the DHT stops. See [TorrentEngine.kt](../android/app/src/main/java/dev/veigapunk/stremapk/server/TorrentEngine.kt).

## The local server

The streaming server listens on `127.0.0.1:11470` only. It refuses requests whose `Origin` is not the app or whose `Host` is not loopback, and torrent data needs a per-launch key that only the built-in player sends. Other apps on the device can still reach its settings endpoints. Details: [contract](contract.md).

## On the device

- Permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `WAKE_LOCK` (player network wake mode), `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_DATA_SYNC` (a download keeps running after you leave the player) and `POST_NOTIFICATIONS` (download progress; optional, asked on the first download). No location or storage permission.
- Downloads are saved to `Download/Stremapk` (Android 10+; on Android 8-9 to the app's own external `Download` folder), one at a time. HLS, DASH and live streams cannot be downloaded. A torrent download keeps its swarm active until it finishes or is cancelled.
- Your Stremio account key and profile live in the WebView's private storage. Cloud backup and device-to-device transfer exclude them ([rules](../android/app/src/main/res/xml/data_extraction_rules.xml)).
- The player remembers its picture size and subtitle text size in the app's private preferences.
- Torrent data is cached in the app's private cache, cleared at startup and trimmed to the Settings > Streaming cache size (default 2 GiB) when torrents go idle.
- Android System WebView keeps its default Safe Browsing and may contact Google services on devices that have them. WebView usage metrics are opted out.

## The iPhone app

The iPhone app contacts the same services for the same reasons. Its local server listens on `127.0.0.1` only, video goes through VLC's network stack, and HTTPS trackers are never contacted. See [`ios/`](../ios).
