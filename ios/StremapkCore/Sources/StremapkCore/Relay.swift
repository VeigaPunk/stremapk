import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// Fetches a stream with the request headers its addon asks for (`behaviorHints.proxyHeaders`),
/// which the player cannot send itself. The headers go to the stream's own origin and nowhere
/// else: not to a host it redirects to, and not to other hosts a playlist names.
final class Relay {
    static let prefix = "/relay/"
    private static let maxStreams = 8

    private struct Entry {
        let id: String
        let origin: Origin
        let headers: [RequestHeaders.Field]
    }

    private let lock = NSLock()
    private var entries: [Entry] = []

    /// The path that stands for `url` here; nil when it cannot take headers.
    func register(url: String, headers: [RequestHeaders.Field]) -> String? {
        let whole = URL(string: url)
        guard let origin = Origin(whole), !origin.isLoopback, let start = Self.pathStart(url) else { return nil }
        lock.lock()
        defer { lock.unlock() }
        let id: String
        if let known = entries.first(where: { $0.origin == origin && $0.headers == headers }) {
            id = known.id
        } else {
            id = String(UInt32.random(in: 0...UInt32.max), radix: 36)
            entries.append(Entry(id: id, origin: origin, headers: headers))
            if entries.count > Self.maxStreams { entries.removeFirst() }
        }
        let rest = url[start...].prefix { $0 != "#" }
        return Self.prefix + id + (rest.hasPrefix("/") ? "" : "/") + rest
    }

    /// Where the path begins in `scheme://host/path`.
    private static func pathStart(_ url: String) -> String.Index? {
        guard let scheme = url.range(of: "://") else { return nil }
        return url[scheme.upperBound...].firstIndex { "/?#".contains($0) } ?? url.endIndex
    }

    func serve(_ path: String, head: RequestHead, client: Connection, base: String) throws {
        let rest = path.dropFirst(Self.prefix.count)
        let id = rest.prefix { $0 != "/" }
        lock.lock()
        let found = entries.first { $0.id == id }
        lock.unlock()
        guard let entry = found else { throw HTTPFailure(404, "Unknown stream") }
        let target = entry.origin.text + rest.dropFirst(id.count) + (head.query.map { "?" + $0 } ?? "")
        guard let url = URL(string: target) else { throw HTTPFailure(400, "Invalid stream address") }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 20)
        request.httpMethod = head.method
        for field in entry.headers { request.setValue(field.value, forHTTPHeaderField: field.name) }
        if let range = head["range"] { request.setValue(range, forHTTPHeaderField: "Range") }
        // The bytes and their length must be the file's own.
        request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
        let transfer = Transfer(origin: entry.origin, headers: entry.headers, client: client, prefix: base + Self.prefix + id)
        try transfer.run(request)
    }
}

/// One upstream request. Delegate calls arrive on a queue of their own, and writing to the player
/// there holds back the next piece until the player has taken this one.
private final class Transfer: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    private static let maxPlaylist = 4 * 1024 * 1024

    private let origin: Origin
    private let headers: [RequestHeaders.Field]
    private let client: Connection
    private let prefix: String
    private let done = DispatchSemaphore(value: 0)
    private var failure: HTTPFailure?
    private var playlist: Data?

    init(origin: Origin, headers: [RequestHeaders.Field], client: Connection, prefix: String) {
        self.origin = origin
        self.headers = headers
        self.client = client
        self.prefix = prefix
    }

    func run(_ request: URLRequest) throws {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 20
        let queue = OperationQueue()
        queue.maxConcurrentOperationCount = 1
        let session = URLSession(configuration: configuration, delegate: self, delegateQueue: queue)
        let task = session.dataTask(with: request)
        task.resume()
        while done.wait(timeout: .now() + 0.5) == .timedOut {
            if client.isClosed() { task.cancel() }
        }
        session.invalidateAndCancel()
        if let failure { throw failure }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        var next = request
        let stays = Origin(request.url) == origin && Origin(response.url) == origin
        for field in headers { next.setValue(stays ? field.value : nil, forHTTPHeaderField: field.name) }
        completionHandler(next)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        guard let http = response as? HTTPURLResponse else { return completionHandler(.cancel) }
        let type = http.value(forHTTPHeaderField: "Content-Type") ?? "application/octet-stream"
        if http.statusCode == 200, StreamType.isPlaylist(contentType: type) || StreamType.isPlaylist(url: http.url?.absoluteString ?? "") {
            playlist = Data()
            return completionHandler(.allow)
        }
        do {
            var extra: [(String, String)] = []
            for name in ["Accept-Ranges", "Content-Range", "Content-Disposition"] {
                if let value = http.value(forHTTPHeaderField: name), !value.contains("\r"), !value.contains("\n") { extra.append((name, value)) }
            }
            let length = http.value(forHTTPHeaderField: "Content-Length").flatMap(Int64.init)
            try client.headers(http.statusCode, type: type, length: length, extra: extra)
            completionHandler(.allow)
        } catch {
            completionHandler(.cancel)
        }
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        if playlist != nil {
            playlist!.append(data)
            if playlist!.count > Self.maxPlaylist { dataTask.cancel() }
        } else {
            do { try client.write(data) } catch { dataTask.cancel() }
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        if let playlist, error == nil {
            let landed = task.currentRequest?.url ?? task.originalRequest?.url
            let text = rewritePlaylist(String(decoding: playlist, as: UTF8.self), at: landed, origin: origin, prefix: prefix)
            let type = (task.response as? HTTPURLResponse)?.value(forHTTPHeaderField: "Content-Type") ?? "application/vnd.apple.mpegurl"
            do { try client.body(200, type, Data(text.utf8), headOnly: task.originalRequest?.httpMethod == "HEAD") } catch {}
        } else if error != nil, !client.committed {
            failure = HTTPFailure(502, "The source did not answer")
        }
        done.signal()
    }
}

/// Points the entries of a playlist that are on the stream's own origin at the relay, and makes
/// all others absolute.
func rewritePlaylist(_ text: String, at base: URL?, origin: Origin, prefix: String) -> String {
    func moved(_ entry: String) -> String {
        guard let url = URL(string: entry, relativeTo: base)?.absoluteURL else { return entry }
        guard Origin(url) == origin, let scheme = url.absoluteString.range(of: "://") else { return url.absoluteString }
        let whole = url.absoluteString
        guard let path = whole[scheme.upperBound...].firstIndex(where: { "/?".contains($0) }) else { return prefix + "/" }
        return prefix + (whole[path] == "/" ? "" : "/") + whole[path...]
    }
    if text.contains("<MPD") {
        // A DASH manifest resolves against its own address, which is already the relay's.
        return text.replacingOccurrences(of: origin.text.replacingOccurrences(of: ":443", with: "").replacingOccurrences(of: ":80", with: "") + "/", with: prefix + "/")
    }
    // "\r\n" is one Character in Swift and would not be split at "\n".
    return text.replacingOccurrences(of: "\r\n", with: "\n").components(separatedBy: "\n").map { raw -> String in
        let line = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if line.isEmpty { return line }
        if !line.hasPrefix("#") { return moved(line) }
        guard let start = line.range(of: "URI=\"") , let end = line[start.upperBound...].firstIndex(of: "\"") else { return line }
        return line[..<start.upperBound] + moved(String(line[start.upperBound..<end])) + line[end...]
    }.joined(separator: "\n")
}
