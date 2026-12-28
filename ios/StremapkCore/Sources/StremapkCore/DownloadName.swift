import Foundation

/// File name for a saved stream: the title on screen, plus the extension the response, the URL
/// or the type points at.
public enum DownloadName {
    private static let allowed: Set<String> = [
        "mkv", "mp4", "m4v", "mov", "avi", "webm", "ts", "m2ts", "mpg", "mpeg", "wmv", "flv",
        "3gp", "ogv", "ogm", "mka", "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav",
    ]
    private static let byType = [
        "video/mp4": "mp4", "video/x-matroska": "mkv", "video/matroska": "mkv", "video/webm": "webm",
        "video/quicktime": "mov", "video/x-msvideo": "avi", "video/avi": "avi", "video/mp2t": "ts",
        "video/mpeg": "mpg", "video/x-flv": "flv", "video/3gpp": "3gp", "video/ogg": "ogv", "video/x-ms-wmv": "wmv",
        "audio/mpeg": "mp3", "audio/mp4": "m4a", "audio/flac": "flac", "audio/ogg": "ogg",
        "audio/x-matroska": "mka", "audio/webm": "webm",
    ]

    public static func make(title: String, subtitle: String?, url: String, contentType: String?, contentDisposition: String?) -> String {
        base(title, subtitle) + "." + (known(fileName(in: contentDisposition)) ?? known(url) ?? mime(contentType) ?? "bin")
    }

    private static func base(_ title: String, _ subtitle: String?) -> String {
        let raw = subtitle.map { $0.trimmingCharacters(in: .whitespaces).isEmpty ? title : "\(title) \($0)" } ?? title
        let edges = CharacterSet(charactersIn: " .")
        let clean = String(String.UnicodeScalarView(raw.unicodeScalars.map { "\\/:*?\"<>|".unicodeScalars.contains($0) || $0.value < 32 || $0.value == 127 ? " " : $0 }))
            .split(separator: " ").joined(separator: " ").trimmingCharacters(in: edges)
        let capped = String(clean.prefix(120)).trimmingCharacters(in: edges)
        return capped.isEmpty ? "Stremapk download" : capped
    }

    /// The allowed extension of the last path segment, if it has one.
    private static func known(_ nameOrURL: String?) -> String? {
        guard let bare = nameOrURL?.split(separator: "?", omittingEmptySubsequences: false).first?.split(separator: "#", omittingEmptySubsequences: false).first else { return nil }
        let segment = bare.split(whereSeparator: { $0 == "/" || $0 == "\\" }).last ?? ""
        guard let dot = segment.lastIndex(of: ".") else { return nil }
        let ending = segment[segment.index(after: dot)...].lowercased()
        return allowed.contains(ending) ? ending : nil
    }

    /// The file name of a `Content-Disposition` header; `filename*` wins over `filename`.
    private static func fileName(in disposition: String?) -> String? {
        guard let disposition else { return nil }
        for key in ["filename*=", "filename="] {
            guard let at = disposition.range(of: key, options: .caseInsensitive) else { continue }
            let tail = disposition[at.upperBound...].drop { $0 == " " }
            let value = tail.hasPrefix("\"") ? tail.dropFirst().prefix { $0 != "\"" } : tail.prefix { $0 != ";" }
            let name = value.range(of: "''").map { value[$0.upperBound...] } ?? value
            if !name.trimmingCharacters(in: .whitespaces).isEmpty { return String(name).trimmingCharacters(in: .whitespaces) }
        }
        return nil
    }

    private static func mime(_ value: String?) -> String? {
        value?.split(separator: ";").first.flatMap { byType[$0.trimmingCharacters(in: .whitespaces).lowercased()] }
    }
}
