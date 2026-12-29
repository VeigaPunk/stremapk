#include "torrent_engine.h"

#include <algorithm>
#include <atomic>
#include <cctype>
#include <cerrno>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <filesystem>
#include <memory>
#include <mutex>
#include <set>
#include <string>
#include <thread>
#include <vector>

#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

#include <libtorrent/add_torrent_params.hpp>
#include <libtorrent/alert.hpp>
#include <libtorrent/announce_entry.hpp>
#include <libtorrent/download_priority.hpp>
#include <libtorrent/file_storage.hpp>
#include <libtorrent/magnet_uri.hpp>
#include <libtorrent/posix_disk_io.hpp>
#include <libtorrent/session.hpp>
#include <libtorrent/session_params.hpp>
#include <libtorrent/settings_pack.hpp>
#include <libtorrent/torrent_flags.hpp>
#include <libtorrent/torrent_handle.hpp>
#include <libtorrent/torrent_info.hpp>
#include <libtorrent/torrent_status.hpp>

namespace {

using Clock = std::chrono::steady_clock;
using std::chrono::milliseconds;
using std::chrono::seconds;

constexpr int kHandshakeSeconds = 10;
constexpr int kRequestSeconds = 10;
constexpr seconds kMetadataTime{35};
constexpr seconds kNudgeTime{3};
constexpr seconds kReadTime{20};
constexpr seconds kIdleTime{15};
constexpr std::size_t kMaxTorrents = 4;
constexpr std::size_t kMaxTrackers = 128;

// Announced to only when a stream carries no trackers of its own (see docs/fdroid.md).
char const *const kDefaultTrackers[] = {
    "udp://tracker.opentrackr.org:1337/announce",
    "udp://open.demonii.com:1337/announce",
};

struct Failure {
    int code;
    std::string reason;
};

struct Entry {
    std::string hash;
    lt::torrent_handle handle;
    std::string dir;
    std::set<std::string> trackers;
    int users = 0;
    bool warm = false;
    Clock::time_point idle_since{};
    unsigned long long used = 0;
};

void report(st_failure *out, Failure const &failure) {
    if (!out) return;
    out->code = failure.code;
    std::snprintf(out->reason, sizeof out->reason, "%s", failure.reason.c_str());
}

bool contains_ignoring_case(std::string const &text, std::string const &part) {
    return std::search(text.begin(), text.end(), part.begin(), part.end(), [](unsigned char a, unsigned char b) {
        return std::tolower(a) == std::tolower(b);
    }) != text.end();
}

// Best effort: one undeletable file must not keep the engine from starting. Does not follow links.
void clear_directory(std::string const &path) {
    std::error_code ignored;
    for (std::filesystem::directory_iterator it(path, ignored), end; !ignored && it != end; it.increment(ignored)) {
        std::error_code failed;
        std::filesystem::remove_all(it->path(), failed);
    }
}

// Only what the session needs from the handle calls that throw once a torrent is gone.
template <typename F> void quietly(F action) {
    try { action(); } catch (std::exception const &) { }
}

} // namespace

struct st_engine {
    std::string root;
    std::unique_ptr<lt::session> session;
    std::mutex lock;
    std::vector<std::shared_ptr<Entry>> entries;
    long long cache_bytes = -1;
    unsigned long long uses = 0;
    unsigned long long directories = 0;

    void remove(std::shared_ptr<Entry> const &entry) {
        entries.erase(std::remove(entries.begin(), entries.end(), entry), entries.end());
        quietly([&] {
            if (entry->handle.is_valid()) session->remove_torrent(entry->handle, lt::session::delete_files);
        });
    }

    std::shared_ptr<Entry> acquire(std::string const &hash, std::vector<std::string> const &trackers) {
        std::lock_guard<std::mutex> guard(lock);
        std::shared_ptr<Entry> entry;
        for (auto const &known : entries) if (known->hash == hash) entry = known;
        if (entry && entry->users == 0) {
            // A torrent that hit a storage or transport error stays broken; start it afresh.
            bool broken = !entry->handle.is_valid();
            if (!broken) {
                try { broken = bool(entry->handle.status().errc); } catch (std::exception const &) { broken = true; }
            }
            if (broken) {
                remove(entry);
                entry = nullptr;
            }
        }
        if (!entry) {
            if (entries.size() >= kMaxTorrents) {
                std::shared_ptr<Entry> idle;
                for (auto const &known : entries) if (known->users == 0 && (!idle || known->used < idle->used)) idle = known;
                if (!idle) throw Failure{503, "Too many active torrents"};
                remove(idle);
            }
            lt::error_code error;
            lt::add_torrent_params params = lt::parse_magnet_uri("magnet:?xt=urn:btih:" + hash, error);
            if (error) throw Failure{400, "Invalid info hash"};
            entry = std::make_shared<Entry>();
            entry->hash = hash;
            entry->dir = root + "/" + hash + "-" + std::to_string(++directories);
            std::error_code made;
            std::filesystem::create_directories(entry->dir, made);
            if (made) throw Failure{503, "No room for the torrent"};
            params.save_path = entry->dir;
            if (trackers.empty()) entry->trackers.insert(std::begin(kDefaultTrackers), std::end(kDefaultTrackers));
            else entry->trackers.insert(trackers.begin(), trackers.end());
            params.trackers = trackers.empty()
                ? std::vector<std::string>(std::begin(kDefaultTrackers), std::end(kDefaultTrackers)) : trackers;
            params.flags &= ~(lt::torrent_flags::auto_managed | lt::torrent_flags::paused);
            params.flags |= lt::torrent_flags::sequential_download | lt::torrent_flags::upload_mode;
            entry->handle = session->add_torrent(std::move(params), error);
            if (error || !entry->handle.is_valid()) throw Failure{503, "Could not add torrent"};
            entries.push_back(entry);
        }
        for (auto const &url : trackers) {
            if (entry->trackers.size() < kMaxTrackers && entry->trackers.insert(url).second) {
                quietly([&] { entry->handle.add_tracker(lt::announce_entry(url)); });
            }
        }
        entry->used = ++uses;
        if (entry->users++ == 0) {
            entry->warm = false;
            quietly([&] { entry->handle.resume(); });
        }
        return entry;
    }

    void release(std::shared_ptr<Entry> const &entry) {
        std::lock_guard<std::mutex> guard(lock);
        if (--entry->users == 0) {
            quietly([&] { entry->handle.clear_piece_deadlines(); });
            // A player's next byte-range probe often follows immediately. Keep its swarm warm.
            entry->warm = true;
            entry->idle_since = Clock::now();
        }
    }

    // Idle torrents, least recently used first, until what is left fits the budget.
    void evict_over_budget() {
        if (cache_bytes < 0) return;
        auto order = entries;
        std::sort(order.begin(), order.end(), [](auto const &a, auto const &b) { return a->used < b->used; });
        std::vector<long long> sizes;
        long long total = 0;
        for (auto const &entry : order) {
            long long done = 0;
            quietly([&] { done = entry->handle.status().total_done; });
            sizes.push_back(done);
            total += done;
        }
        for (std::size_t i = 0; i < order.size(); ++i) {
            if (cache_bytes > 0 && total <= cache_bytes) break;
            if (order[i]->users != 0 || order[i]->warm) continue;
            remove(order[i]);
            total -= sizes[i];
        }
    }

    // Everything outside first...last waits, so that a jump into the file does not fill the gap
    // before it first. Another reader of the same torrent goes on through its piece deadlines,
    // which bring their pieces back. (Android uses libtorrent 2.1's sequential range for this.)
    void select(std::shared_ptr<Entry> const &entry, int first, int last, int count) {
        std::lock_guard<std::mutex> guard(lock);
        std::vector<lt::download_priority_t> priorities(std::size_t(count), lt::dont_download);
        std::fill(priorities.begin() + first, priorities.begin() + last + 1, lt::default_priority);
        entry->handle.prioritize_pieces(priorities);
        // Metadata came in upload mode: filtering out *all* files at magnet-add time marks the
        // torrent finished and can disconnect the only peer before the requested file is known.
        entry->handle.unset_flags(lt::torrent_flags::upload_mode);
    }
};

struct st_stream {
    st_engine *engine = nullptr;
    std::shared_ptr<Entry> entry;
    std::shared_ptr<lt::torrent_info const> info;
    int index = 0;
    std::string path;
    std::string file;
    long long size = 0;
    long long last = -1;
    int scheduled_through = -1;
    int descriptor = -1;

    int piece(long long position) const {
        auto const offset = info->files().file_offset(lt::file_index_t{index});
        return int((offset + position) / info->piece_length());
    }
};

namespace {

void wait_for_data(Entry const &entry, Clock::time_point deadline, char const *reason, st_closed_fn closed, void *context) {
    // A player that seeks closes its connection; stop holding the lease and a worker for it.
    if (closed && closed(context)) throw Failure{0, "Client closed the connection"};
    if (!entry.handle.is_valid()) throw Failure{503, "Torrent no longer available"};
    lt::torrent_status status = entry.handle.status({});
    if (status.errc) throw Failure{503, "Torrent storage or transport error"};
    if (Clock::now() >= deadline) {
        throw Failure{503, status.num_peers == 0 ? std::string(reason) + " (no connected peers)" : std::string(reason)};
    }
    std::this_thread::sleep_for(milliseconds(100));
}

int choose_file(lt::file_storage const &files, int index, std::vector<std::string> const &includes) {
    auto candidate = [&](int i) -> long long {
        lt::file_index_t const file{i};
        if (files.pad_file_at(file) || (files.file_flags(file) & lt::file_storage::flag_symlink)) return -1;
        std::string const path = files.file_path(file);
        for (auto const &part : includes) if (!contains_ignoring_case(path, part)) return -1;
        return files.file_size(file);
    };
    int const count = files.num_files();
    if (index != -1) {
        if (index >= 0 && index < count && candidate(index) >= 0) return index;
        throw Failure{404, "File index does not match a streamable file"};
    }
    int best = -1;
    long long largest = -1;
    for (int i = 0; i < count; ++i) {
        long long const size = candidate(i);
        if (size > largest) { best = i; largest = size; }
    }
    if (best < 0) throw Failure{404, "No matching file in torrent"};
    return best;
}

lt::settings_pack limits(int connections) {
    lt::settings_pack pack;
    pack.set_int(lt::settings_pack::connections_limit, connections);
    return pack;
}

std::vector<std::string> strings(char const *const *items, int count) {
    std::vector<std::string> out;
    for (int i = 0; i < count; ++i) if (items[i]) out.emplace_back(items[i]);
    return out;
}

} // namespace

st_engine *st_engine_start(const char *root, int connections, long long cache_bytes) {
    try {
        auto engine = std::make_unique<st_engine>();
        engine->root = root;
        engine->cache_bytes = cache_bytes;
        clear_directory(engine->root);
        std::filesystem::create_directories(engine->root);
        lt::settings_pack pack = limits(connections);
        pack.set_str(lt::settings_pack::listen_interfaces, "0.0.0.0:0,[::]:0");
        pack.set_bool(lt::settings_pack::enable_dht, true);
        // A phone on someone else's network must not open router port mappings, and
        // must not multicast the info-hashes it streams to everyone on the LAN.
        pack.set_bool(lt::settings_pack::enable_upnp, false);
        pack.set_bool(lt::settings_pack::enable_natpmp, false);
        pack.set_bool(lt::settings_pack::enable_lsd, false);
        pack.set_bool(lt::settings_pack::close_redundant_connections, false);
        pack.set_int(lt::settings_pack::handshake_timeout, kHandshakeSeconds);
        pack.set_int(lt::settings_pack::request_timeout, kRequestSeconds);
        pack.set_int(lt::settings_pack::stop_tracker_timeout, 1);
        pack.set_str(lt::settings_pack::dht_bootstrap_nodes, "dht.libtorrent.org:25401,router.bittorrent.com:6881,"
                     "router.utorrent.com:6881,dht.transmissionbt.com:6881");
        pack.set_int(lt::settings_pack::alert_mask, 0);
        lt::session_params params(std::move(pack));
        params.disk_io_constructor = lt::posix_disk_io_constructor;
        engine->session = std::make_unique<lt::session>(std::move(params));
        return engine.release();
    } catch (std::exception const &) {
        return nullptr;
    }
}

void st_engine_apply(st_engine *engine, int connections, long long cache_bytes) {
    std::lock_guard<std::mutex> guard(engine->lock);
    engine->cache_bytes = cache_bytes;
    quietly([&] { engine->session->apply_settings(limits(connections)); });
    engine->evict_over_budget();
}

int st_engine_pause_idle(st_engine *engine) {
    std::lock_guard<std::mutex> guard(engine->lock);
    bool paused = false;
    bool warm = false;
    for (auto const &entry : engine->entries) {
        if (!entry->warm) continue;
        if (Clock::now() - entry->idle_since >= kIdleTime) {
            quietly([&] { entry->handle.pause(); });
            entry->warm = false;
            paused = true;
        } else {
            warm = true;
        }
    }
    if (paused) engine->evict_over_budget();
    return warm ? 1 : 0;
}

void st_engine_wake(st_engine *engine) {
    std::lock_guard<std::mutex> guard(engine->lock);
    quietly([&] { engine->session->reopen_network_sockets(); });
    for (auto const &entry : engine->entries) {
        if (entry->users > 0) quietly([&] { entry->handle.force_reannounce(); });
    }
}

void st_engine_stop(st_engine *engine) {
    if (!engine) return;
    std::string const root = engine->root;
    delete engine;
    clear_directory(root);
}

st_stream *st_stream_open(st_engine *engine, const char *hash, int index,
                          const char *const *trackers, int tracker_count,
                          const char *const *includes, int include_count,
                          st_closed_fn closed, void *context, st_failure *failure) {
    std::shared_ptr<Entry> entry;
    try {
        entry = engine->acquire(hash, strings(trackers, tracker_count));
        auto const &handle = entry->handle;
        auto const deadline = Clock::now() + kMetadataTime;
        // A torrent added right after the session starts announces before the listen
        // sockets and the DHT are up, and would otherwise wait a whole tracker interval.
        // Trackers' own minimum interval still applies to these repeats.
        auto nudge = Clock::now() + kNudgeTime;
        auto info = handle.torrent_file();
        while (!info || !info->is_valid()) {
            wait_for_data(*entry, deadline, "Metadata unavailable", closed, context);
            if (Clock::now() >= nudge) {
                handle.force_reannounce();
                handle.force_dht_announce();
                nudge = Clock::now() + kNudgeTime;
            }
            info = handle.torrent_file();
        }
        auto const &files = info->files();
        int const chosen = choose_file(files, index, strings(includes, include_count));
        lt::file_index_t const file{chosen};
        auto stream = std::make_unique<st_stream>();
        stream->path = files.file_path(file);
        // libtorrent cleans names from the metadata; a name that still climbs out is refused.
        for (auto const &part : std::filesystem::path(stream->path)) {
            if (part == ".." || part.is_absolute()) throw Failure{404, "Unsafe file path"};
        }
        stream->engine = engine;
        stream->entry = entry;
        stream->info = info;
        stream->index = chosen;
        stream->file = entry->dir + "/" + stream->path;
        stream->size = files.file_size(file);
        return stream.release();
    } catch (Failure const &problem) {
        report(failure, problem);
    } catch (std::exception const &) {
        report(failure, {503, "Torrent engine unavailable"});
    }
    if (entry) engine->release(entry);
    return nullptr;
}

long long st_stream_size(const st_stream *stream) { return stream->size; }
const char *st_stream_path(const st_stream *stream) { return stream->path.c_str(); }

void st_stream_range(st_stream *stream, long long first, long long last) {
    stream->last = last;
    stream->scheduled_through = -1;
    quietly([&] {
        stream->engine->select(stream->entry, stream->piece(first), stream->piece(last), stream->info->num_pieces());
    });
}

long st_stream_read(st_stream *stream, long long position, void *buffer, long capacity,
                    st_closed_fn closed, void *context, st_failure *failure) {
    try {
        auto const &handle = stream->entry->handle;
        if (position > stream->last || capacity <= 0) return 0;
        int const current = stream->piece(position);
        int const through = current + std::min(stream->piece(stream->last) - current, 7);
        for (int p = std::max(current, stream->scheduled_through + 1); p <= through; ++p) {
            if (!handle.have_piece(lt::piece_index_t{p})) handle.set_piece_deadline(lt::piece_index_t{p}, (p - current) * 100);
        }
        stream->scheduled_through = std::max(stream->scheduled_through, through);
        auto const deadline = Clock::now() + kReadTime;
        // The POSIX backend writes synchronously and hashes by rereading storage.
        // File length alone is never evidence that a sparse piece is readable.
        while (!handle.have_piece(lt::piece_index_t{current})) {
            wait_for_data(*stream->entry, deadline, "Timed out waiting for torrent data", closed, context);
        }
        auto const offset = stream->info->files().file_offset(lt::file_index_t{stream->index});
        long long const end = std::min(stream->last + 1, (long long)(current + 1) * stream->info->piece_length() - offset);
        while (stream->descriptor < 0) {
            stream->descriptor = open(stream->file.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
            if (stream->descriptor < 0) wait_for_data(*stream->entry, deadline, "File is not readable", closed, context);
        }
        auto const wanted = std::size_t(std::min<long long>(capacity, end - position));
        while (true) {
            struct stat status{};
            if (fstat(stream->descriptor, &status) == 0 && status.st_size >= position + (long long)wanted) break;
            wait_for_data(*stream->entry, deadline, "File is not readable", closed, context);
        }
        ssize_t count;
        do { count = pread(stream->descriptor, buffer, wanted, off_t(position)); } while (count < 0 && errno == EINTR);
        if (count <= 0) throw Failure{503, "File or connection unavailable"};
        return long(count);
    } catch (Failure const &problem) {
        report(failure, problem);
    } catch (std::exception const &) {
        report(failure, {503, "Torrent engine unavailable"});
    }
    return -1;
}

void st_stream_close(st_stream *stream) {
    if (!stream) return;
    if (stream->descriptor >= 0) close(stream->descriptor);
    stream->engine->release(stream->entry);
    delete stream;
}
