import StremapkCore
import SwiftUI
import UIKit
import WebKit

/// The bundled web interface in a web view, and the bridge between it and the native player
/// (docs/contract.md, 2 and 3).
@MainActor
final class Shell: NSObject, ObservableObject {
    enum Boot: Equatable { case starting, ready, failed(String) }

    @Published private(set) var boot = Boot.starting
    @Published private(set) var player: PlayerModel?

    let downloads: Downloads
    let web: WKWebView
    private let server: LoopbackServer
    private var starting = false
    private var pendingHash: String?
    private var lastURL: URL?
    /// Last committed address outside /player/, for coming back when a player is still open.
    private var lastPageURL: URL?

    static let version = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0"

    override init() {
        let bundle = Bundle.main.bundleURL
        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: support, withIntermediateDirectories: true)
        server = LoopbackServer(
            web: bundle.appendingPathComponent("web"), licenses: bundle.appendingPathComponent("licenses"),
            settingsFile: support.appendingPathComponent("streaming-server-settings.json"), version: Self.version, torrents: Engine()
        )
        downloads = Downloads()
        let configuration = WKWebViewConfiguration()
        configuration.allowsInlineMediaPlayback = true
        configuration.userContentController.addUserScript(WKUserScript(source: Self.bridge, injectionTime: .atDocumentStart, forMainFrameOnly: true))
        web = WKWebView(frame: UIScreen.main.bounds, configuration: configuration)
        super.init()
        configuration.userContentController.add(Weak(self), name: "stremapk")
        web.navigationDelegate = self
        web.uiDelegate = self
        web.isOpaque = false
        web.backgroundColor = .black
        web.scrollView.backgroundColor = .black
        web.scrollView.bounces = false
        web.allowsBackForwardNavigationGestures = true
        web.accessibilityIdentifier = "web"
        #if DEBUG
        if #available(iOS 16.4, *) { web.isInspectable = true }
        let arguments = UserDefaults.standard
        if let hash = arguments.string(forKey: "openHash") { pendingHash = hash }
        #endif
    }

    /// `window.StremioNative`. Every call goes one way, so none of them has to wait for an answer.
    private static let bridge = """
    (() => {
      const send = (name, value) => window.webkit.messageHandlers.stremapk.postMessage({ name, value: String(value ?? '') });
      window.StremioNative = Object.freeze({
        isNative: () => true,
        version: () => \(jsonText(version)),
        play: (json) => send('play', json),
        closePlayer: () => send('closePlayer'),
        openExternal: (url) => send('openExternal', url),
      });

      // WebKit keeps the click of a tap to itself when something appears on the page at that moment: the
      // first tap then only counts as a mouse that came near. Where that happened, the click is made up for.
      let began = null, waiting = null, made = null, scrolled = 0;
      const on = (name, act) => document.addEventListener(name, act, { capture: true, passive: name !== 'click' });
      on('scroll', () => { scrolled = Date.now(); });
      on('touchstart', (e) => {
        const touch = e.touches[0];
        began = e.touches.length === 1 && Date.now() - scrolled > 200 ? { x: touch.clientX, y: touch.clientY, at: Date.now() } : null;
      });
      on('touchmove', (e) => {
        const touch = e.touches[0];
        if (began && Math.hypot(touch.clientX - began.x, touch.clientY - began.y) > 10) began = null;
      });
      on('touchcancel', () => { began = null; });
      on('touchend', (e) => {
        const target = began && Date.now() - began.at < 500 && e.target.closest?.('a, button, [role=button], [tabindex]');
        began = null;
        clearTimeout(waiting);
        if (!target || target.matches('input, textarea, select')) return;
        waiting = setTimeout(() => {
          if (e.defaultPrevented || !target.isConnected || Date.now() - scrolled < 600) return;
          target.click();
          made = { target, at: Date.now() };
        }, 500);
      });
      on('click', (e) => {
        clearTimeout(waiting);
        // The real one, late.
        if (e.isTrusted && made && made.target.contains(e.target) && Date.now() - made.at < 1000) { e.preventDefault(); e.stopImmediatePropagation(); }
        if (e.isTrusted) made = null;
      });
    })();
    """

    // MARK: - Starting

    /// stremio-core remembers its first look at the server for the whole session, so the page
    /// loads only once the server answers.
    func start() {
        guard !starting, boot != .ready else { return }
        starting = true
        boot = .starting
        let server = server
        Task {
            #if DEBUG
            if ProcessInfo.processInfo.arguments.contains("-resetState") {
                await WKWebsiteDataStore.default().removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
            }
            #endif
            let problem = await Task.detached { server.ensureRunning() }.value
            starting = false
            if let problem { boot = .failed(problem) } else { load() }
        }
    }

    private func load() {
        let url = URL(string: StreamServer.baseURL + (pendingHash ?? ""))!
        remember(url)
        web.load(URLRequest(url: url))
        pendingHash = nil
        boot = .ready
    }

    /// iOS killed the page's process: load the route it was on again, never bare root by default.
    private func recover() {
        guard boot == .ready else { return }
        var url = [web.url, lastURL].compactMap { $0 }.first { $0.absoluteString.hasPrefix(StreamServer.baseURL) }
        if let pendingHash { url = URL(string: StreamServer.baseURL + pendingHash) }
        if url?.absoluteString.hasPrefix(StreamServer.baseURL) != true { url = URL(string: StreamServer.baseURL) }
        // Loading /player/ under an open player would launch a second bridge.play. Show the page
        // underneath instead, which is also where Back should land now Player.js is gone.
        if let current = url, isPlayerRoute(current), player != nil {
            url = lastPageURL ?? URL(string: StreamServer.baseURL)
        }
        guard let url = url else { return }
        pendingHash = nil
        remember(url)
        web.load(URLRequest(url: url))
    }

    private func remember(_ url: URL?) {
        guard let url, url.absoluteString.hasPrefix(StreamServer.baseURL) else { return }
        lastURL = url
        if !isPlayerRoute(url) { lastPageURL = url }
    }

    private func isPlayerRoute(_ url: URL) -> Bool {
        guard let fragment = url.fragment else { return false }
        return fragment == "/player" || fragment.hasPrefix("/player/")
    }

    /// Back in the foreground: iOS may have closed the server's sockets meanwhile.
    func returned() {
        guard boot == .ready else { return }
        let server = server
        Task {
            if let problem = await Task.detached(operation: { server.ensureRunning() }).value { boot = .failed(problem) }
        }
    }

    func left() {
        player?.left()
        downloads.left()
    }

    // MARK: - Links

    func open(link: String) {
        guard let hash = DeepLinks.hash(for: link) else { return }
        // A link closes an open player. byWeb: the old Player.js must not goBack() over the link's route.
        if player != nil { closePlayer(byWeb: true) }
        go(to: hash)
    }

    private func go(to hash: String) {
        guard boot == .ready else { pendingHash = hash; return }
        remember(URL(string: StreamServer.baseURL + hash))
        run("location.hash=\(jsonText(String(hash.dropFirst())));")
    }

    /// Only web links and mail leave the app.
    private func openExternal(_ url: URL?) {
        guard let url, let scheme = url.scheme?.lowercased(), scheme == "mailto" || (["http", "https"].contains(scheme) && url.host?.isEmpty == false) else { return }
        UIApplication.shared.open(url)
    }

    // MARK: - Player

    private func play(_ json: String) {
        do {
            let payload = try PlayerPayload.parse(json)
            player?.close()
            Turn.set(.landscape)
            let model = PlayerModel(payload: payload, url: server.playableURL(for: payload), downloads: downloads)
            model.report = { [weak self] in self?.tell($0) }
            withAnimation(.easeOut(duration: 0.2)) { player = model }
        } catch {
            tell(.failed((error as? PayloadError)?.message ?? "Invalid play payload"))
        }
    }

    func closePlayer(byWeb: Bool = false) {
        guard let model = player else { return }
        let last = model.close()
        withAnimation(.easeOut(duration: 0.2)) { player = nil }
        Turn.set(.all)
        if !byWeb { tell(last) }
    }

    private func tell(_ event: PlayerEvent) {
        func dispatch(_ action: String, _ args: [String: Any]? = nil) {
            var player: [String: Any] = ["action": action]
            player["args"] = args
            run("(()=>{const c=window.core;if(c&&typeof c.dispatch==='function'){Promise.resolve(c.dispatch(\(jsonText(["action": "Player", "args": player])),'player')).catch((e)=>console.warn('stremapk: core dispatch failed',e));}})();")
        }
        func emit(_ name: String, _ detail: [String: Any]) {
            run("window.dispatchEvent(new CustomEvent(\(jsonText(name)),{detail:\(jsonText(detail))}));")
        }
        switch event {
        case .time(let time, let duration): dispatch("TimeChanged", ["time": time, "duration": duration, "device": "ios"])
        case .paused(let paused): dispatch("PausedChanged", ["paused": paused])
        case .ended:
            dispatch("Ended")
            emit("stremapk:player-ended", [:])
        case .closed(let time, let duration, let ended): emit("stremapk:player-closed", ["time": time, "duration": duration, "ended": ended])
        case .failed(let message): emit("stremapk:play-error", ["message": message])
        }
    }

    private func run(_ script: String) { web.evaluateJavaScript(script) { _, _ in } }
}

/// The content controller would keep its handler alive for good.
private final class Weak: NSObject, WKScriptMessageHandler {
    private weak var shell: Shell?
    init(_ shell: Shell) { self.shell = shell }
    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) { shell?.received(message) }
}

extension Shell {
    fileprivate func received(_ message: WKScriptMessage) {
        guard message.frameInfo.isMainFrame, let body = message.body as? [String: Any], let name = body["name"] as? String else { return }
        let value = body["value"] as? String ?? ""
        switch name {
        case "play": play(value)
        case "closePlayer": closePlayer(byWeb: true)
        case "openExternal": if PlayerPayload.isHTTP(value) { openExternal(URL(string: value)) }
        default: break
        }
    }
}

extension Shell: WKNavigationDelegate, WKUIDelegate {
    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        let url = action.request.url
        if url?.absoluteString.hasPrefix(StreamServer.baseURL) == true || url?.absoluteString == "about:blank" { return decisionHandler(.allow) }
        // No screen embeds frames; keep foreign documents out of them.
        if action.targetFrame?.isMainFrame != false {
            if let hash = DeepLinks.hash(for: url?.absoluteString) { go(to: hash) } else { openExternal(url) }
        }
        decisionHandler(.cancel)
    }

    func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for action: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        if let hash = DeepLinks.hash(for: action.request.url?.absoluteString) { go(to: hash) } else { openExternal(action.request.url) }
        return nil
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) { recover() }

    func webView(_ webView: WKWebView, didCommit navigation: WKNavigation!) { remember(webView.url) }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) { remember(webView.url) }

    func webView(_ webView: WKWebView, runJavaScriptAlertPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping () -> Void) {
        ask(message, cancel: false) { _ in completionHandler() }
    }

    func webView(_ webView: WKWebView, runJavaScriptConfirmPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping (Bool) -> Void) {
        ask(message, cancel: true, then: completionHandler)
    }

    private func ask(_ message: String, cancel: Bool, then: @escaping (Bool) -> Void) {
        guard let root = web.window?.rootViewController, root.presentedViewController == nil else { return then(false) }
        let alert = UIAlertController(title: nil, message: message, preferredStyle: .alert)
        if cancel { alert.addAction(UIAlertAction(title: "Cancel", style: .cancel) { _ in then(false) }) }
        alert.addAction(UIAlertAction(title: "OK", style: .default) { _ in then(true) })
        root.present(alert, animated: true)
    }
}
