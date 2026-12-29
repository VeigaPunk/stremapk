import Foundation
import XCTest
@testable import StremapkCore

final class ProtocolTests: XCTestCase {
    private let sample = String(repeating: "A4", count: 20)

    private func code(_ body: () throws -> Void) -> Int? {
        do { try body(); return nil } catch { return (error as? HTTPFailure)?.code }
    }

    func testByteRanges() throws {
        XCTAssertNil(try byteRange(nil, size: 10))
        XCTAssertEqual(try byteRange("bytes=0-0", size: 10), 0...0)
        XCTAssertEqual(try byteRange("bytes=6-", size: 10), 6...9)
        XCTAssertEqual(try byteRange("bytes=6-999", size: 10), 6...9)
        XCTAssertEqual(try byteRange("bytes=-2", size: 10), 8...9)
        XCTAssertEqual(try byteRange("Bytes=-200", size: 10), 0...9)
        XCTAssertEqual(try byteRange("bytes=4500000000-", size: 5_000_000_000), 4_500_000_000...4_999_999_999)
        XCTAssertEqual(try byteRange("bytes=2-99999999999999999999", size: 10), 2...9)
        XCTAssertNil(try byteRange("items=0-1", size: 10))
        XCTAssertNil(try byteRange("bytes=0-1,4-5", size: 10))
        for header in ["bytes=2-1", "bytes=10-", "bytes=-0", "bytes=-", "bytes=+1-", "bytes=9223372036854775808-"] {
            XCTAssertThrowsError(try byteRange(header, size: 10), header) {
                XCTAssertEqual($0 as? HTTPFailure, HTTPFailure(416, "Unsatisfiable byte range", contentRange: "bytes */10"))
            }
        }
        XCTAssertEqual(code { _ = try byteRange("bytes=0-0", size: 0) }, 416)
    }

    func testTorrentPaths() throws {
        let query = "tr=tracker%3Ahttps%3A%2F%2Fexample.org%2Fa%3Fx%3D1%26y%3D2&tr=udp://t.example:123/announce&tr=dht:\(sample)&f=Episode+2&f=1080p"
        XCTAssertEqual(
            try parseTorrentPath("/\(sample)/-1/display%20name.mp4", query: query),
            TorrentPath(hash: sample.lowercased(), index: -1, trackers: ["https://example.org/a?x=1&y=2", "udp://t.example:123/announce"], includes: ["Episode 2", "1080p"])
        )
        XCTAssertEqual(try parseTorrentPath("/\(sample)/2", query: ""), TorrentPath(hash: sample.lowercased(), index: 2, trackers: [], includes: []))
        let base32 = "AAAQEAYEAUDAOCAJBIFQYDIOB4IBCEQT"
        XCTAssertEqual(try parseTorrentPath("/\(base32)/1", query: nil).hash, "000102030405060708090a0b0c0d0e0f10111213")
        XCTAssertEqual(hexInfoHash(base32.lowercased()), hexInfoHash(base32))
        for path in ["/wrong/0", "/\(sample)/-2", "/\(sample)/0/name/extra", "/\(sample)/2147483648", "/\(sample)/%2e%2e", "/\(sample)/", "/\(sample)/x", "/\(sample)00/0", "/\(sample)/0/stats.json"] {
            XCTAssertThrowsError(try parseTorrentPath(path, query: nil), path)
        }
    }

    func testRequestHeads() throws {
        let head = try parseRequestHead("GET /a%20b?x=1?2 HTTP/1.1\r\nHost: 127.0.0.1:11470\r\nAccept: a\r\naccept: b")
        XCTAssertEqual(head.path, "/a%20b")
        XCTAssertEqual(head.query, "x=1?2")
        XCTAssertEqual(head["accept"], "a, b")
        for bad in ["GET /", "GET / HTTP/2", "GET http://x/ HTTP/1.1", "GET //x/ HTTP/1.1", "GET /%zz HTTP/1.1", "GET /?f=%E HTTP/1.1",
                    "GET / HTTP/1.1\r\nHost : x", "GET / HTTP/1.1\r\nHost: a\r\nhost: b", "GET / HTTP/1.1\r\nRange: bytes=0-1\r\nRange: bytes=0-2"] {
            XCTAssertEqual(code { _ = try parseRequestHead(bad) }, 400, bad)
        }
    }

    func testCallers() throws {
        func check(_ fields: String) -> Int? { code { try checkCaller(parseRequestHead("GET / HTTP/1.1\r\n" + fields)) } }
        XCTAssertNil(check("Host: 127.0.0.1:11470"))
        XCTAssertNil(check("Host: localhost"))
        XCTAssertNil(check("Host: [::1]:11470"))
        XCTAssertNil(check("Host: 127.0.0.1:11470\r\nOrigin: http://127.0.0.1:11470\r\nSec-Fetch-Site: cross-site"))
        XCTAssertNil(check("Host: 127.0.0.1:11470\r\nSec-Fetch-Site: same-origin"))
        XCTAssertEqual(check("Accept: x"), 400)
        for fields in ["Host: evil.example:11470", "Host: 127.0.0.1.evil.example", "Host: 127.0.0.1:", "Host: [::1", "Host: 127.0.0.1\r\nOrigin: https://evil.example",
                       "Host: 127.0.0.1\r\nOrigin: null", "Host: 127.0.0.1\r\nSec-Fetch-Site: cross-site"] {
            XCTAssertEqual(check(fields), 403, fields)
        }
    }

    func testLocalAddonAndTypes() {
        XCTAssertTrue(localAddonResponse("/local-addon/manifest.json")!.contains(#""version":"1.10.0""#))
        XCTAssertEqual(localAddonResponse("/local-addon/stream/series/tt0944947:1:2.json"), #"{"streams":[]}"#)
        for path in ["/local-addon/meta/other/bt:abc.json", "/local-addon/stream/movie/../../settings.json", "/local-addon/"] { XCTAssertNil(localAddonResponse(path)) }
        XCTAssertEqual(mediaType("Episode.MKV"), "video/x-matroska")
        XCTAssertEqual(mediaType("README"), "application/octet-stream")
    }

    func testSettings() throws {
        var settings = ServerSettings().merged(with: ["cacheSize": NSNull(), "btMaxConnections": 9999, "btRequestTimeout": -4, "btDownloadSpeedSoftLimit": "x"])
        XCTAssertNil(settings.cacheSize)
        XCTAssertEqual(settings.maxConnections, 400)
        XCTAssertEqual(settings.requestTimeout, 0)
        XCTAssertEqual(settings.speedSoftLimit, ServerSettings().speedSoftLimit)
        settings = settings.merged(with: ["cacheSize": 0])
        XCTAssertEqual(settings.cacheSize, 0)
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        settings.save(to: file)
        XCTAssertEqual(ServerSettings.load(from: file), settings)
        let body = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(settings.json(version: "1").utf8)) as? [String: Any])
        XCTAssertEqual(body["baseUrl"] as? String, "http://127.0.0.1:11470/")
        XCTAssertEqual(Set((body["values"] as! [String: Any]).keys).count, 13)
    }
}

final class PlayerTests: XCTestCase {
    func testPayload() throws {
        let json = #"{"url":" http://127.0.0.1:11470/ab/0?tr=x ","title":"","subtitle":"S01E01","poster":"file:///x","startPositionMs":1500.7,"isTorrent":true,"trackers":["udp://a",3,""],"subtitles":[{"url":"https://s/1","lang":"eng","origin":"addon"},{"url":"ftp://x"},4],"requestHeaders":{"Referer":"https://a/","Host":"x","X-Bad":"a\nb","n":1},"contentType":null}"#
        let payload = try PlayerPayload.parse(json)
        XCTAssertEqual(payload.url, "http://127.0.0.1:11470/ab/0?tr=x")
        XCTAssertEqual(payload.title, "Untitled")
        XCTAssertNil(payload.poster)
        XCTAssertEqual(payload.startPositionMs, 1500)
        XCTAssertEqual(payload.trackers, ["udp://a"])
        XCTAssertEqual(payload.subtitles, [SubtitleSource(url: "https://s/1", lang: "eng", label: "addon", mimeType: nil)])
        XCTAssertEqual(payload.requestHeaders, [.init(name: "Referer", value: "https://a/")])
        for (bad, message) in [("", "Empty play payload"), ("[]", "Play payload is not a JSON object"), ("{}", "Play payload has no url"), (#"{"url":"file:///etc"}"#, "Unsupported stream url")] {
            XCTAssertThrowsError(try PlayerPayload.parse(bad)) { XCTAssertEqual(($0 as? PayloadError)?.message, message) }
        }
    }

    func testRequestHeaderLimits() {
        typealias Field = RequestHeaders.Field
        XCTAssertEqual(RequestHeaders.sanitize([Field(name: "A", value: " 1 "), Field(name: "a", value: "2"), Field(name: "Proxy-X", value: "3"), Field(name: "b c", value: "4"), Field(name: "É", value: "5")]), [Field(name: "A", value: "1")])
        XCTAssertEqual(RequestHeaders.sanitize((0..<40).map { Field(name: "h\($0)", value: "v") }).count, 16)
        XCTAssertEqual(RequestHeaders.sanitize([Field(name: "a", value: String(repeating: "x", count: 2049))]), [])
    }

    func testDeepLinks() {
        let cases: [(String?, String?)] = [
            (nil, nil), ("https://x", nil), ("stremio://", "#/"), ("stremio:///detail/movie/tt0111161", "#/detail/movie/tt0111161"),
            ("stremio://detail/series/tt1/tt1:1:1", "#/detail/series/tt1/tt1:1:1"),
            ("STREMIO://host.tld/a/manifest.json", "#/addons?addon=https%3A%2F%2Fhost.tld%2Fa%2Fmanifest.json"),
            ("stremio:///player/s/t/m/movie/tt1/tt1", "#/detail/movie/tt1/tt1"), ("stremio:///player/s", "#/"), ("stremio:///a/../b", "#/"),
            ("stremio:///search?search=x&streamingServer%55rl=http://evil", "#/search?search=x"),
        ]
        for (link, expected) in cases { XCTAssertEqual(DeepLinks.hash(for: link), expected, link ?? "nil") }
    }

    func testDownloadNames() {
        func name(_ title: String, _ subtitle: String?, _ url: String, _ type: String? = nil, _ disposition: String? = nil) -> String {
            DownloadName.make(title: title, subtitle: subtitle, url: url, contentType: type, contentDisposition: disposition)
        }
        XCTAssertEqual(name("Breaking Bad", "S01E01 · Pilot", "http://127.0.0.1:11470/abc/0", "video/x-matroska"), "Breaking Bad S01E01 · Pilot.mkv")
        XCTAssertEqual(name("A/B: C?  \"D\"", nil, "http://127.0.0.1:11470/abc/0.mkv"), "A B C D.mkv")
        XCTAssertEqual(name("Film", nil, "https://h/x/movie.MP4?token=a.b", "video/webm"), "Film.mp4")
        XCTAssertEqual(name("Film", nil, "https://h/x/movie.mp4", nil, "attachment; filename=\"film.final.webm\""), "Film.webm")
        XCTAssertEqual(name("Film", nil, "https://h/x", "application/octet-stream"), "Film.bin")
        XCTAssertEqual(name("  ", nil, "http://h/a.mkv"), "Stremapk download.mkv")
        XCTAssertLessThanOrEqual(name(String(repeating: "x", count: 300), nil, "http://h/x").count, 124)
    }

    func testWords() {
        XCTAssertEqual(playbackSpeeds.map(speedLabel), ["0.5×", "0.75×", "1×", "1.25×", "1.5×", "1.75×", "2×"])
        XCTAssertEqual([-1, 0, 61_000, 3_725_000].map(formatTime), ["--:--", "0:00", "1:01", "1:02:05"])
        XCTAssertTrue(httpErrorMessage(403, body: "").contains("expired"))
        XCTAssertEqual(httpErrorMessage(503, body: "No peers"), "The stream answered HTTP 503.\nNo peers")
        XCTAssertEqual(languageName("eng"), "English")
        XCTAssertNil(languageName("und"))
        XCTAssertTrue(sameLanguage("eng", "en-US"))
        XCTAssertFalse(sameLanguage("eng", "por"))
        for url in ["https://h/a.M3U8?x", "https://h/play?format=m3u8", "https://h/Manifest(format=mpd-time-csf)"] { XCTAssertTrue(StreamType.isPlaylist(url: url), url) }
        XCTAssertFalse(StreamType.isPlaylist(url: "https://h/a.mp4?next=b.m3u8"))
        XCTAssertTrue(StreamType.isPlaylist(contentType: "Application/X-mpegURL; charset=utf-8"))
    }
}
