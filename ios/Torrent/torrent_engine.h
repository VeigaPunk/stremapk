// The torrent engine behind the loopback server, as plain C so that Swift can call it.
// A port of android/app/src/main/java/dev/veigapunk/stremapk/server/TorrentEngine.kt.
#ifndef STREMAPK_TORRENT_ENGINE_H
#define STREMAPK_TORRENT_ENGINE_H

#ifdef __cplusplus
extern "C" {
#endif

typedef struct st_engine st_engine;
typedef struct st_stream st_stream;

/// Non-zero once the HTTP client that waits for this data hung up.
typedef int (*st_closed_fn)(void *context);

/// `code` is an HTTP status, or 0 when the client went away and there is nobody to answer.
typedef struct {
    int code;
    char reason[200];
} st_failure;

/// Empties `root`, which belongs to the engine alone, and starts the one session.
/// `cache_bytes` below zero means no limit. NULL when the session cannot start.
st_engine *st_engine_start(const char *root, int connections, long long cache_bytes);
void st_engine_apply(st_engine *engine, int connections, long long cache_bytes);
/// Pauses torrents nobody read for 15 seconds and trims the cache. Non-zero while one is still warm.
int st_engine_pause_idle(st_engine *engine);
/// After iOS closed the sockets of a suspended app: listen again and announce again.
void st_engine_wake(st_engine *engine);
/// Every stream must be closed first.
void st_engine_stop(st_engine *engine);

/// Adds or reuses the torrent and waits for its file list. NULL with `failure` filled in otherwise.
/// `index` -1 takes the largest file whose path contains all of `includes`.
st_stream *st_stream_open(st_engine *engine, const char *hash, int index,
                          const char *const *trackers, int tracker_count,
                          const char *const *includes, int include_count,
                          st_closed_fn closed, void *context, st_failure *failure);
long long st_stream_size(const st_stream *stream);
const char *st_stream_path(const st_stream *stream);
/// Names the bytes that will be read, first and last included.
void st_stream_range(st_stream *stream, long long first, long long last);
/// Waits for data at `position` and copies up to `capacity` bytes. -1 with `failure` filled in otherwise.
long st_stream_read(st_stream *stream, long long position, void *buffer, long capacity,
                    st_closed_fn closed, void *context, st_failure *failure);
void st_stream_close(st_stream *stream);

#ifdef __cplusplus
}
#endif
#endif
