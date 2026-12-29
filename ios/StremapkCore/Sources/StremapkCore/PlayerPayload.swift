import Foundation

/// External subtitle file supplied by the web layer (docs/contract.md, 2).
public struct SubtitleSource: Equatable {
    public let url: String
    public let lang: String?
    public let label: String?
    public let mimeType: String?
}

public struct PayloadError: Error, Equatable {
    public let message: String
}

/// `StremioNative.play` payload (docs/contract.md, 2). Times are milliseconds.
public struct PlayerPayload: Equatable {
    public static let maxJSONCharacters = 512 * 1024
    static let maxSubtitles = 200
    static let maxTrackers = 64
    static let maxText = 512
    static let maxURL = 8 * 1024

    public var url: String
    public var title: String
    public var subtitle: String?
    public var poster: String?
    public var startPositionMs: Int64
    public var isTorrent: Bool
    public var trackers: [String]
    public var subtitles: [SubtitleSource]
    /// Preferred track languages from the Stremio profile (ISO 639-2, such as `eng`).
    public var audioLanguage: String?
    public var subtitlesLanguage: String?
    /// Addon `behaviorHints.proxyHeaders.request`, already filtered.
    public var requestHeaders: [RequestHeaders.Field]
    /// Addon `behaviorHints.proxyHeaders.response["content-type"]`: a stream type hint.
    public var contentType: String?

    public static func parse(_ json: String?) throws -> PlayerPayload {
        guard let json, !json.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { throw PayloadError(message: "Empty play payload") }
        guard json.utf16.count <= maxJSONCharacters else { throw PayloadError(message: "Play payload is too large") }
        guard let object = (try? JSONSerialization.jsonObject(with: Data(json.utf8))) as? [String: Any] else {
            throw PayloadError(message: "Play payload is not a JSON object")
        }
        guard let url = text(object["url"], maxURL) else { throw PayloadError(message: "Play payload has no url") }
        guard isHTTP(url) else { throw PayloadError(message: "Unsupported stream url") }
        let start = (object["startPositionMs"] as? NSNumber)?.doubleValue ?? 0
        return PlayerPayload(
            url: url,
            title: text(object["title"]) ?? "Untitled",
            subtitle: text(object["subtitle"]),
            poster: text(object["poster"], maxURL).flatMap { isHTTP($0) ? $0 : nil },
            startPositionMs: start.isFinite ? Int64(min(max(start, 0), 1e15)) : 0,
            isTorrent: object["isTorrent"] as? Bool ?? false,
            trackers: Array((object["trackers"] as? [Any] ?? []).compactMap { text($0, maxURL) }.prefix(maxTrackers)),
            subtitles: Array((object["subtitles"] as? [Any] ?? []).compactMap(source).prefix(maxSubtitles)),
            audioLanguage: text(object["audioLanguage"]),
            subtitlesLanguage: text(object["subtitlesLanguage"]),
            requestHeaders: RequestHeaders.sanitize(
                (object["requestHeaders"] as? [String: Any] ?? [:]).compactMap { name, value in
                    (value as? String).map { RequestHeaders.Field(name: name, value: $0) }
                }.sorted { $0.name < $1.name }
            ),
            contentType: text(object["contentType"])
        )
    }

    /// Lenient on purpose: stream URLs are passed on exactly as received.
    public static func isHTTP(_ url: String) -> Bool {
        url.range(of: "^https?://[^/?#\\s]+", options: [.regularExpression, .caseInsensitive]) != nil
    }

    /// Trimmed, not empty and at most `limit` characters; longer values are dropped, not cut.
    private static func text(_ value: Any?, _ limit: Int = maxText) -> String? {
        guard let value = (value as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
              !value.isEmpty, value.utf16.count <= limit else { return nil }
        return value
    }

    private static func source(_ value: Any) -> SubtitleSource? {
        guard let item = value as? [String: Any], let url = text(item["url"], maxURL), isHTTP(url) else { return nil }
        return SubtitleSource(url: url, lang: text(item["lang"]), label: text(item["label"]) ?? text(item["origin"]), mimeType: text(item["mimeType"]))
    }
}

/// Filters addon request headers before they reach the network.
public enum RequestHeaders {
    public struct Field: Equatable {
        public let name: String
        public let value: String
        public init(name: String, value: String) {
            self.name = name
            self.value = value
        }
    }

    static let maxHeaders = 16
    static let maxName = 64
    static let maxValue = 2048
    static let maxTotal = 8192

    /// Fields an addon must not set: hop-by-hop and framing fields (RFC 9110, 7.6.1), the target
    /// host, and the range and encoding the player negotiates itself. `Proxy-*` goes by prefix.
    private static let blocked: Set<String> = [
        "host", "content-length", "content-encoding", "transfer-encoding", "connection", "keep-alive",
        "te", "trailer", "upgrade", "expect", "range", "if-range", "accept-encoding", "x-stremapk-key",
    ]

    public static func sanitize(_ fields: [Field]) -> [Field] {
        var out: [Field] = []
        var seen: Set<String> = []
        var total = 0
        for field in fields {
            if out.count == maxHeaders { break }
            let key = field.name.lowercased()
            guard field.name.utf8.count <= maxName, isToken(field.name),
                  !blocked.contains(key), !key.hasPrefix("proxy-"), seen.insert(key).inserted else { continue }
            let value = field.value.trimmingCharacters(in: .whitespacesAndNewlines)
            guard value.utf8.count <= maxValue, value.utf8.allSatisfy({ $0 == 9 || (32...126).contains($0) }),
                  total + field.name.utf8.count + value.utf8.count <= maxTotal else { continue }
            total += field.name.utf8.count + value.utf8.count
            out.append(Field(name: field.name, value: value))
        }
        return out
    }
}

/// Scheme, host and port of an HTTP(S) URL; the default port is made explicit.
public struct Origin: Equatable {
    public let scheme: String
    public let host: String
    public let port: Int

    public init?(_ url: URL?) {
        guard let url, let scheme = url.scheme?.lowercased(), scheme == "http" || scheme == "https",
              let host = url.host?.lowercased(), !host.isEmpty else { return nil }
        self.scheme = scheme
        self.host = host
        port = url.port ?? (scheme == "https" ? 443 : 80)
    }

    public var isLoopback: Bool { host == "localhost" || host.hasPrefix("127.") || host == "::1" || host == "[::1]" }
    var text: String { "\(scheme)://\(host.contains(":") && !host.hasPrefix("[") ? "[\(host)]" : host):\(port)" }
}
