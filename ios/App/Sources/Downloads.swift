import Foundation
import StremapkCore
import UIKit

/// Saves the stream on screen to the app's folder in the Files app, one at a time. The bytes come
/// from the same address the player uses, so torrents and guarded streams work too.
@MainActor
final class Downloads: ObservableObject {
    enum State: Equatable {
        case idle
        case running(url: String, bytes: Int64, total: Int64)
        case done(url: String, name: String)
        case failed(url: String, message: String)
    }

    @Published private(set) var state = State.idle
    private var transfer: FileTransfer?
    private var time = UIBackgroundTaskIdentifier.invalid

    /// 0...100 while `url` is being saved and its size is known.
    func percent(of url: String) -> Int? {
        guard case .running(url, let bytes, let total) = state, total > 0 else { return nil }
        return Int(min(bytes * 100 / total, 100))
    }

    func isRunning(_ url: String) -> Bool { if case .running(url, _, _) = state { return true } else { return false } }

    /// `address` is where the bytes are fetched, `payload.url` what the page called the stream.
    func start(_ payload: PlayerPayload, from address: String) -> Bool {
        if case .running = state { return false }
        guard let url = URL(string: address) else { return false }
        let key = payload.url
        state = .running(url: key, bytes: 0, total: -1)
        let next = FileTransfer(url: url) { [weak self] news in
            Task { @MainActor in self?.took(news, key: key, payload: payload) }
        }
        transfer = next
        next.start()
        return true
    }

    func cancel() {
        transfer?.cancel()
        finish(.idle)
    }

    /// iOS lets an app go on for about half a minute after it leaves the screen. Later the download
    /// waits and picks up where it was once the app is back.
    func left() {
        guard case .running = state, time == .invalid else { return }
        time = UIApplication.shared.beginBackgroundTask { [weak self] in MainActor.assumeIsolated { self?.release() } }
    }

    private func release() {
        if time != .invalid { UIApplication.shared.endBackgroundTask(time) }
        time = .invalid
    }

    private func finish(_ new: State) {
        transfer = nil
        state = new
        release()
    }

    private func took(_ news: FileTransfer.News, key: String, payload: PlayerPayload) {
        guard isRunning(key) else { return }
        switch news {
        case .progress(let bytes, let total): state = .running(url: key, bytes: bytes, total: total)
        case .failed(let message): finish(.failed(url: key, message: message))
        case .done(let file, let type, let disposition):
            let name = DownloadName.make(title: payload.title, subtitle: payload.subtitle, url: payload.url, contentType: type, contentDisposition: disposition)
            do { finish(.done(url: key, name: try Self.keep(file, as: name))) } catch { finish(.failed(url: key, message: error.localizedDescription)) }
        }
    }

    private static func keep(_ file: URL, as name: String) throws -> String {
        let folder = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let base = (name as NSString).deletingPathExtension, ending = (name as NSString).pathExtension
        for n in 1...999 {
            let free = n == 1 ? name : "\(base) (\(n)).\(ending)"
            let target = folder.appendingPathComponent(free)
            if FileManager.default.fileExists(atPath: target.path) { continue }
            try FileManager.default.moveItem(at: file, to: target)
            return free
        }
        throw CocoaError(.fileWriteFileExists)
    }
}

/// One file over HTTP. After an interruption it goes on from the bytes it already has.
private final class FileTransfer: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    enum News {
        case progress(Int64, Int64)
        case done(URL, type: String?, disposition: String?)
        case failed(String)
    }

    private static let attempts = 6
    private let url: URL
    private let tell: (News) -> Void
    private let file = FileManager.default.temporaryDirectory.appendingPathComponent("download-\(UUID().uuidString)")
    private let queue = OperationQueue()
    private lazy var session = URLSession(configuration: .ephemeral, delegate: self, delegateQueue: queue)

    // `queue` only.
    private var handle: FileHandle?
    private var bytes: Int64 = 0
    private var total: Int64 = -1
    private var failures = 0
    private var type: String?
    private var disposition: String?
    private var refusal: String?
    private var over = false
    private var lastNews = Date.distantPast

    init(url: URL, tell: @escaping (News) -> Void) {
        self.url = url
        self.tell = tell
        super.init()
        queue.maxConcurrentOperationCount = 1
    }

    func start() {
        queue.addOperation { [self] in
            FileManager.default.createFile(atPath: file.path, contents: nil)
            handle = try? FileHandle(forWritingTo: file)
            if handle == nil { end(.failed("no room for the file")) } else { ask() }
        }
    }

    func cancel() {
        queue.addOperation { [self] in
            guard !over else { return }
            over = true
            tidy(keep: false)
        }
    }

    private func ask() {
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 60)
        if bytes > 0 { request.setValue("bytes=\(bytes)-", forHTTPHeaderField: "Range") }
        request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
        request.setValue(PlayerModel.userAgent, forHTTPHeaderField: "User-Agent")
        session.dataTask(with: request).resume()
    }

    private func end(_ news: News) {
        guard !over else { return }
        over = true
        if case .done = news { tidy(keep: true) } else { tidy(keep: false) }
        tell(news)
    }

    private func tidy(keep: Bool) {
        try? handle?.close()
        handle = nil
        if !keep { try? FileManager.default.removeItem(at: file) }
        session.invalidateAndCancel()
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse, completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        guard let http = response as? HTTPURLResponse else { return completionHandler(.cancel) }
        type = http.value(forHTTPHeaderField: "Content-Type")
        disposition = http.value(forHTTPHeaderField: "Content-Disposition") ?? disposition
        switch http.statusCode {
        case 200 where StreamType.isPlaylist(contentType: type): refusal = "HLS and DASH streams cannot be downloaded"
        case 200:
            // The source does not do ranges: from the start again.
            if bytes > 0 { try? handle?.truncate(atOffset: 0); bytes = 0 }
            total = response.expectedContentLength
        case 206:
            if let whole = http.value(forHTTPHeaderField: "Content-Range")?.split(separator: "/").last.flatMap({ Int64($0) }) { total = whole }
        case 416 where bytes > 0 && bytes == total: break
        case 500...599: break
        default: refusal = "HTTP \(http.statusCode)"
        }
        completionHandler(refusal == nil && http.statusCode < 300 ? .allow : .cancel)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        guard !over else { return }
        do { try handle?.write(contentsOf: data) } catch { return end(.failed("the iPhone is full")) }
        bytes += Int64(data.count)
        failures = 0
        if Date().timeIntervalSince(lastNews) > 0.5 { lastNews = Date(); tell(.progress(bytes, total)) }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard !over else { return }
        if let refusal { return end(.failed(refusal)) }
        if bytes > 0, total > 0 ? bytes >= total : error == nil { return end(.done(file, type: type, disposition: disposition)) }
        failures += 1
        if failures >= Self.attempts { return end(.failed(error?.localizedDescription ?? "the source stopped answering")) }
        let wait = Double(failures)
        queue.addOperation { [self] in
            Thread.sleep(forTimeInterval: wait)
            if !over { ask() }
        }
    }
}
