import Foundation
import StremapkCore

private final class Closed {
    let check: () -> Bool
    init(_ check: @escaping () -> Bool) { self.check = check }
    static let callback: @convention(c) (UnsafeMutableRawPointer?) -> Int32 = { context in
        guard let context else { return 0 }
        return Unmanaged<Closed>.fromOpaque(context).takeUnretainedValue().check() ? 1 : 0
    }
}

private extension st_failure {
    var error: HTTPFailure {
        var copy = reason
        let text = withUnsafeBytes(of: &copy) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
        return HTTPFailure(Int(code), text)
    }
}

/// libtorrent behind the loopback server. The session starts with the app, so that the DHT is
/// warm by the time the first torrent is picked.
final class Engine: TorrentSource {
    private let folder = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("torrents")
    private let lock = NSLock()
    private var engine: OpaquePointer?

    func apply(_ settings: ServerSettings) {
        lock.lock()
        defer { lock.unlock() }
        if let engine {
            st_engine_apply(engine, Int32(settings.maxConnections), settings.cacheSize ?? -1)
        } else {
            engine = st_engine_start(folder.path, Int32(settings.maxConnections), settings.cacheSize ?? -1)
        }
    }

    private var running: OpaquePointer? {
        lock.lock()
        defer { lock.unlock() }
        return engine
    }

    func pauseIdle() { if let running { _ = st_engine_pause_idle(running) } }
    func wake() { if let running { st_engine_wake(running) } }

    func open(_ path: TorrentPath, closed: @escaping () -> Bool) throws -> TorrentStream {
        guard let running else { throw HTTPFailure(503, "The torrent engine did not start") }
        var failure = st_failure()
        let watch = Closed(closed)
        let trackers = path.trackers.map { strdup($0) }, includes = path.includes.map { strdup($0) }
        defer { (trackers + includes).forEach { free($0) } }
        let stream = withExtendedLifetime(watch) {
            trackers.map { UnsafePointer($0) }.withUnsafeBufferPointer { t in
                includes.map { UnsafePointer($0) }.withUnsafeBufferPointer { i in
                    st_stream_open(running, path.hash, Int32(path.index), t.baseAddress, Int32(t.count), i.baseAddress, Int32(i.count),
                                   Closed.callback, Unmanaged.passUnretained(watch).toOpaque(), &failure)
                }
            }
        }
        guard let stream else { throw failure.error }
        return Stream(stream)
    }

    private final class Stream: TorrentStream {
        private let stream: OpaquePointer
        let size: Int64
        let path: String

        init(_ stream: OpaquePointer) {
            self.stream = stream
            size = st_stream_size(stream)
            path = String(cString: st_stream_path(stream))
        }

        func select(_ range: ClosedRange<Int64>) { st_stream_range(stream, range.lowerBound, range.upperBound) }

        func read(at position: Int64, into buffer: UnsafeMutableRawBufferPointer, closed: @escaping () -> Bool) throws -> Int {
            var failure = st_failure()
            let watch = Closed(closed)
            let count = withExtendedLifetime(watch) {
                st_stream_read(stream, position, buffer.baseAddress, buffer.count, Closed.callback, Unmanaged.passUnretained(watch).toOpaque(), &failure)
            }
            guard count > 0 else { throw failure.error }
            return count
        }

        func close() { st_stream_close(stream) }
    }
}
