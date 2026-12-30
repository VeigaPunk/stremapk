import AVFoundation
import MediaPlayer
import MobileVLCKit
import StremapkCore
import SwiftUI
import UIKit

enum PlayerEvent {
    case time(Int64, Int64)
    case paused(Bool)
    case ended
    case closed(Int64, Int64, Bool)
    case failed(String)
}

struct TextTrack: Identifiable, Equatable {
    enum Source: Equatable { case inside(Int32), outside(Int) }
    let source: Source
    let label: String
    let detail: String?
    var id: String { switch source { case .inside(let i): "in\(i)"; case .outside(let i): "out\(i)" } }
}

struct SoundTrack: Identifiable, Equatable {
    let id: Int32
    let label: String
    let detail: String?
}

struct PlaybackProblem: Equatable { let message: String }

private enum TextChoice: Equatable {
    case off
    case inside(Int32)
    case outside(Int)
}

/// Plays one stream with libVLC, which knows the containers and codecs streams come in (MKV,
/// AC-3, DTS, SubRip, ASS), and tells the page how far it is.
///
/// libVLC's state is read four times a second instead of followed through its notifications: they
/// come out of order around seeks and at the end of a file.
@MainActor
final class PlayerModel: NSObject, ObservableObject {
    static let step: Int64 = 10_000
    nonisolated static let userAgent = "Stremapk/" + (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0")

    let payload: PlayerPayload
    let view = UIView()
    var report: (PlayerEvent) -> Void = { _ in }

    @Published private(set) var wantsPlay = true
    @Published private(set) var buffering = true
    @Published private(set) var started = false
    @Published private(set) var ended = false
    @Published private(set) var seekable = false
    @Published private(set) var live = false
    @Published private(set) var position: Int64
    @Published private(set) var duration: Int64 = 0
    @Published private(set) var problem: PlaybackProblem?
    @Published private(set) var notice: String?
    @Published private(set) var sounds: [SoundTrack] = []
    @Published private(set) var sound: Int32 = -1
    @Published private(set) var inside: [TextTrack] = []
    @Published private(set) var outside: [TextTrack] = []
    @Published private(set) var text: TextTrack.Source?
    @Published private(set) var failedTexts: Set<Int> = []
    @Published private(set) var speed: Float = 1
    @Published var picture: PictureSize { didSet { UserDefaults.standard.set(picture.rawValue, forKey: "picture"); fit() } }
    @Published var textSize: SubtitleSize { didSet { UserDefaults.standard.set(textSize.rawValue, forKey: "subtitleSize"); sizeText() } }

    private let player: VLCMediaPlayer
    private let address: String
    private let downloads: Downloads
    private var timer: Timer?
    private var closed = false
    private var movedAt = Date()
    private var lastTime: Int32 = -1
    private var stale: Int32?
    private var reportedAt = Date()
    private var confirmArmed = false
    private var noticeEnds = Date.distantFuture
    /// Outside subtitles already handed to libVLC, by the track number it gave them.
    private var attached: [Int: Int32] = [:]
    private var attaching: (index: Int, known: Set<Int32>)?
    /// The outside subtitle that was picked and is still on its way here.
    private var fetching: Int?
    /// Downloaded outside subtitle files by payload subtitle index, reused when the stream opens again.
    private var subtitleFiles: [Int: URL] = [:]
    /// Hand-picked tracks, put back after replay, retry or a seek from the end.
    private var pickedSound: Int32?
    private var pickedText: TextChoice?
    /// Choices open(at:) is still putting back on the new media; tracks() holds text and sound meanwhile.
    private var restoringSound: Int32?
    private var restoringText: TextChoice?
    private var soundOwner = 0
    private static var nextSoundOwner = 0
    private static var currentSoundOwner = 0
    private var observers: [NSObjectProtocol] = []

    init(payload: PlayerPayload, url: String, downloads: Downloads) {
        self.payload = payload
        address = url
        self.downloads = downloads
        position = payload.startPositionMs
        picture = UserDefaults.standard.string(forKey: "picture").flatMap(PictureSize.init) ?? .fit
        textSize = UserDefaults.standard.string(forKey: "subtitleSize").flatMap(SubtitleSize.init) ?? .normal
        player = VLCMediaPlayer(options: ["--no-video-title-show", "--no-snapshot-preview", "--no-stats"])
        super.init()
        view.backgroundColor = .black
        view.isUserInteractionEnabled = false
        player.drawable = view
        outside = Self.name(payload.subtitles)
        sizeText()
        open(at: payload.startPositionMs)
        let timer = Timer(timeInterval: 0.25, repeats: true) { [weak self] _ in MainActor.assumeIsolated { self?.look() } }
        RunLoop.main.add(timer, forMode: .common)
        self.timer = timer
        takeSound()
    }

    // MARK: - Opening and closing

    private func open(at start: Int64) {
        guard let url = URL(string: address) else {
            problem = PlaybackProblem(message: "The stream address is not valid.")
            return
        }
        let media = VLCMedia(url: url)
        media.addOption(":network-caching=1500")
        media.addOption(":http-user-agent=\(Self.userAgent)")
        media.addOption(":http-reconnect")
        if start > 0 { media.addOption(":start-time=\(Double(start) / 1000)") }
        if let language = payload.audioLanguage { media.addOption(":audio-language=\(language)") }
        if let language = payload.subtitlesLanguage { media.addOption(":sub-language=\(language)") }
        problem = nil
        ended = false
        started = false
        buffering = true
        attached = [:]
        attaching = nil
        restoringSound = pickedSound
        restoringText = pickedText
        lastTime = -1
        stale = nil
        movedAt = Date()
        player.media = media
        player.play()
        wantsPlay = true
    }

    /// Stops for good and returns the last word for the page.
    @discardableResult
    func close() -> PlayerEvent {
        let last = PlayerEvent.closed(ended ? duration : position, duration, ended)
        guard !closed else { return last }
        reportTime()
        closed = true
        timer?.invalidate()
        // Quiet at once on the main thread; stop() below only joins the threads.
        player.pause()
        player.audio?.volume = 0
        observers.forEach(NotificationCenter.default.removeObserver)
        let remote = MPRemoteCommandCenter.shared()
        [remote.playCommand, remote.pauseCommand, remote.togglePlayPauseCommand, remote.skipForwardCommand, remote.skipBackwardCommand].forEach { $0.removeTarget(nil) }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
        UIApplication.shared.isIdleTimerDisabled = false
        // stop() waits for the network threads, which can take a while on a dead stream.
        let player = player
        let owner = soundOwner
        DispatchQueue.global(qos: .utility).async {
            player.stop()
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    player.drawable = nil
                    // Another player may own the shared audio session by now.
                    guard PlayerModel.currentSoundOwner == owner else { return }
                    try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
                }
            }
        }
        return last
    }

    /// The app went to the background.
    func left() {
        if wantsPlay && !ended { pause() }
        reportTime()
    }

    // MARK: - Watching

    private func look() {
        guard !closed else { return }
        if notice != nil, Date() > noticeEnds { notice = nil; confirmArmed = false }
        guard problem == nil else { return }
        let state = player.state
        let now = player.time.intValue
        if state == .error || (state == .stopped && started && !ended && !wantsEnd(now)) || (state == .stopped && !started && Date().timeIntervalSince(movedAt) > 8) {
            return failed()
        }
        if state == .ended || (state == .stopped && started) {
            if !ended { finish() }
            return
        }
        // After a jump the player goes on naming the old time until the next picture plays, for good while paused.
        if now != stale { stale = nil }
        if now != lastTime, stale == nil {
            lastTime = now
            movedAt = Date()
            if now > 0 {
                position = Int64(now)
                started = true
            }
        }
        let still = Date().timeIntervalSince(movedAt) > 0.9
        set(\.buffering, !started || (wantsPlay && still))
        set(\.duration, Int64(max(player.media?.length.intValue ?? 0, 0)))
        set(\.seekable, started && player.isSeekable)
        set(\.live, started && duration == 0 && !seekable)
        UIApplication.shared.isIdleTimerDisabled = wantsPlay
        tracks()
        if wantsPlay, started, Date().timeIntervalSince(reportedAt) >= 5 { reportTime() }
    }

    /// Published only when it changed: the screen redraws for each.
    private func set<Value: Equatable>(_ path: ReferenceWritableKeyPath<PlayerModel, Value>, _ value: Value) {
        if self[keyPath: path] != value { self[keyPath: path] = value }
    }

    private func wantsEnd(_ now: Int32) -> Bool { duration > 0 && position > duration - 3000 }

    private func finish() {
        ended = true
        wantsPlay = false
        buffering = false
        if duration > 0 { position = duration }
        UIApplication.shared.isIdleTimerDisabled = false
        reportTime()
        report(.ended)
        tellSystem()
    }

    /// libVLC only says that it failed. The address itself says more.
    private func failed() {
        buffering = false
        problem = PlaybackProblem(message: "The stream could not be read.")
        guard let url = URL(string: address) else { return }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 45)
        request.setValue("bytes=0-1023", forHTTPHeaderField: "Range")
        request.setValue(Self.userAgent, forHTTPHeaderField: "User-Agent")
        let isTorrent = payload.isTorrent
        Task {
            let message: String
            do {
                let (bytes, response) = try await URLSession.shared.bytes(for: request)
                let http = response as? HTTPURLResponse
                if let code = http?.statusCode, code >= 400 {
                    var body = Data()
                    if http?.value(forHTTPHeaderField: "Content-Type")?.hasPrefix("text/plain") == true {
                        for try await byte in bytes { body.append(byte); if body.count >= 240 { break } }
                    }
                    message = httpErrorMessage(code, body: String(decoding: body, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines))
                } else {
                    message = "This file format cannot be played."
                }
            } catch let error as URLError where error.code == .timedOut {
                message = "The stream timed out." + (isTorrent ? " The torrent may have no peers yet." : "")
            } catch {
                message = isTorrent ? "Cannot reach the torrent engine." : "Cannot reach the stream. Check your connection."
            }
            if problem != nil { problem = PlaybackProblem(message: message) }
        }
    }

    private func reportTime() {
        guard started, duration > 0 || live else { return }
        reportedAt = Date()
        report(.time(ended ? duration : position, duration))
    }

    // MARK: - Controls

    func toggle() {
        if ended { return replay() }
        if wantsPlay { pause() } else { resume() }
    }

    private func replay() {
        let player = player
        // From the end a new start needs a full stop first.
        player.stop()
        open(at: 0)
        position = 0
        player.rate = speed
        report(.paused(false))
        tellSystem()
    }

    func pause() {
        wantsPlay = false
        if player.canPause || started { player.pause() }
        reportTime()
        report(.paused(true))
        tellSystem()
    }

    func resume() {
        wantsPlay = true
        movedAt = Date()
        player.play()
        report(.paused(false))
        tellSystem()
    }

    func retry() {
        player.stop()
        open(at: position)
        player.rate = speed
    }

    func seek(to milliseconds: Int64) {
        guard seekable || ended else { return }
        let target = min(max(milliseconds, 0), duration > 0 ? duration - 500 : .max)
        if ended {
            player.stop()
            open(at: target)
        } else {
            stale = stale ?? player.time.intValue
            player.time = VLCTime(int: Int32(clamping: target))
        }
        position = target
        lastTime = -1
        movedAt = Date()
        tellSystem()
    }

    /// False when the stream cannot seek.
    @discardableResult
    func skip(_ delta: Int64) -> Bool {
        guard seekable else { return false }
        seek(to: position + delta)
        return true
    }

    /// Lasts until the player closes; the next video starts at normal speed.
    func choose(speed new: Float) {
        speed = new
        player.rate = new
        tellSystem()
    }

    // MARK: - Tracks

    private func tracks() {
        let info = Dictionary((player.media?.tracksInformation ?? []).compactMap { $0 as? [String: Any] }.compactMap { track in
            (track[VLCMediaTracksInformationId] as? NSNumber).map { ($0.int32Value, track) }
        }, uniquingKeysWith: { a, _ in a })
        func pairs(_ indexes: [Any], _ names: [Any]) -> [(Int32, String)] {
            zip(indexes, names).compactMap { index, name in
                guard let index = (index as? NSNumber)?.int32Value, index >= 0 else { return nil }
                return (index, name as? String ?? "")
            }
        }
        var n = 0
        let audio = pairs(player.audioTrackIndexes, player.audioTrackNames)
        set(\.sounds, audio.map { index, name in
            n += 1
            let track = info[index] ?? [:]
            let language = languageName(track[VLCMediaTracksInformationLanguage] as? String)
            let own = (track[VLCMediaTracksInformationDescription] as? String).flatMap { $0.isEmpty ? nil : $0 }
            let details = [language == nil || own == language ? nil : own,
                           Self.channels((track[VLCMediaTracksInformationAudioChannelsNumber] as? NSNumber)?.intValue ?? 0),
                           (track[VLCMediaTracksInformationCodec] as? NSNumber).flatMap { Self.codec($0.uint32Value) }].compactMap { $0 }
            return SoundTrack(id: index, label: language ?? own ?? (name.isEmpty ? "Track \(n)" : name), detail: details.isEmpty ? nil : details.joined(separator: " · "))
        })
        if let wanted = restoringSound {
            if audio.contains(where: { $0.0 == wanted }) {
                player.currentAudioTrackIndex = wanted
                set(\.sound, wanted)
                restoringSound = nil
            } else if !audio.isEmpty {
                restoringSound = nil
            } else {
                set(\.sound, wanted)
            }
        }
        if restoringSound == nil { set(\.sound, player.currentAudioTrackIndex) }

        let texts = pairs(player.videoSubTitlesIndexes, player.videoSubTitlesNames)
        if let waiting = attaching, let new = texts.first(where: { !waiting.known.contains($0.0) }) {
            attached[waiting.index] = new.0
            attaching = nil
            player.currentVideoSubTitleIndex = new.0
        }
        let ours = Set(attached.values)
        n = 0
        set(\.inside, texts.filter { !ours.contains($0.0) }.map { index, name in
            n += 1
            let track = info[index] ?? [:]
            let language = languageName(track[VLCMediaTracksInformationLanguage] as? String)
            let own = (track[VLCMediaTracksInformationDescription] as? String).flatMap { $0.isEmpty ? nil : $0 }
            return TextTrack(source: .inside(index), label: language ?? own ?? (name.isEmpty ? "Track \(n)" : name), detail: language == nil ? nil : own)
        })
        var holdText = false
        if let restoring = restoringText {
            switch restoring {
            case .off:
                if player.currentVideoSubTitleIndex != -1 { player.currentVideoSubTitleIndex = -1 }
                set(\.text, nil)
                holdText = true
                if started { restoringText = nil }
            case .inside(let index):
                if texts.contains(where: { $0.0 == index }) {
                    player.currentVideoSubTitleIndex = index
                    set(\.text, .inside(index))
                    holdText = true
                }
                if started { restoringText = nil }
            case .outside(let index):
                if let known = attached[index] {
                    if player.currentVideoSubTitleIndex != known { player.currentVideoSubTitleIndex = known }
                    if attaching == nil { restoringText = nil } else { holdText = true; set(\.text, .outside(index)) }
                } else {
                    holdText = true
                    if !failedTexts.contains(index) { set(\.text, .outside(index)) }
                }
            }
        }
        let current = player.currentVideoSubTitleIndex
        // Until a picked outside file is there, libVLC still names the old track.
        if !holdText, attaching == nil, fetching == nil {
            if current < 0 { set(\.text, nil) } else { set(\.text, attached.first { $0.value == current }.map { .outside($0.key) } ?? .inside(current)) }
        }
        if case .outside(let index) = restoringText, attached[index] == nil, attaching == nil, fetching == nil, !failedTexts.contains(index) {
            attach(index)
        }
    }

    func choose(sound track: SoundTrack) {
        pickedSound = track.id
        restoringSound = nil
        player.currentAudioTrackIndex = track.id
        sound = track.id
    }

    /// nil turns subtitles off. One outside file is fetched at a time, only when picked.
    func choose(text track: TextTrack?) {
        notice = nil
        attaching = nil
        fetching = nil
        restoringText = nil
        switch track?.source {
        case nil:
            pickedText = .off
            player.currentVideoSubTitleIndex = -1
            text = nil
        case .inside(let index):
            pickedText = .inside(index)
            player.currentVideoSubTitleIndex = index
            text = track?.source
        case .outside(let index):
            if failedTexts.contains(index) { return say("Subtitle could not be loaded") }
            pickedText = .outside(index)
            text = track?.source
            if let known = attached[index] { player.currentVideoSubTitleIndex = known } else { attach(index) }
        }
    }

    private func attach(_ index: Int) {
        if let file = subtitleFiles[index] { return slave(index, file) }
        guard let url = URL(string: payload.subtitles[index].url) else { return textFailed(index) }
        fetching = index
        Task {
            var request = URLRequest(url: url, timeoutInterval: 20)
            request.setValue(Self.userAgent, forHTTPHeaderField: "User-Agent")
            guard let (data, response) = try? await URLSession.shared.data(for: request), !data.isEmpty,
                  (response as? HTTPURLResponse)?.statusCode ?? 0 < 300 else { return textFailed(index) }
            let start = String(decoding: data.prefix(4096), as: UTF8.self)
            let ending = start.contains("[Script Info]") ? "ass" : start.contains("WEBVTT") ? "vtt" : "srt"
            let file = FileManager.default.temporaryDirectory.appendingPathComponent("subtitle-\(UUID().uuidString).\(ending)")
            guard !closed, fetching == index else { return }
            guard (try? data.write(to: file)) != nil else { return textFailed(index) }
            subtitleFiles[index] = file
            fetching = nil
            slave(index, file)
        }
    }

    /// Hands a downloaded subtitle file to the current media; tracks() selects it once listed.
    private func slave(_ index: Int, _ file: URL) {
        attaching = (index, Set(player.videoSubTitlesIndexes.compactMap { ($0 as? NSNumber)?.int32Value }))
        if player.addPlaybackSlave(file, type: .subtitle, enforce: true) != 0 { attaching = nil; textFailed(index) }
    }

    private func textFailed(_ index: Int) {
        failedTexts.insert(index)
        if fetching == index { fetching = nil }
        if text == .outside(index) { text = nil }
        if pickedText == .outside(index) { pickedText = .off }
        if restoringText == .outside(index) { restoringText = nil }
        say("Subtitle could not be loaded")
    }

    /// The phone's language first, numbered when a language comes more than once.
    private static func name(_ sources: [SubtitleSource]) -> [TextTrack] {
        let mine = Locale.current.language.languageCode?.identifier
        var seen: [String: Int] = [:]
        let order = sources.indices.filter { sameLanguage(sources[$0].lang, mine) } + sources.indices.filter { !sameLanguage(sources[$0].lang, mine) }
        return order.map { i in
            let name = languageName(sources[i].lang) ?? sources[i].lang ?? "Subtitle"
            seen[name, default: 0] += 1
            return TextTrack(source: .outside(i), label: seen[name]! > 1 ? "\(name) \(seen[name]!)" : name, detail: sources[i].label)
        }
    }

    private static func channels(_ count: Int) -> String? {
        switch count {
        case ...0: nil
        case 1: "Mono"
        case 2: "Stereo"
        case 6: "Surround 5.1"
        case 8: "Surround 7.1"
        default: "\(count) channels"
        }
    }

    private static func codec(_ code: UInt32) -> String? {
        let name = String(decoding: [0, 8, 16, 24].map { UInt8(truncatingIfNeeded: code >> UInt32($0)) }, as: UTF8.self).trimmingCharacters(in: .whitespaces)
        return ["mp4a": "AAC", "a52": "Dolby Digital", "eac3": "Dolby Digital Plus", "trhd": "Dolby TrueHD", "mlp": "Dolby TrueHD", "dts": "DTS",
                "flac": "FLAC", "mpga": "MP3", "mp3": "MP3", "Opus": "Opus", "vorb": "Vorbis"][name]
    }

    // MARK: - Picture

    /// Called whenever the size of the screen area changes too.
    func fit() {
        guard picture == .fill, view.bounds.width > 0 else {
            player.videoCropGeometry = nil
            return
        }
        var shape = Array("\(Int(view.bounds.width)):\(Int(view.bounds.height))".utf8CString)
        shape.withUnsafeMutableBufferPointer { player.videoCropGeometry = $0.baseAddress }
    }

    /// libVLC's font size is a share of the picture's height: 1/16 is its normal one.
    private func sizeText() {
        let selector = NSSelectorFromString("setTextRendererFontSize:")
        if player.responds(to: selector) { player.perform(selector, with: NSNumber(value: Int((16 / textSize.scale).rounded()))) }
    }

    // MARK: - Download

    var downloadable: Bool { !live && !StreamType.isPlaylist(url: payload.url) && !StreamType.isPlaylist(contentType: payload.contentType) }

    /// Starts, reports or cancels the one download. While "tap again" is on screen a tap cancels.
    func toggleDownload() {
        let armed = confirmArmed
        guard downloadable else { return say("HLS, DASH and live streams cannot be downloaded") }
        switch downloads.state {
        case .running(payload.url, _, _):
            if armed {
                downloads.cancel()
                say("Download cancelled")
            } else {
                say("Downloading\(downloads.percent(of: payload.url).map { " \($0)%" } ?? ""). Tap again to cancel")
                confirmArmed = true
            }
        case .running: say("Another download is running")
        case .done(payload.url, let name) where !armed:
            say("Already saved as \(name). Tap again for another copy")
            confirmArmed = true
        default: if downloads.start(payload, from: address) { say("Download started. Keep the app open until it is done") }
        }
    }

    func downloadChanged(_ state: Downloads.State) {
        if case .done(_, let name) = state { say("Saved to Files, Stremapk: \(name)") }
        if case .failed(_, let message) = state { say("Download failed: \(message)") }
    }

    func say(_ words: String) {
        notice = words
        confirmArmed = false
        noticeEnds = Date().addingTimeInterval(UIAccessibility.isVoiceOverRunning ? 8 : 3)
        UIAccessibility.post(notification: .announcement, argument: words)
    }

    // MARK: - Sound session, lock screen and headset

    private func takeSound() {
        Self.nextSoundOwner += 1
        soundOwner = Self.nextSoundOwner
        Self.currentSoundOwner = soundOwner
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .moviePlayback)
        try? session.setActive(true)
        let center = NotificationCenter.default
        observers.append(center.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] note in
            let began = (note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt) == AVAudioSession.InterruptionType.began.rawValue
            MainActor.assumeIsolated { if began, self?.wantsPlay == true { self?.pause() } }
        })
        observers.append(center.addObserver(forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main) { [weak self] note in
            // Headphones pulled out: do not go on over the speaker.
            let gone = (note.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt) == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue
            MainActor.assumeIsolated { if gone, self?.wantsPlay == true { self?.pause() } }
        })
        let remote = MPRemoteCommandCenter.shared()
        func on(_ command: MPRemoteCommand, _ action: @escaping (PlayerModel) -> Void) {
            command.addTarget { [weak self] _ in
                MainActor.assumeIsolated {
                    guard let self, self.problem == nil else { return .commandFailed }
                    action(self)
                    return .success
                }
            }
        }
        on(remote.playCommand) { if !$0.wantsPlay { $0.toggle() } }
        on(remote.pauseCommand) { if $0.wantsPlay { $0.pause() } }
        on(remote.togglePlayPauseCommand) { $0.toggle() }
        remote.skipForwardCommand.preferredIntervals = [10]
        remote.skipBackwardCommand.preferredIntervals = [10]
        on(remote.skipForwardCommand) { $0.skip(Self.step) }
        on(remote.skipBackwardCommand) { $0.skip(-Self.step) }
        tellSystem()
    }

    private func tellSystem() {
        guard !closed else { return }
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: payload.title,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: Double(position) / 1000,
            MPNowPlayingInfoPropertyPlaybackRate: wantsPlay ? Double(speed) : 0,
        ]
        info[MPMediaItemPropertyArtist] = payload.subtitle
        if duration > 0 { info[MPMediaItemPropertyPlaybackDuration] = Double(duration) / 1000 }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }
}
