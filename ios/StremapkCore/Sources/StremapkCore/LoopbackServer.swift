import Foundation
#if canImport(Darwin)
import Darwin
private let streamSocket = SOCK_STREAM
#else
import Glibc
private let streamSocket = Int32(SOCK_STREAM.rawValue)
#endif

/// Where torrent bytes come from: the libtorrent engine in the app, a stand-in in tests.
public protocol TorrentSource: AnyObject {
    /// Waits for the file list. Throws `HTTPFailure`.
    func open(_ path: TorrentPath, closed: @escaping () -> Bool) throws -> TorrentStream
    func apply(_ settings: ServerSettings)
    /// Called about four times a second.
    func pauseIdle()
    func wake()
}

public protocol TorrentStream: AnyObject {
    var size: Int64 { get }
    var path: String { get }
    func select(_ range: ClosedRange<Int64>)
    /// Waits for data and returns how many bytes it copied, at least one. Throws `HTTPFailure`.
    func read(at position: Int64, into buffer: UnsafeMutableRawBufferPointer, closed: @escaping () -> Bool) throws -> Int
    func close()
}

/// One loopback server for everything: the bundled web interface, stremio-core's streaming-server
/// API, torrent bytes, and streams whose addon asks for special request headers.
public final class LoopbackServer {
    private static let maxWorkers = 24

    private let web: WebFiles
    private let torrents: TorrentSource
    private let relay: Relay
    private let settingsFile: URL
    private let version: String
    private let key = (0..<16).map { _ in String(format: "%02x", UInt8.random(in: 0...255)) }.joined()

    private let lock = NSLock()
    private var settings: ServerSettings
    private var listener: Int32 = -1
    /// Closing this end of a pipe tells the accept thread to finish.
    private var waker: Int32 = -1
    private var generation = 0
    private var clients: [ObjectIdentifier: Connection] = [:]
    private var housekeeping: Thread?

    public init(web: URL, licenses: URL, settingsFile: URL, version: String, torrents: TorrentSource) {
        self.web = WebFiles(root: web, licenses: licenses)
        self.torrents = torrents
        self.settingsFile = settingsFile
        self.version = version
        relay = Relay()
        settings = ServerSettings.load(from: settingsFile)
        torrents.apply(settings)
    }

    deinit { stop() }

    // MARK: - Listening

    /// Binds the port. The reason when that is not possible, nil when the server is up.
    @discardableResult
    public func start() -> String? {
        lock.lock()
        defer { lock.unlock() }
        if listener >= 0 { return nil }
        let fd = socket(AF_INET, streamSocket, 0)
        guard fd >= 0 else { return "No socket (\(errno))" }
        var on: Int32 = 1
        setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &on, socklen_t(MemoryLayout<Int32>.size))
        var address = Self.address
        let bound = withUnsafePointer(to: &address) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { bind(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) }
        }
        guard bound == 0, listen(fd, 64) == 0 else {
            let error = errno
            close(fd)
            return error == EADDRINUSE ? "Port \(StreamServer.port) is in use by another app" : "Port \(StreamServer.port): error \(error)"
        }
        var ends: [Int32] = [-1, -1]
        guard pipe(&ends) == 0 else {
            let error = errno
            close(fd)
            return "No pipe (\(error))"
        }
        let woken = ends[0]
        // poll() may name a connection that is gone again; accept() must not wait for the next one.
        _ = fcntl(fd, F_SETFL, fcntl(fd, F_GETFL) | O_NONBLOCK)
        listener = fd
        waker = ends[1]
        generation += 1
        let mine = generation
        Thread.detachNewThread { [weak self] in Self.accept(on: fd, until: woken) { self?.adopt($0) ?? false } finished: { self?.ended(mine) } }
        if housekeeping == nil {
            let thread = Thread { [weak self] in
                while let self, !Thread.current.isCancelled {
                    self.torrents.pauseIdle()
                    // Weak between rounds, so that the server can go away.
                    Thread.sleep(forTimeInterval: 0.25)
                }
            }
            housekeeping = thread
            thread.start()
        }
        return nil
    }

    /// iOS can take the sockets of a suspended app, leaving a listener that never accepts again.
    /// Connects to the port and starts over when that fails.
    @discardableResult
    public func ensureRunning() -> String? {
        torrents.wake()
        if Self.canConnect() { return nil }
        stopListening()
        for _ in 0..<20 {
            let problem = start()
            if problem == nil { return nil }
            Thread.sleep(forTimeInterval: 0.1)
        }
        return start()
    }

    public func stop() {
        housekeeping?.cancel()
        housekeeping = nil
        stopListening()
        lock.lock()
        let open = Array(clients.values)
        lock.unlock()
        open.forEach { $0.hangUp() }
    }

    private func stopListening() {
        lock.lock()
        let end = waker
        listener = -1
        waker = -1
        generation += 1
        lock.unlock()
        // The accept thread closes the port. (shutdown() on a listening socket does nothing on Apple's systems.)
        if end >= 0 { close(end) }
    }

    private func ended(_ mine: Int) {
        lock.lock()
        var end: Int32 = -1
        if generation == mine {
            end = waker
            listener = -1
            waker = -1
        }
        lock.unlock()
        if end >= 0 { close(end) }
    }

    private static var address: sockaddr_in {
        var address = sockaddr_in()
        #if canImport(Darwin)
        address.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        #endif
        address.sin_family = sa_family_t(AF_INET)
        address.sin_port = StreamServer.port.bigEndian
        address.sin_addr.s_addr = UInt32(0x7F00_0001).bigEndian
        return address
    }

    static func canConnect() -> Bool {
        let fd = socket(AF_INET, streamSocket, 0)
        guard fd >= 0 else { return false }
        defer { close(fd) }
        var time = timeval(tv_sec: 1, tv_usec: 0)
        setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &time, socklen_t(MemoryLayout<timeval>.size))
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &time, socklen_t(MemoryLayout<timeval>.size))
        #if canImport(Darwin)
        var on: Int32 = 1
        setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, &on, socklen_t(MemoryLayout<Int32>.size))
        let flags: Int32 = 0
        #else
        let flags = Int32(MSG_NOSIGNAL)
        #endif
        var address = Self.address
        let connected = withUnsafePointer(to: &address) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { connect(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) }
        }
        guard connected == 0 else { return false }
        // The kernel completes a connection even when nobody accepts it, so ask for an answer
        // only this server gives. A foreign app on the port then fails start() with port-in-use.
        let ask = Array("GET /heartbeat HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n".utf8)
        guard send(fd, ask, ask.count, flags) == ask.count else { return false }
        let blank = Data("\r\n\r\n".utf8)
        var bytes = Data()
        let deadline = Date().addingTimeInterval(2)
        while Date() < deadline, bytes.count < 16 * 1024 {
            var buffer = [UInt8](repeating: 0, count: 4096)
            let count = recv(fd, &buffer, buffer.count, 0)
            if count > 0 {
                bytes.append(contentsOf: buffer[0..<count])
                if let end = bytes.range(of: blank) { return isOurAnswer(Data(bytes[..<end.lowerBound])) }
            } else if count == 0 || errno != EINTR {
                return false
            }
        }
        return false
    }

    private static func isOurAnswer(_ head: Data) -> Bool {
        guard let text = String(data: head, encoding: .isoLatin1) else { return false }
        let lines = text.components(separatedBy: "\r\n")
        let status = lines[0].components(separatedBy: " ")
        guard status.count >= 2, status[0] == "HTTP/1.1" || status[0] == "HTTP/1.0", status[1] == "200" else { return false }
        return lines.dropFirst().contains { line in
            guard let colon = line.firstIndex(of: ":") else { return false }
            return line[..<colon].trimmingCharacters(in: .whitespaces).lowercased() == "x-stremapk-server"
                && !line[line.index(after: colon)...].trimmingCharacters(in: .whitespaces).isEmpty
        }
    }

    private static func accept(on fd: Int32, until woken: Int32, adopt: (Int32) -> Bool, finished: () -> Void) {
        while true {
            var waiting = [pollfd(fd: fd, events: Int16(POLLIN), revents: 0), pollfd(fd: woken, events: Int16(POLLIN), revents: 0)]
            if poll(&waiting, 2, -1) < 0 { if errno == EINTR { continue } else { break } }
            if waiting[1].revents != 0 || waiting[0].revents & Int16(POLLNVAL) != 0 { break }
            #if canImport(Darwin)
            let client = Darwin.accept(fd, nil, nil)
            #else
            let client = Glibc.accept(fd, nil, nil)
            #endif
            if client >= 0 {
                // Apple's systems hand the listener's own waiting style down.
                _ = fcntl(client, F_SETFL, fcntl(client, F_GETFL) & ~O_NONBLOCK)
                if !adopt(client) { close(client) }
            } else if errno != EINTR && errno != ECONNABORTED && errno != EAGAIN {
                break
            }
        }
        close(fd)
        close(woken)
        finished()
    }

    private func adopt(_ fd: Int32) -> Bool {
        let client = Connection(fd: fd)
        lock.lock()
        defer { lock.unlock() }
        // No unbounded queue of sockets (or waiting magnets).
        guard clients.count < Self.maxWorkers else { return false }
        clients[ObjectIdentifier(client)] = client
        Thread.detachNewThread { [weak self] in
            self?.serve(client)
            close(fd)
            guard let self else { return }
            self.lock.lock()
            self.clients[ObjectIdentifier(client)] = nil
            self.lock.unlock()
        }
        return true
    }

    // MARK: - URLs for the player

    /// The address the player opens for a payload: the stream itself, or this server when the
    /// stream is a torrent or its addon asks for request headers.
    public func playableURL(for payload: PlayerPayload) -> String {
        if payload.url.hasPrefix(StreamServer.baseURL) {
            return StreamServer.origin + StreamServer.keyPrefix + key + "/" + payload.url.dropFirst(StreamServer.baseURL.count)
        }
        guard !payload.requestHeaders.isEmpty, let path = relay.register(url: payload.url, headers: payload.requestHeaders) else { return payload.url }
        return StreamServer.origin + StreamServer.keyPrefix + key + path
    }

    // MARK: - Requests

    private func serve(_ client: Connection) {
        do {
            let head = try client.readHead()
            try checkCaller(head)
            try dispatch(client, head)
        } catch let failure as HTTPFailure {
            client.fail(failure)
        } catch {
            client.fail(HTTPFailure(503, "Unavailable"))
        }
    }

    private func dispatch(_ client: Connection, _ head: RequestHead) throws {
        if head.method == "OPTIONS" { return try client.headers(204, type: "", length: nil, extra: [("Allow", "GET, HEAD, POST, OPTIONS")]) }
        if head.method == "POST", head.path == "/settings" {
            guard let body = (try? JSONSerialization.jsonObject(with: client.readBody(head))) as? [String: Any] else {
                throw HTTPFailure(400, "Settings body must be a JSON object of numbers")
            }
            lock.lock()
            settings = settings.merged(with: body)
            let next = settings
            next.save(to: settingsFile)
            lock.unlock()
            torrents.apply(next)
            return try client.json(#"{"success":true}"#)
        }
        guard head.method == "GET" || head.method == "HEAD" else { throw HTTPFailure(405, "Use GET, HEAD, POST /settings or OPTIONS") }
        let headOnly = head.method == "HEAD"
        switch head.path {
        case "/settings":
            lock.lock()
            let text = settings.json(version: version)
            lock.unlock()
            return try client.json(text, headOnly: headOnly, extra: [("X-Stremapk-Server", version)])
        // Loopback only: listing an interface would offer it as a remote HTTPS endpoint.
        case "/network-info": return try client.json(#"{"availableInterfaces":[]}"#, headOnly: headOnly)
        case "/device-info": return try client.json(#"{"availableHardwareAccelerations":[]}"#, headOnly: headOnly)
        case "/casting": return try client.json("[]", headOnly: headOnly)
        case "/heartbeat": return try client.json(#"{"success":true}"#, headOnly: headOnly, extra: [("X-Stremapk-Server", version)])
        default: break
        }
        if head.path.hasPrefix("/local-addon/") {
            guard let body = localAddonResponse(head.path) else { throw HTTPFailure(404, "Not part of the local addon") }
            return try client.json(body, headOnly: headOnly)
        }
        if head.path.hasPrefix(StreamServer.keyPrefix) {
            let rest = head.path.dropFirst(StreamServer.keyPrefix.count)
            guard rest.prefix(while: { $0 != "/" }) == key else { throw HTTPFailure(403, "Stream key required") }
            let inner = String(rest.dropFirst(key.count))
            if inner.hasPrefix(Relay.prefix) {
                return try relay.serve(inner, head: head, client: client, base: StreamServer.keyPrefix + key)
            }
            return try stream(try parseTorrentPath(inner, query: head.query), head: head, client: client, headOnly: headOnly)
        }
        // Without the key a torrent stays shut, whoever asks; nothing else has such a path.
        if (try? parseTorrentPath(head.path, query: nil)) != nil { throw HTTPFailure(403, "Stream key required") }
        if head.path.hasSuffix("/stats.json") { throw HTTPFailure(404, "Statistics are not available") }
        try web.serve(head.path, client: client, headOnly: headOnly)
    }

    private func stream(_ path: TorrentPath, head: RequestHead, client: Connection, headOnly: Bool) throws {
        let closed = { client.isClosed() }
        let file = try torrents.open(path, closed: closed)
        defer { file.close() }
        let range = try byteRange(head["range"], size: file.size)
        let length = range.map { $0.upperBound - $0.lowerBound + 1 } ?? file.size
        var extra = [("Accept-Ranges", "bytes")]
        if let range { extra.append(("Content-Range", "bytes \(range.lowerBound)-\(range.upperBound)/\(file.size)")) }
        let answer = { try client.headers(range == nil ? 200 : 206, type: mediaType(file.path), length: length, extra: extra) }
        if length == 0 || headOnly { return try answer() }
        let wanted = range ?? 0...(file.size - 1)
        file.select(wanted)
        let buffer = UnsafeMutableRawBufferPointer.allocate(byteCount: 64 * 1024, alignment: 16)
        defer { buffer.deallocate() }
        var position = wanted.lowerBound
        while position <= wanted.upperBound {
            let room = min(Int64(buffer.count), wanted.upperBound - position + 1)
            let count = try file.read(at: position, into: UnsafeMutableRawBufferPointer(rebasing: buffer[0..<Int(room)]), closed: closed)
            // Only once there is data: a torrent without peers can still be told as an error.
            if !client.committed { try answer() }
            try client.write(UnsafeRawBufferPointer(rebasing: buffer[0..<count]))
            position += Int64(count)
        }
    }
}

/// The bundled web interface and the licence texts it shows.
struct WebFiles {
    let root: URL
    let licenses: URL

    private static let types = [
        "js": "text/javascript; charset=utf-8", "mjs": "text/javascript; charset=utf-8", "css": "text/css; charset=utf-8",
        "html": "text/html; charset=utf-8", "json": "application/json", "txt": "text/plain; charset=utf-8",
        "wasm": "application/wasm", "svg": "image/svg+xml", "png": "image/png", "jpg": "image/jpeg", "jpeg": "image/jpeg",
        "webp": "image/webp", "ico": "image/x-icon", "woff": "font/woff", "woff2": "font/woff2", "ttf": "font/ttf", "otf": "font/otf",
    ]

    func serve(_ path: String, client: Connection, headOnly: Bool) throws {
        let name = String((path.removingPercentEncoding ?? "").drop { $0 == "/" })
        guard name.isEmpty || Self.isSafe(name) else { throw HTTPFailure(404, "Not found") }
        let file = name.isEmpty ? root.appendingPathComponent("index.html")
            : name.hasPrefix("licenses/") ? licenses.appendingPathComponent(String(name.dropFirst(9))) : root.appendingPathComponent(name)
        let isPage = !(name.split(separator: "/").last ?? "").contains(".")
        guard let data = (try? Data(contentsOf: file, options: .mappedIfSafe))
            ?? (isPage ? try? Data(contentsOf: root.appendingPathComponent("index.html")) : nil) else { throw HTTPFailure(404, "Not found") }
        let ending = isPage ? "html" : (name as NSString).pathExtension.lowercased()
        try client.body(200, Self.types[ending] ?? "application/octet-stream", data, headOnly: headOnly)
    }

    /// No empty, `.` or `..` segment and no backslash, so a request cannot leave its folder.
    static func isSafe(_ path: String) -> Bool {
        !path.contains("\\") && !path.contains("\0")
            && path.split(separator: "/", omittingEmptySubsequences: false).allSatisfy { !$0.isEmpty && $0 != "." && $0 != ".." }
    }
}
