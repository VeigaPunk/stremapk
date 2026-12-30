// Copyright (C) 2017-2023 Smart code 203358507
// Modified for Stremapk on 2026-11-29: the web player is replaced by a bridge to the
// native Media3/ExoPlayer screen (window.StremioNative, see docs/contract.md).
// The route stays mounted while native playback runs so the core Player model
// stays loaded and receives TimeChanged/Ended from the native side. GPL-2.0.
// Modified for Stremapk on 2026-11-29: streams the core routes through the
// streaming server's /proxy (behaviorHints.proxyHeaders) are passed to the native
// player as the direct URL plus request headers and a content type hint.

const React = require('react');
const { useParams, useNavigate } = require('react-router');
const { default: Icon } = require('@stremio/stremio-icons/react');
const { useProfile, withCoreSuspender } = require('stremio/common');
const { Button } = require('stremio/components');
const { default: toPath } = require('stremio-router/toPath');
const { useGoBack } = require('stremio-router');
const usePlayer = require('./usePlayer');
const styles = require('./PlayerBridge.less');

const STREAMING_SERVER_URL = 'http://127.0.0.1:11470';
// Grace period after the stream and meta resolve, so subtitle addons can answer.
const SUBTITLES_SETTLE_MS = 1200;
// Never wait longer than this for metadata (title/poster) before launching.
const META_TIMEOUT_MS = 4000;

const isHttpUrl = (url) => typeof url === 'string' && /^https?:\/\//i.test(url);

const trackersFromSources = (sources) => {
    if (!Array.isArray(sources)) {
        return [];
    }
    return sources
        .filter((source) => typeof source === 'string' && source.startsWith('tracker:'))
        .map((source) => source.slice('tracker:'.length));
};

const parseMagnet = (url) => {
    if (typeof url !== 'string' || !url.startsWith('magnet:?')) {
        return null;
    }
    const params = new URLSearchParams(url.slice('magnet:?'.length));
    const btih = params.getAll('xt').find((xt) => /^urn:btih:/i.test(xt));
    return btih ? { infoHash: btih.slice('urn:btih:'.length).toLowerCase(), trackers: params.getAll('tr') } : null;
};

const torrentUrl = (infoHash, fileIdx, trackers, filename) => {
    const query = new URLSearchParams();
    trackers.forEach((tracker) => query.append('tr', tracker));
    if (typeof fileIdx !== 'number' && typeof filename === 'string') {
        query.append('f', filename);
    }
    const search = query.toString();
    return `${STREAMING_SERVER_URL}/${infoHash}/${typeof fileIdx === 'number' ? fileIdx : -1}${search ? `?${search}` : ''}`;
};

const withTrackers = (url, trackers) => {
    if (trackers.length === 0 || /[?&]tr=/.test(url)) {
        return url;
    }
    const query = new URLSearchParams();
    trackers.forEach((tracker) => query.append('tr', tracker));
    const separator = url.includes('?') ? (url.endsWith('?') || url.endsWith('&') ? '' : '&') : '?';
    return `${url}${separator}${query.toString()}`;
};

const subtitleTracks = (lists) => {
    const seen = new Set();
    return lists.flat().reduce((tracks, track) => {
        if (track && isHttpUrl(track.url) && !seen.has(track.url)) {
            seen.add(track.url);
            tracks.push({
                url: track.url,
                lang: typeof track.lang === 'string' ? track.lang : 'und',
                label: track.label || track.lang || '',
            });
        }
        return tracks;
    }, []);
};

// Upstream plays streams with behaviorHints.proxyHeaders through the streaming
// server's /proxy route, and the core already rewrites their URL to
// `/proxy/d=<origin>&h=<name>:<value>&r=<name>:<value><path><search>`. This server
// has no proxy: the native player gets the direct URL and applies the request
// headers itself (docs/contract.md §2).
const PROXY_PREFIX = `${STREAMING_SERVER_URL}/proxy/`;

const headerPairs = (values) => Object.fromEntries(values
    .map((value) => {
        const colon = value.indexOf(':');
        return colon > 0 ? [value.slice(0, colon), value.slice(colon + 1)] : null;
    })
    .filter((pair) => pair !== null));

const parseProxyUrl = (url) => {
    if (typeof url !== 'string' || !url.startsWith(PROXY_PREFIX)) {
        return null;
    }
    const rest = url.slice(PROXY_PREFIX.length);
    const slash = rest.indexOf('/');
    const options = new URLSearchParams(slash === -1 ? rest : rest.slice(0, slash));
    const origin = options.get('d');
    if (!isHttpUrl(origin)) {
        return null;
    }
    return {
        url: `${origin.replace(/\/+$/, '')}${slash === -1 ? '/' : rest.slice(slash)}`,
        proxyHeaders: { request: headerPairs(options.getAll('h')), response: headerPairs(options.getAll('r')) },
    };
};

const requestHeaders = (proxyHeaders) => {
    const request = proxyHeaders?.request;
    if (request === null || typeof request !== 'object' || Array.isArray(request)) {
        return {};
    }
    return Object.fromEntries(Object.entries(request).filter(([, value]) => typeof value === 'string'));
};

const contentTypeHint = (proxyHeaders) => {
    const response = proxyHeaders?.response;
    if (response === null || typeof response !== 'object') {
        return null;
    }
    const entry = Object.entries(response).find(([name, value]) => name.toLowerCase() === 'content-type' && typeof value === 'string');
    return entry ? entry[1] : null;
};

const pad = (value) => String(value).padStart(2, '0');

// Returns { payload } for the native player, { externalUrl } for streams it
// cannot play, or null when the stream has nothing playable.
const buildLaunch = (player, settings) => {
    const stream = player.stream?.type === 'Ready' ? player.stream.content : player.selected.stream;
    const selected = player.selected.stream;
    const meta = player.metaItem?.type === 'Ready' ? player.metaItem.content : null;
    const magnet = parseMagnet(stream.url);
    // Core serializes torrent sources as `announce`; raw addon streams use `sources`.
    const trackers = trackersFromSources(stream.announce ?? stream.sources ?? selected.announce ?? selected.sources).concat(magnet?.trackers ?? []);
    const infoHash = typeof stream.infoHash === 'string' ? stream.infoHash.toLowerCase() : magnet?.infoHash ?? null;
    const fileIdx = typeof stream.fileIdx === 'number' ? stream.fileIdx : null;
    const filename = stream.behaviorHints?.filename ?? selected.behaviorHints?.filename;
    const proxied = infoHash === null ? parseProxyUrl(stream.url) : null;
    const proxyHeaders = proxied?.proxyHeaders ?? stream.behaviorHints?.proxyHeaders ?? selected.behaviorHints?.proxyHeaders;

    let url = null;
    if (proxied !== null) {
        url = proxied.url;
    } else if (isHttpUrl(stream.url)) {
        // Core already resolved torrents to the local streaming server URL.
        url = infoHash !== null && stream.url.startsWith(STREAMING_SERVER_URL) ? withTrackers(stream.url, trackers) : stream.url;
    } else if (infoHash !== null) {
        url = torrentUrl(infoHash, fileIdx, trackers, filename);
    }

    if (url === null) {
        if (isHttpUrl(stream.externalUrl)) {
            return { externalUrl: stream.externalUrl };
        }
        if (typeof stream.ytId === 'string') {
            return { externalUrl: `https://www.youtube.com/watch?v=${encodeURIComponent(stream.ytId)}` };
        }
        return null;
    }

    const videoId = player.selected.streamRequest?.path?.id ?? null;
    const video = meta !== null && videoId !== null ? meta.videos.find(({ id }) => id === videoId) : null;
    const series = player.seriesInfo;
    const subtitle = series ?
        `S${pad(series.season)}E${pad(series.episode)}${video?.title ? ` · ${video.title}` : ''}`
        :
        meta?.releaseInfo ?? '';
    const sameVideo = player.libraryItem !== null && videoId !== null && player.libraryItem.state.video_id === videoId;

    return {
        payload: {
            url,
            title: meta?.name ?? player.title ?? stream.name ?? '',
            subtitle,
            poster: meta?.poster ?? meta?.background ?? stream.thumbnail ?? null,
            startPositionMs: sameVideo ? Math.max(0, Math.round(player.libraryItem.state.timeOffset ?? 0)) : 0,
            isTorrent: infoHash !== null,
            infoHash,
            fileIdx,
            trackers,
            subtitles: subtitleTracks([player.subtitles ?? [], stream.subtitles ?? selected.subtitles ?? []]),
            audioLanguage: settings?.audioLanguage ?? null,
            subtitlesLanguage: settings?.subtitlesLanguage ?? null,
            requestHeaders: infoHash === null ? requestHeaders(proxyHeaders) : {},
            contentType: infoHash === null ? contentTypeHint(proxyHeaders) : null,
        }
    };
};

const native = () => {
    const bridge = window.StremioNative;
    return bridge && typeof bridge.play === 'function' ? bridge : null;
};

const Player = () => {
    const { stream, streamTransportUrl, metaTransportUrl, type, id, videoId } = useParams();
    const urlParams = React.useMemo(() => ({
        stream,
        streamTransportUrl,
        metaTransportUrl,
        type,
        id,
        videoId
    }), [stream, streamTransportUrl, metaTransportUrl, type, id, videoId]);
    const navigate = useNavigate();
    const goBack = useGoBack();
    const profile = useProfile();
    const settingsRef = React.useRef(profile.settings);
    settingsRef.current = profile.settings;
    const [player, , , , , , , nextVideo] = usePlayer(urlParams);
    const [error, setError] = React.useState(null);
    const [attempt, setAttempt] = React.useState(0);
    const playerRef = React.useRef(player);
    playerRef.current = player;
    const launchedRef = React.useRef(null);

    const streamReady = player.selected !== null && player.stream?.type === 'Ready';
    const streamError = player.stream?.type === 'Err' ? player.stream.content : null;
    const metaSettled = player.metaItem === null || player.metaItem.type !== 'Loading';
    const launchKey = `${stream}:${attempt}`;

    const launch = React.useCallback(() => {
        const current = playerRef.current;
        if (current.selected === null) {
            return;
        }
        launchedRef.current = launchKey;
        const launchTarget = buildLaunch(current, settingsRef.current);
        const bridge = native();
        if (launchTarget === null) {
            setError('This stream has no playable URL.');
        } else if (bridge === null) {
            setError('Native player is not available in this build.');
        } else if (launchTarget.externalUrl) {
            bridge.openExternal(launchTarget.externalUrl);
            goBack();
        } else {
            try {
                bridge.play(JSON.stringify(launchTarget.payload));
            } catch (playError) {
                console.error('StremioNative.play failed', playError);
                setError(playError?.message || 'Could not open the player.');
            }
        }
    }, [launchKey, goBack]);

    React.useEffect(() => {
        if (!streamReady || error !== null || launchedRef.current === launchKey) {
            return;
        }
        const timeout = setTimeout(launch, metaSettled ? SUBTITLES_SETTLE_MS : META_TIMEOUT_MS);
        return () => clearTimeout(timeout);
    }, [streamReady, metaSettled, error, launchKey, launch]);

    React.useEffect(() => {
        if (streamError !== null) {
            setError(typeof streamError === 'string' ? streamError : streamError?.message ?? 'Stream failed to load.');
        }
    }, [streamError]);

    React.useEffect(() => {
        const onClosed = () => {
            goBack();
        };
        const onEnded = () => {
            if (!profile.settings.bingeWatching) {
                return;
            }
            const deepLinks = playerRef.current.nextVideo?.deepLinks;
            const next = deepLinks?.player ?? deepLinks?.metaDetailsStreams;
            if (!next) {
                return;
            }
            nextVideo();
            navigate(toPath(next), { replace: true });
        };
        const onError = (event) => {
            setError(event.detail?.message || 'The player could not start.');
        };
        window.addEventListener('stremapk:player-closed', onClosed);
        window.addEventListener('stremapk:player-ended', onEnded);
        window.addEventListener('stremapk:play-error', onError);
        return () => {
            window.removeEventListener('stremapk:player-closed', onClosed);
            window.removeEventListener('stremapk:player-ended', onEnded);
            window.removeEventListener('stremapk:play-error', onError);
        };
    }, [profile.settings.bingeWatching, nextVideo, navigate, goBack]);

    const retry = React.useCallback(() => {
        setError(null);
        setAttempt((value) => value + 1);
    }, []);

    const meta = player.metaItem?.type === 'Ready' ? player.metaItem.content : null;
    const title = meta?.name ?? player.title ?? '';

    return (
        <div className={styles['player-bridge']}>
            <Button className={styles['back-button']} title={'Back'} tabIndex={-1} onClick={goBack}>
                <Icon className={styles['icon']} name={'chevron-back'} />
            </Button>
            <div className={styles['status']} role={'status'} aria-live={'polite'}>
                {title ? <div className={styles['title']}>{title}</div> : null}
                {
                    error === null ?
                        <div className={styles['message']}>
                            <span className={styles['spinner']} aria-hidden={true} />
                            Opening player...
                        </div>
                        :
                        <React.Fragment>
                            <div className={styles['error']}>{error}</div>
                            <Button className={styles['retry-button']} onClick={retry}>Retry</Button>
                        </React.Fragment>
                }
            </div>
        </div>
    );
};

const PlayerFallback = () => (
    <div className={styles['player-bridge']} />
);

module.exports = withCoreSuspender(Player, PlayerFallback);
