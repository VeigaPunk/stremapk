import Foundation
#if canImport(Darwin)
import Darwin
private let sendFlags: Int32 = 0
#else
import Glibc
private let sendFlags = Int32(MSG_NOSIGNAL)
#endif

/// One client of the loopback server: one request, one answer, on a thread of its own.
public final class Connection {
    static let maxBody = 16 * 1024
    private static let maxHead = 16 * 1024
    let fd: Int32
    private(set) var committed = false
    private var early = Data()
    private var deadline = Date()

    init(fd: Int32) {
        self.fd = fd
        var on: Int32 = 1
        let size = socklen_t(MemoryLayout<Int32>.size)
        setsockopt(fd, Int32(IPPROTO_TCP), TCP_NODELAY, &on, size)
        #if canImport(Darwin)
        setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, &on, size)
        #endif
        // A client that stops reading for this long is gone; its worker and torrent are needed.
        setTimeout(SO_SNDTIMEO, seconds: 20)
    }

    private func setTimeout(_ option: Int32, seconds: Double) {
        var time = timeval()
        time.tv_sec = .init(seconds)
        time.tv_usec = .init((seconds - seconds.rounded(.down)) * 1_000_000)
        setsockopt(fd, SOL_SOCKET, option, &time, socklen_t(MemoryLayout<timeval>.size))
    }

    private func receive(_ limit: Int) throws -> Data {
        let left = deadline.timeIntervalSinceNow
        guard left > 0 else { throw HTTPFailure(408, "Request timed out") }
        setTimeout(SO_RCVTIMEO, seconds: max(left, 0.01))
        var buffer = [UInt8](repeating: 0, count: limit)
        while true {
            let count = recv(fd, &buffer, limit, 0)
            if count > 0 { return Data(buffer[0..<count]) }
            if count == 0 { return Data() }
            if errno == EINTR { continue }
            throw errno == EAGAIN || errno == EWOULDBLOCK ? HTTPFailure(408, "Request timed out") : HTTPFailure(0, "Connection lost")
        }
    }

    func readHead() throws -> RequestHead {
        deadline = Date().addingTimeInterval(5)
        var bytes = Data()
        let blank = Data("\r\n\r\n".utf8)
        while true {
            if let end = bytes.range(of: blank) {
                early = Data(bytes[end.upperBound...])
                guard let head = String(data: bytes[..<end.lowerBound], encoding: .isoLatin1) else { throw HTTPFailure(400, "Invalid request") }
                return try parseRequestHead(head)
            }
            if bytes.count >= Self.maxHead { throw HTTPFailure(431, "Request headers too large") }
            let more = try receive(Self.maxHead - bytes.count)
            if more.isEmpty { throw HTTPFailure(bytes.isEmpty ? 0 : 400, "Incomplete request") }
            bytes.append(more)
        }
    }

    func readBody(_ head: RequestHead) throws -> Data {
        if head["transfer-encoding"] != nil { throw HTTPFailure(411, "Send a Content-Length body") }
        guard let text = head["content-length"] else { throw HTTPFailure(411, "Content-Length required") }
        guard let length = Int(text), length >= 0 else { throw HTTPFailure(400, "Invalid Content-Length") }
        if length > Self.maxBody { throw HTTPFailure(413, "Request body too large") }
        while early.count < length {
            let more = try receive(length - early.count)
            if more.isEmpty { throw HTTPFailure(400, "Incomplete request body") }
            early.append(more)
        }
        return Data(early.prefix(length))
    }

    /// True once the client hung up; does not wait.
    func isClosed() -> Bool {
        var byte: UInt8 = 0
        let count = recv(fd, &byte, 1, Int32(MSG_PEEK) | Int32(MSG_DONTWAIT))
        return count == 0 || (count < 0 && errno != EAGAIN && errno != EWOULDBLOCK && errno != EINTR)
    }

    func write(_ bytes: UnsafeRawBufferPointer) throws {
        var sent = 0
        while sent < bytes.count {
            let count = send(fd, bytes.baseAddress!.advanced(by: sent), bytes.count - sent, sendFlags)
            if count > 0 { sent += count } else if count < 0 && errno == EINTR { continue } else { throw HTTPFailure(0, "Connection lost") }
        }
    }

    func write(_ data: Data) throws { try data.withUnsafeBytes { try write($0) } }

    /// `length` nil: the end of the connection ends the body.
    func headers(_ code: Int, type: String, length: Int64?, extra: [(String, String)] = []) throws {
        var lines = ["HTTP/1.1 \(code) \(statusText(code))", "Connection: close", "Cache-Control: no-store"]
        if code != 204 {
            lines.append("Content-Type: \(type)")
            if let length { lines.append("Content-Length: \(length)") }
        }
        lines += extra.map { "\($0.0): \($0.1)" }
        committed = true
        try write(Data((lines.joined(separator: "\r\n") + "\r\n\r\n").utf8))
    }

    func body(_ code: Int, _ type: String, _ data: Data, headOnly: Bool, extra: [(String, String)] = []) throws {
        try headers(code, type: type, length: Int64(data.count), extra: extra)
        if !headOnly { try write(data) }
    }

    func json(_ text: String, headOnly: Bool = false, extra: [(String, String)] = []) throws {
        try body(200, "application/json", Data(text.utf8), headOnly: headOnly, extra: extra)
    }

    func fail(_ error: HTTPFailure) {
        // Once an answer has started, the end of the connection (not a second status) says it broke off.
        guard !committed, error.code != 0 else { return }
        var extra = [(String, String)]()
        if let range = error.contentRange { extra.append(("Content-Range", range)) }
        try? body(error.code, "text/plain; charset=utf-8", Data(error.reason.utf8), headOnly: false, extra: extra)
    }

    /// Ends blocked reads and writes on another thread; the worker closes the descriptor.
    func hangUp() { shutdown(fd, Int32(SHUT_RDWR)) }
}
