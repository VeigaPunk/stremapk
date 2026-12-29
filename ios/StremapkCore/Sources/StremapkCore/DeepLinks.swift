import Foundation

/// Maps `stremio://` links onto the stremio-web hash router.
///
/// - `stremio:///detail/movie/tt0111161` -> `#/detail/movie/tt0111161`
/// - `stremio://host.tld/path/manifest.json` -> `#/addons?addon=<https url>`
///
/// Any app or page can send these links, so a `player` link opens the title's page instead of
/// starting a stream the sender chose, and `streamingServerUrl`, which silently points the app
/// at another server, is dropped.
public enum DeepLinks {
    public static func hash(for link: String?) -> String? {
        guard let link, link.lowercased().hasPrefix("stremio:") else { return nil }
        var rest = link.dropFirst(8).drop { $0 == "/" }
        if rest.hasPrefix("#") { rest = rest.dropFirst().drop { $0 == "/" } }
        if rest.isEmpty { return "#/" }
        let path = String(rest.prefix { $0 != "?" })
        let segments = path.components(separatedBy: "/")
        if segments[0].contains("."), path.hasSuffix("manifest.json") {
            let encoded = "https://\(rest)".addingPercentEncoding(withAllowedCharacters: unreserved) ?? ""
            return "#/addons?addon=" + encoded
        }
        if segments.contains(where: { $0 == "." || $0 == ".." }) { return "#/" }
        if segments[0] == "player" {
            // /player/:stream/:streamTransportUrl/:metaTransportUrl/:type/:id/:videoId
            func part(_ i: Int) -> String { i < segments.count ? segments[i] : "" }
            if part(4).isEmpty || part(5).isEmpty { return "#/" }
            return "#/detail/\(part(4))/\(part(5))" + (part(6).isEmpty ? "" : "/" + part(6))
        }
        let query = rest.dropFirst(path.count + 1).split(separator: "&").filter { field in
            // URLSearchParams decodes names, so `streamingServer%55rl` must be caught too.
            let name = field.prefix { $0 != "=" }.replacingOccurrences(of: "+", with: " ").removingPercentEncoding
            return name.map { $0.lowercased() != "streamingserverurl" } ?? false
        }
        return "#/" + path + (query.isEmpty ? "" : "?" + query.joined(separator: "&"))
    }

    private static let unreserved = CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~")
}
