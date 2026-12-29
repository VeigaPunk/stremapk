import Foundation

/// What stremio-web's Settings > Streaming screen reads with `GET /settings` and writes back
/// whole with `POST /settings`. The cache size and the connection limit are applied; the other
/// profile numbers are kept and echoed so that the profile picker stays consistent.
public struct ServerSettings: Equatable {
    public static let defaultCacheBytes: Int64 = 2 * 1024 * 1024 * 1024

    /// Disk room for torrents nobody watches any more; nil is no limit, 0 deletes once idle.
    public var cacheSize: Int64? = ServerSettings.defaultCacheBytes
    public var maxConnections = 55
    public var handshakeTimeout: Int64 = 20_000
    public var requestTimeout: Int64 = 4_000
    public var speedSoftLimit = 2_621_440.0
    public var speedHardLimit = 3_670_016.0
    public var minPeersForStable: Int64 = 5

    public init() {}

    private var stored: [String: Any] {
        [
            "cacheSize": cacheSize.map { $0 as Any } ?? NSNull(),
            "btMaxConnections": maxConnections,
            "btHandshakeTimeout": handshakeTimeout,
            "btRequestTimeout": requestTimeout,
            "btDownloadSpeedSoftLimit": speedSoftLimit,
            "btDownloadSpeedHardLimit": speedHardLimit,
            "btMinPeersForStable": minPeersForStable,
        ]
    }

    public func json(version: String) -> String {
        var values = stored
        values["serverVersion"] = version
        values["appPath"] = "app"
        values["cacheRoot"] = "cache"
        values["remoteHttps"] = ""
        values["transcodeProfile"] = NSNull()
        values["proxyStreamsEnabled"] = false
        return jsonText(["baseUrl": StreamServer.baseURL, "values": values, "options": [Any]()])
    }

    /// Applies the fields present in a POSTed body; missing or odd fields keep their value.
    public func merged(with body: [String: Any]) -> ServerSettings {
        func number(_ key: String) -> Double? { (body[key] as? NSNumber)?.doubleValue }
        func whole(_ key: String, _ fallback: Int64, _ range: ClosedRange<Double>) -> Int64 {
            guard let value = number(key), !value.isNaN else { return fallback }
            return Int64(min(max(value, range.lowerBound), range.upperBound))
        }
        func speed(_ key: String, _ fallback: Double) -> Double {
            guard let value = number(key), value.isFinite, value >= 0 else { return fallback }
            return value
        }
        var next = self
        if body["cacheSize"] is NSNull {
            next.cacheSize = nil
        } else if let bytes = number("cacheSize") {
            next.cacheSize = bytes.isNaN || bytes < 0 ? Self.defaultCacheBytes : (bytes >= 9e18 ? nil : Int64(bytes))
        }
        // Stremio's own profiles range 35...400 connections; the default profile uses 55.
        next.maxConnections = Int(whole("btMaxConnections", Int64(maxConnections), 10...400))
        next.handshakeTimeout = whole("btHandshakeTimeout", handshakeTimeout, 0...600_000)
        next.requestTimeout = whole("btRequestTimeout", requestTimeout, 0...600_000)
        next.minPeersForStable = whole("btMinPeersForStable", minPeersForStable, 0...1_000)
        next.speedSoftLimit = speed("btDownloadSpeedSoftLimit", speedSoftLimit)
        next.speedHardLimit = speed("btDownloadSpeedHardLimit", speedHardLimit)
        return next
    }

    public func save(to file: URL) {
        try? Data(jsonText(stored).utf8).write(to: file, options: .atomic)
    }

    /// Settings saved by an earlier run, or the defaults when absent or unreadable.
    public static func load(from file: URL) -> ServerSettings {
        guard let data = try? Data(contentsOf: file),
              let body = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else { return ServerSettings() }
        return ServerSettings().merged(with: body)
    }
}

/// JSON text that is also safe inside a script.
public func jsonText(_ value: Any) -> String {
    guard let data = try? JSONSerialization.data(withJSONObject: value, options: [.fragmentsAllowed, .sortedKeys]) else { return "null" }
    return String(decoding: data, as: UTF8.self)
        .replacingOccurrences(of: "\u{2028}", with: "\\u2028")
        .replacingOccurrences(of: "\u{2029}", with: "\\u2029")
}
