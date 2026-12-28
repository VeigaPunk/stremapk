// Streams a file between two libtorrent sessions on this machine, through the same C calls the
// app makes. The second session seeds and is found with a tracker-less peer hint in the magnet's
// place: a tiny HTTP tracker (tools/fixture/tracker.py) that this test is given the address of.
//
//   engine_test seed DIR TRACKER_URL      seeds every file under DIR, prints the info hash, runs on
//   engine_test read HASH INDEX TRACKER_URL FILE   streams and compares with FILE
#include "torrent_engine.h"

#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <set>
#include <string>
#include <thread>
#include <vector>

#include <libtorrent/create_torrent.hpp>
#include <libtorrent/session.hpp>
#include <libtorrent/settings_pack.hpp>
#include <libtorrent/torrent_flags.hpp>
#include <libtorrent/torrent_info.hpp>
#include <libtorrent/bencode.hpp>

namespace {

[[noreturn]] void fail(std::string const &text) {
    std::fprintf(stderr, "FAILED: %s\n", text.c_str());
    std::exit(1);
}

int seed(std::string dir, char const *tracker) {
    while (dir.size() > 1 && dir.back() == '/') dir.pop_back();
    lt::file_storage files;
    // In the order of their names: the system lists a folder in whatever order it likes.
    std::set<std::filesystem::path> found;
    for (auto const &item : std::filesystem::directory_iterator(dir)) found.insert(item.path());
    for (auto const &file : found) {
        files.add_file((std::filesystem::path(dir).filename() / file.filename()).string(), std::int64_t(std::filesystem::file_size(file)));
    }
    lt::create_torrent torrent(files, 0, lt::create_torrent::v1_only);
    torrent.add_tracker(tracker);
    std::string const parent = std::filesystem::path(dir).parent_path().string();
    lt::set_piece_hashes(torrent, parent);
    std::vector<char> encoded;
    lt::bencode(std::back_inserter(encoded), torrent.generate());
    lt::settings_pack pack;
    pack.set_str(lt::settings_pack::listen_interfaces, "127.0.0.1:0");
    pack.set_bool(lt::settings_pack::enable_dht, false);
    pack.set_bool(lt::settings_pack::enable_lsd, false);
    pack.set_bool(lt::settings_pack::enable_upnp, false);
    pack.set_bool(lt::settings_pack::enable_natpmp, false);
    pack.set_bool(lt::settings_pack::allow_multiple_connections_per_ip, true);
    pack.set_int(lt::settings_pack::min_announce_interval, 1);
    lt::session session(pack);
    lt::add_torrent_params params;
    params.ti = std::make_shared<lt::torrent_info>(encoded, lt::from_span);
    params.save_path = parent;
    params.flags = lt::torrent_flags::seed_mode;
    for (unsigned char byte : params.ti->info_hashes().v1.to_string()) std::printf("%02x", byte);
    std::printf("\n");
    std::fflush(stdout);
    auto handle = session.add_torrent(params);
    while (true) std::this_thread::sleep_for(std::chrono::seconds(60));
}

std::string read_range(st_stream *stream, long long first, long long last) {
    st_failure failure{};
    st_stream_range(stream, first, last);
    std::string out;
    std::vector<char> buffer(64 * 1024);
    for (long long at = first; at <= last;) {
        long const count = st_stream_read(stream, at, buffer.data(), long(buffer.size()), nullptr, nullptr, &failure);
        if (count <= 0) fail("read at " + std::to_string(at) + ": " + failure.reason);
        out.append(buffer.data(), std::size_t(count));
        at += count;
    }
    return out;
}

int read(char const *hash, int index, char const *tracker, char const *path) {
    std::ifstream input(path, std::ios::binary);
    std::string const expected((std::istreambuf_iterator<char>(input)), {});
    std::string const root = (std::filesystem::temp_directory_path() / "stremapk-engine-test").string();
    st_engine *engine = st_engine_start(root.c_str(), 55, 0);
    if (!engine) fail("engine did not start");
    st_failure failure{};
    char const *trackers[] = {tracker};
    st_stream *stream = st_stream_open(engine, hash, index, trackers, 1, nullptr, 0, nullptr, nullptr, &failure);
    if (!stream) fail(std::string("open: ") + failure.reason);
    long long const size = st_stream_size(stream);
    if (size != (long long)expected.size()) fail("size " + std::to_string(size));
    // As a player does: the end first (the index of an MP4), then a jump, then everything.
    if (read_range(stream, size - 5000, size - 1) != expected.substr(expected.size() - 5000)) fail("tail differs");
    if (read_range(stream, size / 2 + 7, size / 2 + 70000) != expected.substr(std::size_t(size / 2 + 7), 69994)) fail("middle differs");
    if (read_range(stream, 0, size - 1) != expected) fail("whole file differs");

    char const *no[] = {"no-such-name"};
    if (st_stream_open(engine, hash, -1, trackers, 1, no, 1, nullptr, nullptr, &failure)) fail("matched a wrong name");
    if (failure.code != 404) fail("expected 404");
    if (st_stream_open(engine, hash, 99, trackers, 1, nullptr, 0, nullptr, nullptr, &failure)) fail("opened file 99");
    st_stream *largest = st_stream_open(engine, hash, -1, trackers, 1, nullptr, 0, nullptr, nullptr, &failure);
    if (!largest) fail("largest file not found");
    st_stream_close(largest);
    st_closed_fn gone = [](void *) { return 1; };
    if (st_stream_open(engine, "0123456789abcdef0123456789abcdef01234567", 0, trackers, 1, nullptr, 0, gone, nullptr, &failure)) fail("opened a dead torrent");
    if (failure.code != 0) fail("a client that left must not get an answer");
    st_stream_close(stream);

    if (!st_engine_pause_idle(engine)) fail("a torrent just read must stay warm");
    std::this_thread::sleep_for(std::chrono::seconds(16));
    if (st_engine_pause_idle(engine)) fail("an idle torrent must be paused");
    std::this_thread::sleep_for(std::chrono::seconds(1));
    for (auto const &item : std::filesystem::recursive_directory_iterator(root)) {
        if (item.is_regular_file() && item.file_size() > 0) fail("a zero cache kept " + item.path().string());
    }
    st_engine_stop(engine);
    std::printf("ok: %lld bytes streamed\n", size);
    return 0;
}

} // namespace

int main(int argc, char **argv) {
    if (argc == 4 && !std::strcmp(argv[1], "seed")) return seed(argv[2], argv[3]);
    if (argc == 6 && !std::strcmp(argv[1], "read")) return read(argv[2], std::atoi(argv[3]), argv[4], argv[5]);
    std::fprintf(stderr, "usage: engine_test seed DIR TRACKER | read HASH INDEX TRACKER FILE\n");
    return 2;
}
