import Foundation
#if canImport(Darwin)
import Darwin
#else
import Glibc
#endif
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
import XCTest
@testable import StremapkCore

private final class FakeTorrents: TorrentSource {
    static let hash = String(repeating: "ab", count: 20)
    let bytes = Data((0..<300_000).map { UInt8(truncatingIfNeeded: $0 &* 31) })
    var applied: [ServerSettings] = []
    var opened = 0
    var closed = 0

    final class Stream: TorrentStream {
        let owner: FakeTorrents
        init(_ owner: FakeTorrents) { self.owner = owner }
        var size: Int64 { Int64(owner.bytes.count) }
        let path = "Film/film.mkv"
        func select(_ range: ClosedRange<Int64>) {}
        func read(at position: Int64, into buffer: UnsafeMutableRawBufferPointer, closed: @escaping () -> Bool) throws -> Int {
            let part = owner.bytes[Int(position)..<min(Int(position) + buffer.count, owner.bytes.count)]
            return part.copyBytes(to: buffer)
        }
        func close() { owner.closed += 1 }
    }

    func open(_ path: TorrentPath, closed: @escaping () -> Bool) throws -> TorrentStream {
        guard path.hash == Self.hash else { throw HTTPFailure(503, "Metadata unavailable (no connected peers)") }
        opened += 1
        return Stream(self)
    }
    func apply(_ settings: ServerSettings) { applied.append(settings) }
    func pauseIdle() {}
    func wake() {}
}

final class ServerTests: XCTestCase {
    private var folder: URL!
    private var torrents: FakeTorrents!
    private var server: LoopbackServer!

    override func setUpWithError() throws {
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("stremapk-" + UUID().uuidString)
        for part in ["web/scripts", "licenses"] { try FileManager.default.createDirectory(at: folder.appendingPathComponent(part), withIntermediateDirectories: true) }
        for (name, text) in [("web/index.html", "<home>"), ("web/scripts/core.wasm", "wasm"), ("licenses/GPL.txt", "gpl"), ("secret.txt", "secret")] {
            try Data(text.utf8).write(to: folder.appendingPathComponent(name))
        }
        torrents = FakeTorrents()
        server = LoopbackServer(web: folder.appendingPathComponent("web"), licenses: folder.appendingPathComponent("licenses"),
                                settingsFile: folder.appendingPathComponent("settings.json"), version: "9.9", torrents: torrents)
        XCTAssertNil(server.start())
    }

    override func tearDown() {
        server.stop()
        // The accept thread closes the port a moment later.
        for _ in 0..<50 where LoopbackServer.canConnect() { Thread.sleep(forTimeInterval: 0.02) }
        try? FileManager.default.removeItem(at: folder)
    }

    private struct Answer { let code: Int; let headers: HTTPURLResponse; let body: Data; var text: String { String(decoding: body, as: UTF8.self) } }

    private func ask(_ url: String, _ method: String = "GET", _ headers: [String: String] = [:], body: String? = nil) async throws -> Answer {
        var request = URLRequest(url: URL(string: url.hasPrefix("http") ? url : StreamServer.origin + url)!)
        request.httpMethod = method
        headers.forEach { request.setValue($1, forHTTPHeaderField: $0) }
        request.httpBody = body.map { Data($0.utf8) }
        let (data, response) = try await URLSession(configuration: .ephemeral).data(for: request)
        let http = response as! HTTPURLResponse
        return Answer(code: http.statusCode, headers: http, body: data)
    }

    private func payload(_ url: String, headers: [RequestHeaders.Field] = []) -> PlayerPayload {
        var payload = try! PlayerPayload.parse(#"{"url":"http://x/","title":"t"}"#)
        payload.url = url
        payload.requestHeaders = headers
        return payload
    }

    func testWebFilesAndAPI() async throws {
        var answer = try await ask("/")
        XCTAssertEqual(answer.text, "<home>")
        XCTAssertTrue(answer.headers.value(forHTTPHeaderField: "Content-Type")!.hasPrefix("text/html"))
        answer = try await ask("/scripts/core.wasm")
        XCTAssertEqual(answer.headers.value(forHTTPHeaderField: "Content-Type"), "application/wasm")
        answer = try await ask("/licenses/GPL.txt")
        XCTAssertEqual(answer.text, "gpl")
        for path in ["/..%2Fsecret.txt", "/%2e%2e/secret.txt", "/licenses/..%2Fsecret.txt", "/none.js"] {
            answer = try await ask(path)
            XCTAssertEqual(answer.code, 404, path)
        }
        answer = try await ask("/settings", "POST", body: #"{"cacheSize":0,"btMaxConnections":200}"#)
        XCTAssertEqual(answer.text, #"{"success":true}"#)
        XCTAssertEqual(torrents.applied.last?.maxConnections, 200)
        answer = try await ask("/settings")
        XCTAssertTrue(answer.text.contains(#""serverVersion":"9.9""#) && answer.text.contains(#""btMaxConnections":200"#), answer.text)
        answer = try await ask("/settings", "POST", body: "[1]")
        XCTAssertEqual(answer.code, 400)
        answer = try await ask("/settings", "GET", ["Origin": "https://evil.example"])
        XCTAssertEqual(answer.code, 403)
    }

    func testTorrentStreams() async throws {
        let bare = "/\(FakeTorrents.hash)/0?tr=udp://t:1"
        var answer = try await ask(bare)
        XCTAssertEqual(answer.code, 403)
        XCTAssertEqual(torrents.opened, 0)
        let url = server.playableURL(for: payload(StreamServer.origin + bare))
        answer = try await ask(url)
        XCTAssertEqual(answer.code, 200)
        XCTAssertEqual(answer.body, torrents.bytes)
        XCTAssertEqual(answer.headers.value(forHTTPHeaderField: "Content-Type"), "video/x-matroska")
        answer = try await ask(url, "GET", ["Range": "bytes=70000-200000"])
        XCTAssertEqual(answer.code, 206)
        XCTAssertEqual(answer.body, torrents.bytes[70000...200000])
        XCTAssertEqual(answer.headers.value(forHTTPHeaderField: "Content-Range"), "bytes 70000-200000/300000")
        answer = try await ask(url, "GET", ["Range": "bytes=300000-"])
        XCTAssertEqual(answer.code, 416)
        answer = try await ask(server.playableURL(for: payload(StreamServer.origin + "/\(String(repeating: "cd", count: 20))/0")))
        XCTAssertEqual(answer.code, 503)
        XCTAssertEqual(answer.text, "Metadata unavailable (no connected peers)")
        XCTAssertEqual(torrents.opened, torrents.closed)
    }

    func testRestart() async throws {
        server.stop()
        for _ in 0..<50 where LoopbackServer.canConnect() { try await Task.sleep(nanoseconds: 20_000_000) }
        XCTAssertFalse(LoopbackServer.canConnect())
        XCTAssertNil(server.ensureRunning())
        let answer = try await ask("/heartbeat")
        XCTAssertEqual(answer.code, 200)
    }

    func testHeartbeatCarriesServerHeader() async throws {
        XCTAssertTrue(LoopbackServer.canConnect())
        var answer = try await ask("/heartbeat")
        XCTAssertEqual(answer.code, 200)
        XCTAssertEqual(answer.text, #"{"success":true}"#)
        XCTAssertEqual(answer.headers.value(forHTTPHeaderField: "X-Stremapk-Server"), "9.9")
        answer = try await ask("/settings")
        XCTAssertEqual(answer.headers.value(forHTTPHeaderField: "X-Stremapk-Server"), "9.9")
    }

    func testForeignServerOnThePort() async throws {
        server.stop()
        let foreign = try await startForeign("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok")
        XCTAssertFalse(LoopbackServer.canConnect())
        let problem = server.ensureRunning()
        XCTAssertTrue(problem?.contains("in use") == true, problem ?? "expected port-in-use failure")
        foreign.stop()

        let wrongStatus = try await startForeign("HTTP/1.1 404 Not Found\r\nX-Stremapk-Server: 9.9\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
        XCTAssertFalse(LoopbackServer.canConnect())
        wrongStatus.stop()

        let matching = try await startForeign("HTTP/1.1 200 OK\r\nX-Stremapk-Server: 9.9\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}")
        defer { matching.stop() }
        XCTAssertTrue(LoopbackServer.canConnect())
    }

    private func startForeign(_ reply: String) async throws -> ForeignListener {
        for _ in 0..<100 {
            if let listener = ForeignListener(reply: reply) { return listener }
            try await Task.sleep(nanoseconds: 20_000_000)
        }
        throw HTTPFailure(0, "Could not bind the foreign test listener")
    }

    func testPlaylistsStayOnTheRelay() {
        let origin = Origin(URL(string: "https://cdn.example/a/b.m3u8"))!
        let text = "#EXTM3U\r\n#EXT-X-KEY:METHOD=AES-128,URI=\"/key?x=1\",IV=0x1\nseg.ts?t=1\n/root.ts\nhttps://cdn.example/c.ts\nhttps://other.example/d.ts\n//cdn.example:443/e.ts\n"
        XCTAssertEqual(
            rewritePlaylist(text, at: URL(string: "https://cdn.example/a/b.m3u8"), origin: origin, prefix: "/p"),
            "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"/p/key?x=1\",IV=0x1\n/p/a/seg.ts?t=1\n/p/root.ts\n/p/c.ts\nhttps://other.example/d.ts\n/p/e.ts\n"
        )
    }

    /// Set by the workflow and by tools/test-relay.sh: a source that only answers the right headers.
    func testRelaySendsTheHeadersToTheOriginOnly() async throws {
        guard let source = ProcessInfo.processInfo.environment["HEADER_SOURCE"] else { throw XCTSkip("no HEADER_SOURCE") }
        let fields = [RequestHeaders.Field(name: "Referer", value: "https://good.example/"), .init(name: "X-Pass", value: "yes")]
        XCTAssertEqual(server.playableURL(for: payload(StreamServer.origin + "x", headers: fields)), StreamServer.origin + "x")
        let url = server.playableURL(for: payload(source + "/file.bin?a=1", headers: fields))
        XCTAssertNotEqual(url, source + "/file.bin?a=1")
        var answer = try await ask(source + "/file.bin?a=1")
        XCTAssertEqual(answer.code, 403)
        answer = try await ask(url)
        XCTAssertEqual(answer.code, 200)
        XCTAssertEqual(answer.body.count, 3_000_000)
        answer = try await ask(url, "GET", ["Range": "bytes=10-19"])
        XCTAssertEqual(answer.code, 206)
        XCTAssertEqual(answer.body.count, 10)
        answer = try await ask(server.playableURL(for: payload(source + "/away", headers: fields)))
        XCTAssertEqual(answer.text, "referer=None pass=None")
        answer = try await ask(server.playableURL(for: payload(source + "/list.m3u8", headers: fields)))
        XCTAssertTrue(answer.text.contains(StreamServer.keyPrefix), answer.text)
        let entry = answer.text.split(separator: "\n").last!
        answer = try await ask(String(entry))
        XCTAssertEqual(answer.body.count, 3_000_000)
    }
}

/// Another app holding 127.0.0.1:11470 and answering with its own HTTP response.
private final class ForeignListener {
    private let fd: Int32
    private let reply: [UInt8]
    private let lock = NSLock()
    private var running = true
    private var finished = false

    init?(reply text: String) {
        reply = Array(text.utf8)
        #if canImport(Darwin)
        let fd = socket(AF_INET, SOCK_STREAM, 0)
        #else
        let fd = socket(AF_INET, Int32(SOCK_STREAM.rawValue), 0)
        #endif
        guard fd >= 0 else { return nil }
        var on: Int32 = 1
        setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &on, socklen_t(MemoryLayout<Int32>.size))
        #if canImport(Darwin)
        setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, &on, socklen_t(MemoryLayout<Int32>.size))
        #endif
        var address = sockaddr_in()
        #if canImport(Darwin)
        address.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        #endif
        address.sin_family = sa_family_t(AF_INET)
        address.sin_port = StreamServer.port.bigEndian
        address.sin_addr.s_addr = UInt32(0x7F00_0001).bigEndian
        let bound = withUnsafePointer(to: &address) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { bind(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) }
        }
        guard bound == 0, listen(fd, 8) == 0 else {
            close(fd)
            return nil
        }
        self.fd = fd
        Thread.detachNewThread { self.serve() }
    }

    private var isFinished: Bool {
        lock.lock()
        defer { lock.unlock() }
        return finished
    }

    func stop() {
        lock.lock()
        running = false
        lock.unlock()
        for _ in 0..<200 where !isFinished { Thread.sleep(forTimeInterval: 0.01) }
    }

    private func serve() {
        defer {
            close(fd)
            lock.lock()
            finished = true
            lock.unlock()
        }
        while true {
            lock.lock()
            let on = running
            lock.unlock()
            if !on { return }
            var waiting = pollfd(fd: fd, events: Int16(POLLIN), revents: 0)
            if poll(&waiting, 1, 50) <= 0 { continue }
            let client = accept(fd, nil, nil)
            guard client >= 0 else { continue }
            var buffer = [UInt8](repeating: 0, count: 2048)
            _ = recv(client, &buffer, buffer.count, 0)
            reply.withUnsafeBytes { raw in
                var sent = 0
                while sent < raw.count {
                    #if canImport(Darwin)
                    let n = send(client, raw.baseAddress!.advanced(by: sent), raw.count - sent, 0)
                    #else
                    let n = send(client, raw.baseAddress!.advanced(by: sent), raw.count - sent, Int32(MSG_NOSIGNAL))
                    #endif
                    if n > 0 { sent += n } else { break }
                }
            }
            close(client)
        }
    }
}
