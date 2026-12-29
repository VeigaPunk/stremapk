import Foundation

/// HLS and DASH are playlists: they are not a file that can be saved.
public enum StreamType {
    private static let playlistTypes: Set<String> = [
        "application/vnd.apple.mpegurl", "application/x-mpegurl", "audio/mpegurl", "audio/x-mpegurl", "application/dash+xml",
    ]

    public static func isPlaylist(contentType: String?) -> Bool {
        guard let essence = contentType?.split(separator: ";").first?.trimmingCharacters(in: .whitespaces).lowercased() else { return false }
        return playlistTypes.contains(essence)
    }

    public static func isPlaylist(url: String) -> Bool {
        let bare = url.split(separator: "#", omittingEmptySubsequences: false)[0]
        let parts = bare.split(separator: "?", maxSplits: 1, omittingEmptySubsequences: false)
        let path = parts[0].lowercased()
        if path.hasSuffix(".m3u8") || path.hasSuffix(".m3u") || path.hasSuffix(".mpd") { return true }
        // Smooth Streaming style `/Manifest(format=m3u8-aapl)` and `(format=mpd-time-csf)`.
        if path.contains("format=m3u8") || path.contains("format=mpd") { return true }
        guard parts.count == 2 else { return false }
        return parts[1].lowercased().split(separator: "&").contains { field in
            let pair = field.split(separator: "=", maxSplits: 1)
            return pair.count == 2 && ["format", "type", "ext", "extension", "output", "container"].contains(pair[0])
                && ["m3u8", "hls", "m3u", "mpd", "dash"].contains(pair[1])
        }
    }
}

public enum PictureSize: String, CaseIterable { case fit = "Fit", fill = "Fill" }

public enum SubtitleSize: String, CaseIterable {
    case small = "Small", normal = "Normal", large = "Large", huge = "Huge"
    public var scale: Double { [.small: 0.75, .normal: 1, .large: 1.35, .huge: 1.75][self]! }
}

public let playbackSpeeds: [Float] = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2]

/// `1` -> `1×`, `1.25` -> `1.25×`.
public func speedLabel(_ speed: Float) -> String {
    let text = String(speed)
    return (text.hasSuffix(".0") ? String(text.dropLast(2)) : text) + "×"
}

public func formatTime(_ milliseconds: Int64) -> String {
    guard milliseconds >= 0 else { return "--:--" }
    let total = milliseconds / 1000
    let (h, m, s) = (total / 3600, total % 3600 / 60, total % 60)
    return h > 0 ? String(format: "%d:%02d:%02d", Int(h), Int(m), Int(s)) : String(format: "%d:%02d", Int(m), Int(s))
}

/// What the error pane says for an HTTP answer; `body` is the server's own plain-text reason.
public func httpErrorMessage(_ code: Int, body: String) -> String {
    if !body.isEmpty { return "The stream answered HTTP \(code).\n\(body)" }
    let hint: String
    switch code {
    case 401, 403: hint = "The link may have expired. Go back and pick the stream again."
    case 404, 410: hint = "The file is no longer there. Go back and pick another stream."
    case 429: hint = "The source gets too many requests. Wait a moment, then retry."
    case 500...599: hint = "The source has a problem. Retry, or pick another stream."
    default: hint = ""
    }
    return "The stream answered HTTP \(code)." + (hint.isEmpty ? "" : "\n" + hint)
}

/// The English name of a language code or BCP 47 tag; nil when it is unknown or says nothing.
public func languageName(_ code: String?) -> String? {
    guard let code = code?.trimmingCharacters(in: .whitespaces).lowercased(), !code.isEmpty, code != "und", code.count <= 12 else { return nil }
    // Codes subtitle addons use beside ISO 639.
    let odd = ["pob": "pt-BR", "zht": "zh-Hant", "zhe": "zh", "spl": "es-419", "ea": "es", "scc": "sr"]
    let tag = odd[code] ?? code
    guard let name = Locale(identifier: "en").localizedString(forIdentifier: tag), name.lowercased() != tag.lowercased(),
          !name.lowercased().contains("unknown") else { return nil }
    return name
}

/// Two codes for one language: `en`, `eng` and `en-US` are the same here.
public func sameLanguage(_ a: String?, _ b: String?) -> Bool {
    guard let a, let b else { return false }
    func base(_ code: String) -> String {
        let first = String(code.lowercased().prefix { $0 != "-" && $0 != "_" })
        if first == "pob" { return "Portuguese" }
        return Locale(identifier: "en").localizedString(forLanguageCode: first)?.lowercased() ?? first
    }
    return base(a).lowercased() == base(b).lowercased()
}
