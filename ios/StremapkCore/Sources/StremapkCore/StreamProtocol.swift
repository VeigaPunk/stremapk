import Foundation

/// An answer other than the one asked for. `code` 0 means the client left and nobody is listening.
public struct HTTPFailure: Error, Equatable {
    public let code: Int
    public let reason: String
    public var contentRange: String?

    public init(_ code: Int, _ reason: String, contentRange: String? = nil) {
        self.code = code
        self.reason = reason
        self.contentRange = contentRange
    }
}

public struct TorrentPath: Equatable {
    public let hash: String
    public let index: Int
    public let trackers: [String]
    public let includes: [String]
}

/// Request line plus header fields; names are lowercase, repeated fields are joined with ", ".
public struct RequestHead {
    public let method: String
    public let path: String
    public let query: String?
    public let headers: [String: String]

    public subscript(name: String) -> String? { headers[name] }
}

public enum StreamServer {
    public static let port: UInt16 = 11470
    public static let origin = "http://127.0.0.1:11470"
    public static let baseURL = origin + "/"
    /// Before the info hash in a URL the player opens: proof that this app made the URL.
    public static let keyPrefix = "/play/"
}

// Fields whose repetition would make the request ambiguous (smuggling, origin or range confusion).
private let singletonHeaders: Set<String> = ["host", "origin", "range", "content-length", "sec-fetch-site"]
private let tokenCharacters = Set("!#$%&'*+.^_`|~0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ-".utf8)
private let targetCharacters = Set("!$&'()*+,-./:;=?@_~%0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ[]|{}\"<>\\^`".utf8)

func isToken(_ text: String) -> Bool { !text.isEmpty && text.utf8.allSatisfy(tokenCharacters.contains) }

/// Parses the bytes before the blank line that ends an HTTP/1.x request head.
public func parseRequestHead(_ head: String) throws -> RequestHead {
    let lines = head.components(separatedBy: "\r\n")
    let first = lines[0].components(separatedBy: " ")
    guard first.count == 3, first[2] == "HTTP/1.1" || first[2] == "HTTP/1.0" else { throw HTTPFailure(400, "Invalid request line") }
    let target = first[1]
    guard target.hasPrefix("/"), !target.hasPrefix("//") else { throw HTTPFailure(400, "Expected local path") }
    guard target.utf8.allSatisfy(targetCharacters.contains), target.removingPercentEncoding != nil else {
        throw HTTPFailure(400, "Invalid request target")
    }
    var headers: [String: String] = [:]
    for line in lines.dropFirst() {
        guard let colon = line.firstIndex(of: ":"), isToken(String(line[..<colon])),
              !line.unicodeScalars.contains(where: { ($0.value < 32 && $0 != "\t") || $0.value == 127 }) else {
            throw HTTPFailure(400, "Invalid request header")
        }
        let name = line[..<colon].lowercased()
        let value = line[line.index(after: colon)...].trimmingCharacters(in: .whitespaces)
        if let previous = headers[name] {
            if singletonHeaders.contains(name) { throw HTTPFailure(400, "Duplicate \(name) header") }
            headers[name] = previous + ", " + value
        } else {
            headers[name] = value
        }
    }
    let mark = target.firstIndex(of: "?")
    return RequestHead(
        method: first[0],
        path: mark.map { String(target[..<$0]) } ?? target,
        query: mark.map { String(target[target.index(after: $0)...]) },
        headers: headers
    )
}

/// Refuses requests a browser makes for a page other than the app's own, and DNS-rebound names.
/// The player sends neither `Origin` nor `Sec-Fetch-Site`; its URLs carry a key instead.
public func checkCaller(_ head: RequestHead) throws {
    guard let host = head["host"] else { throw HTTPFailure(400, "Missing Host header") }
    guard isLoopbackHost(host) else { throw HTTPFailure(403, "Host is not a loopback address") }
    if let origin = head["origin"] {
        guard origin == StreamServer.origin else { throw HTTPFailure(403, "Origin not allowed") }
        return
    }
    if let site = head["sec-fetch-site"]?.lowercased(), site != "none", site != "same-origin" {
        throw HTTPFailure(403, "Cross-site request not allowed")
    }
}

/// `Host` names a loopback literal or `localhost`, with any port. A DNS-rebound name never does.
public func isLoopbackHost(_ host: String) -> Bool {
    func isPort(_ text: Substring) -> Bool { !text.isEmpty && text.utf8.allSatisfy { (48...57).contains($0) } }
    let name: Substring
    if host.hasPrefix("[") {
        guard let end = host.firstIndex(of: "]") else { return false }
        let rest = host[host.index(after: end)...]
        if !rest.isEmpty && !(rest.hasPrefix(":") && isPort(rest.dropFirst())) { return false }
        name = host[host.index(after: host.startIndex)..<end]
    } else if let colon = host.firstIndex(of: ":") {
        guard isPort(host[host.index(after: colon)...]) else { return false }
        name = host[..<colon]
    } else {
        name = host[...]
    }
    return name == "127.0.0.1" || name.lowercased() == "localhost" || name == "::1"
}

/// `/{info hash}/{file index}` with an optional file name after it.
public func parseTorrentPath(_ path: String, query: String?) throws -> TorrentPath {
    let parts = path.dropFirst().split(separator: "/", omittingEmptySubsequences: false).map(String.init)
    guard path.hasPrefix("/"), parts.count == 2 || parts.count == 3, let hash = hexInfoHash(parts[0]),
          !parts[1].isEmpty, parts[1] == "-1" || parts[1].utf8.allSatisfy({ (48...57).contains($0) }) else {
        throw HTTPFailure(404, "Unknown stream path")
    }
    // stremio-core asks `/{hash}/{idx}/stats.json` for statistics; never stream video bytes to it.
    if parts.count == 3, parts[2] == "stats.json" { throw HTTPFailure(404, "Statistics are not available") }
    guard let index = Int32(parts[1]) else { throw HTTPFailure(400, "Invalid file index") }
    var trackers: [String] = []
    var includes: [String] = []
    for field in (query ?? "").split(separator: "&") {
        let key = field.prefix { $0 != "=" }
        guard key == "f" || key == "tr" else { continue }
        let raw = field.dropFirst(key.count + 1).replacingOccurrences(of: "+", with: " ")
        guard let value = raw.removingPercentEncoding, !value.trimmingCharacters(in: .whitespaces).isEmpty else { continue }
        if key == "f" {
            includes.append(value)
        } else {
            // Core sources can be prefixed with tracker: or dht:. DHT is already enabled.
            let address = value.hasPrefix("tracker:") ? String(value.dropFirst(8)) : value
            if let url = URL(string: address), url.host?.isEmpty == false,
               ["udp", "http", "https"].contains(url.scheme?.lowercased() ?? ""), !trackers.contains(address) {
                trackers.append(address)
            }
        }
    }
    return TorrentPath(hash: hash, index: Int(index), trackers: trackers, includes: includes)
}

/// BEP 9 allows a 32-character base32 hash; libtorrent and the cache use the 40-character hex form.
public func hexInfoHash(_ hash: String) -> String? {
    let bytes = Array(hash.uppercased().utf8)
    if bytes.count == 40 {
        return bytes.allSatisfy { (48...57).contains($0) || (65...70).contains($0) } ? hash.lowercased() : nil
    }
    guard bytes.count == 32, hash.utf8.count == 32 else { return nil }
    var out = ""
    var buffer = 0
    var bits = 0
    for byte in bytes {
        let value: Int
        switch byte {
        case 65...90: value = Int(byte) - 65
        case 50...55: value = Int(byte) - 50 + 26
        default: return nil
        }
        buffer = ((buffer << 5) | value) & 0xFFFF
        bits += 5
        while bits >= 4 {
            bits -= 4
            out.append(Array("0123456789abcdef")[(buffer >> bits) & 0xF])
        }
    }
    return out
}

/// Inclusive byte offsets, or nil when the header must be ignored and the whole file sent with
/// 200 (no header, an unknown unit, or several ranges: RFC 9110, 14.2).
public func byteRange(_ header: String?, size: Int64) throws -> ClosedRange<Int64>? {
    guard let spec = header?.trimmingCharacters(in: .whitespaces),
          spec.lowercased().hasPrefix("bytes="), !spec.contains(",") else { return nil }
    let invalid = HTTPFailure(416, "Unsatisfiable byte range", contentRange: "bytes */\(size)")
    let ends = spec.dropFirst(6).split(separator: "-", omittingEmptySubsequences: false)
    guard ends.count == 2, size > 0, ends.allSatisfy({ $0.utf8.allSatisfy { (48...57).contains($0) } }) else { throw invalid }
    if ends[0].isEmpty {
        guard let count = Int64(ends[1]), count > 0 else { throw invalid }
        return (size - min(count, size))...(size - 1)
    }
    guard let start = Int64(ends[0]) else { throw invalid }
    let end = ends[1].isEmpty ? size - 1 : min(Int64(ends[1]) ?? .max, size - 1)
    guard start <= end else { throw invalid }
    return start...end
}

public func mediaType(_ filename: String) -> String {
    let types = [
        "mkv": "video/x-matroska", "mk3d": "video/x-matroska", "mp4": "video/mp4", "m4v": "video/mp4",
        "webm": "video/webm", "mov": "video/quicktime", "avi": "video/x-msvideo", "ts": "video/mp2t",
        "mts": "video/mp2t", "m2ts": "video/mp2t", "mpg": "video/mpeg", "mpeg": "video/mpeg", "vob": "video/mpeg",
        "ogv": "video/ogg", "wmv": "video/x-ms-wmv", "3gp": "video/3gpp", "flv": "video/x-flv",
        "mka": "audio/x-matroska", "mp3": "audio/mpeg", "m4a": "audio/mp4", "flac": "audio/flac", "aac": "audio/aac",
        "ogg": "audio/ogg", "opus": "audio/ogg", "wav": "audio/wav", "srt": "application/x-subrip", "vtt": "text/vtt",
    ]
    return types[(filename as NSString).pathExtension.lowercased()] ?? "application/octet-stream"
}

/// stremio-core ships a default "Local Files" addon at `/local-addon/manifest.json` on this port.
/// This app does not search the device, so it answers as a valid addon with no results.
public func localAddonResponse(_ path: String) -> String? {
    if path == "/local-addon/manifest.json" {
        return #"{"id":"org.stremio.local","version":"1.10.0","name":"Local Files (without catalog support)","description":"This app does not search device files, so this addon never lists streams.","types":["movie","series","other"],"resources":[{"name":"meta","types":["other"],"idPrefixes":["local:","bt:"]},{"name":"stream","types":["movie","series"],"idPrefixes":["tt"]}],"catalogs":[],"behaviorHints":{"adult":false,"p2p":false,"configurable":false,"configurationRequired":false}}"#
    }
    let parts = path.split(separator: "/", omittingEmptySubsequences: false)
    let isStream = parts.count == 5 && parts[1] == "local-addon" && parts[2] == "stream"
        && !parts[3].isEmpty && parts[4].count > 5 && parts[4].hasSuffix(".json")
    return isStream ? #"{"streams":[]}"# : nil
}

func statusText(_ code: Int) -> String {
    [200: "OK", 204: "No Content", 206: "Partial Content", 400: "Bad Request", 403: "Forbidden", 404: "Not Found",
     405: "Method Not Allowed", 408: "Request Timeout", 411: "Length Required", 413: "Content Too Large",
     416: "Range Not Satisfiable", 431: "Request Header Fields Too Large", 502: "Bad Gateway",
     503: "Service Unavailable"][code] ?? "Error"
}
