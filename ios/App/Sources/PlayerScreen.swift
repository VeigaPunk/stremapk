import StremapkCore
import SwiftUI
import UIKit

struct PlayerScreen: View {
    private enum Panel { case subtitles, options }
    private enum Focus: Hashable { case subtitlesButton, optionsButton, panel }

    @ObservedObject var model: PlayerModel
    @ObservedObject var downloads: Downloads
    let onBack: () -> Void

    @AccessibilityFocusState private var focus: Focus?
    @State private var controls = true
    @State private var panel: Panel?
    @State private var lastPanel: Panel = .subtitles
    @State private var scrub: Int64?
    @State private var touched = 0
    @State private var hint: (forward: Bool, id: Int)?
    @State private var waited = false

    var body: some View {
        ZStack {
            Group {
                Color.black.ignoresSafeArea()
                Video(model: model).ignoresSafeArea()
                taps
                if let hint { skipped(hint.forward) }
                if model.buffering, model.problem == nil { waiting }
                if controls, model.problem == nil { overlay.transition(.opacity) }
                if let notice = model.notice {
                    Text(notice).font(Look.mono(12, style: .caption)).foregroundStyle(Look.coldWhite).multilineTextAlignment(.center)
                        .padding(.horizontal, 14).padding(.vertical, 8)
                        .background(RoundedRectangle(cornerRadius: 18).fill(.black.opacity(0.8)))
                        .frame(maxHeight: .infinity, alignment: .top).padding(.top, 64).padding(.horizontal, 24)
                        .allowsHitTesting(false).accessibilityIdentifier("notice")
                }
                if let problem = model.problem { trouble(problem) }
            }
            .accessibilityHidden(panel != nil)
            if let panel { side(panel).transition(.move(edge: .trailing)) }
        }
        .background(Keys(model: model) { touched += 1; controls = true })
        .animation(.easeOut(duration: 0.18), value: controls)
        .animation(.easeOut(duration: 0.18), value: panel)
        .task(id: hideKey) {
            guard hideKey.canHide else { return }
            try? await Task.sleep(nanoseconds: Self.controlsStay)
            // VoiceOver cannot tap an empty screen to bring the controls back.
            if !Task.isCancelled, !UIAccessibility.isVoiceOverRunning { controls = false }
        }
        .task(id: hint?.id) {
            try? await Task.sleep(nanoseconds: 600_000_000)
            if !Task.isCancelled { hint = nil }
        }
        .task {
            try? await Task.sleep(nanoseconds: 3_000_000_000)
            waited = true
        }
        .onChange(of: model.wantsPlay) { if !$0 { controls = true } }
        .onChange(of: model.problem) { if $0 != nil { panel = nil } }
        .onChange(of: panel) { now in
            if let now { lastPanel = now }
            let target: Focus = now == nil ? (lastPanel == .subtitles ? .subtitlesButton : .optionsButton) : .panel
            // Next turn, once the view taking focus is in the accessibility tree.
            DispatchQueue.main.async { focus = target }
        }
        .onChange(of: downloads.state) { model.downloadChanged($0) }
    }

    /// How long the controls stay over a film that plays. The tests ask for more: on a busy Mac a look
    /// for a button and the tap on it can be further apart than a person's.
    private static let controlsStay: UInt64 = {
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("-controlsStay") { return 60_000_000_000 }
        #endif
        return 3_500_000_000
    }()

    private struct HideKey: Equatable { let canHide: Bool, touched: Int }
    private var hideKey: HideKey {
        HideKey(canHide: controls && model.wantsPlay && !model.buffering && !model.ended && panel == nil && scrub == nil, touched: touched)
    }

    // MARK: - The picture

    /// A tap shows or hides the controls. Two seek on the outer thirds and pause in the middle.
    private var taps: some View {
        GeometryReader { area in
            Color.clear.contentShape(Rectangle())
                .gesture(SpatialTapGesture(count: 2).onEnded { tap in
                    let third = area.size.width / 3
                    if tap.location.x < third { skip(-PlayerModel.step) } else if tap.location.x > 2 * third { skip(PlayerModel.step) } else { model.toggle() }
                }.exclusively(before: TapGesture().onEnded { controls.toggle() }))
        }
        .ignoresSafeArea()
        .accessibilityElement()
        .accessibilityLabel("Video")
        .accessibilityIdentifier("video")
        .accessibilityAction { controls.toggle() }
    }

    private func skip(_ delta: Int64) {
        if model.skip(delta) { hint = (delta > 0, (hint?.id ?? 0) + 1) }
    }

    private func skipped(_ forward: Bool) -> some View {
        Text(forward ? "+10s" : "\u{2212}10s").font(Look.caps).foregroundStyle(Look.coldWhite)
            .padding(.horizontal, 14).padding(.vertical, 8).background(Capsule().fill(.black.opacity(0.6)))
            .frame(maxWidth: .infinity, alignment: forward ? .trailing : .leading).padding(.horizontal, 64)
            .allowsHitTesting(false)
    }

    private var waiting: some View {
        ZStack {
            ProgressView().controlSize(.large).tint(Look.accent)
            if waited, !model.started {
                Text(model.payload.isTorrent ? "Looking for peers and the first pieces" : "Waiting for the stream")
                    .font(Look.mono(12, style: .caption)).foregroundStyle(Look.dim).offset(y: 56)
            }
        }
        .allowsHitTesting(false)
    }

    private func trouble(_ problem: PlaybackProblem) -> some View {
        ScrollView {
            VStack(spacing: 12) {
                Text("PLAYBACK FAILED").font(Look.caps).foregroundStyle(Look.accent).accessibilityAddTraits(.isHeader)
                Text(problem.message).font(Look.mono(14)).foregroundStyle(Look.coldWhite).multilineTextAlignment(.center)
                HStack(spacing: 12) {
                    Pill(text: "RETRY", primary: true) { model.retry() }
                    Pill(text: "BACK", primary: false, action: onBack)
                }.padding(.top, 12)
            }
            .frame(maxWidth: 460).padding(24).frame(maxWidth: .infinity)
        }
        .frame(maxHeight: 260)
    }

    // MARK: - Controls

    private var overlay: some View {
        ZStack {
            VStack(spacing: 0) {
                LinearGradient(colors: [.black.opacity(0.85), .clear], startPoint: .top, endPoint: .bottom).frame(height: 110)
                Spacer()
                LinearGradient(colors: [.clear, .black.opacity(0.85)], startPoint: .top, endPoint: .bottom).frame(height: 150)
            }
            .ignoresSafeArea().allowsHitTesting(false)
            VStack(spacing: 0) {
                HStack(spacing: 8) {
                    icon("arrow.left", "Back", action: onBack)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(model.payload.title).font(Look.mono(16, bold: true, style: .headline)).foregroundStyle(Look.coldWhite)
                        if let line = model.payload.subtitle { Text(line).font(Look.mono(12, style: .caption)).foregroundStyle(Look.dim) }
                    }.lineLimit(1)
                    Spacer(minLength: 0)
                }
                Spacer()
                bottom
            }
            .padding(.horizontal, 12).padding(.vertical, 8)
            HStack(spacing: 28) {
                if model.seekable { disc("backward.fill", "Back 10 seconds", 56, 24) { model.skip(-PlayerModel.step); touched += 1 } }
                if model.buffering { Color.clear.frame(width: 72, height: 72) } else {
                    disc(model.ended ? "arrow.counterclockwise" : model.wantsPlay ? "pause.fill" : "play.fill",
                         model.ended ? "Replay" : model.wantsPlay ? "Pause" : "Play", 72, 34) { model.toggle(); touched += 1 }
                }
                if model.seekable { disc("forward.fill", "Forward 10 seconds", 56, 24) { model.skip(PlayerModel.step); touched += 1 } }
            }
        }
    }

    private var bottom: some View {
        VStack(spacing: 0) {
            SeekBar(position: scrub ?? model.position, duration: model.seekable || model.ended ? model.duration : 0) { scrub = $0 } onSeek: {
                model.seek(to: $0)
                scrub = nil
                touched += 1
            }
            HStack(spacing: 4) {
                Text(model.live ? "LIVE" : "\(formatTime(scrub ?? model.position)) / \(model.duration > 0 ? formatTime(model.duration) : "--:--")")
                    .font(Look.mono(12, style: .caption)).foregroundStyle(Look.coldWhite).lineLimit(1).accessibilityIdentifier("time")
                Spacer()
                let percent = downloads.percent(of: model.payload.url), running = downloads.isRunning(model.payload.url)
                if let percent { Text("\(percent)%").font(Look.mono(12, style: .caption)).foregroundStyle(Look.coldWhite) }
                icon("arrow.down.to.line", !model.downloadable ? "Download, not available for this stream" : running ? "Downloading" : "Download",
                     !model.downloadable ? Look.dim : running ? Look.accent : Look.coldWhite) { model.toggleDownload(); touched += 1 }
                icon("captions.bubble", "Subtitles", model.text == nil ? Look.dim : Look.coldWhite) { panel = .subtitles }
                    .accessibilityFocused($focus, equals: .subtitlesButton)
                icon("slider.horizontal.3", "Audio, speed and picture", model.speed == 1 ? Look.coldWhite : Look.accent) { panel = .options }
                    .accessibilityFocused($focus, equals: .optionsButton)
            }
        }
    }

    private func icon(_ symbol: String, _ says: String, _ tint: Color = Look.coldWhite, action: @escaping () -> Void) -> some View {
        Button(action: action) { Image(systemName: symbol).font(.system(size: 20, weight: .medium)).foregroundStyle(tint).frame(width: 48, height: 48).contentShape(Rectangle()) }
            .buttonStyle(.plain).accessibilityLabel(says)
    }

    private func disc(_ symbol: String, _ says: String, _ size: CGFloat, _ glyph: CGFloat, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol).font(.system(size: glyph)).foregroundStyle(Look.coldWhite).frame(width: size, height: size).background(Circle().fill(.black.opacity(0.38)))
        }
        .buttonStyle(.plain).accessibilityLabel(says)
    }

    // MARK: - Panels

    private func side(_ which: Panel) -> some View {
        HStack(spacing: 0) {
            Color.black.opacity(0.5).contentShape(Rectangle()).onTapGesture { panel = nil }
                .accessibilityElement().accessibilityLabel("Close panel").accessibilityAddTraits(.isButton).accessibilityAction { panel = nil }
                .accessibilityFocused($focus, equals: .panel)
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    switch which {
                    case .subtitles: subtitles
                    case .options: options
                    }
                }.padding(.vertical, 16)
            }
            .frame(width: 320).background(Color.black)
        }
        .ignoresSafeArea(edges: [.vertical, .leading])
        .background(alignment: .trailing) { Color.black.frame(width: 80).ignoresSafeArea() }
    }

    @ViewBuilder private var subtitles: some View {
        // First, not last: a title can come with 200 tracks.
        choices("TEXT SIZE", SubtitleSize.allCases, model.textSize, \.rawValue) { model.textSize = $0 }
        heading("SUBTITLES")
        row("Off", nil, model.text == nil) { model.choose(text: nil); panel = nil }
        texts("EMBEDDED", model.inside)
        texts("EXTERNAL", model.outside)
        if model.inside.isEmpty, model.outside.isEmpty { remark("No subtitles for this stream") }
    }

    @ViewBuilder private var options: some View {
        heading("AUDIO")
        ForEach(model.sounds) { track in row(track.label, track.detail, track.id == model.sound) { model.choose(sound: track) } }
        if model.sounds.isEmpty { remark("No audio track found yet") }
        // A live stream has nothing ahead to speed into.
        if !model.live { choices("SPEED", playbackSpeeds, model.speed, { speedLabel($0) }) { model.choose(speed: $0) } }
        choices("PICTURE", PictureSize.allCases, model.picture, \.rawValue) { model.picture = $0 }
    }

    @ViewBuilder private func texts(_ title: String, _ tracks: [TextTrack]) -> some View {
        if !tracks.isEmpty {
            heading(title)
            ForEach(tracks) { track in
                let failed: Bool = { if case .outside(let i) = track.source { return model.failedTexts.contains(i) } else { return false } }()
                row(track.label, failed ? "Unavailable" : track.detail, model.text == track.source) { model.choose(text: track); panel = nil }
            }
        }
    }

    private func heading(_ text: String) -> some View {
        Text(text).font(Look.mono(11, bold: true, style: .caption2)).foregroundStyle(Look.dim).padding(.horizontal, 20).padding(.top, 16).padding(.bottom, 6).accessibilityAddTraits(.isHeader)
    }

    private func remark(_ text: String) -> some View {
        Text(text).font(Look.mono(12, style: .caption)).foregroundStyle(Look.dim).padding(.horizontal, 20).padding(.vertical, 12)
    }

    private func row(_ label: String, _ detail: String?, _ chosen: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Circle().fill(chosen ? Look.accent : Look.dim.opacity(0.3)).frame(width: 8, height: 8)
                VStack(alignment: .leading, spacing: 2) {
                    Text(label).font(Look.mono(14, bold: chosen)).foregroundStyle(Look.coldWhite.opacity(chosen ? 1 : 0.8))
                    if let detail { Text(detail).font(Look.mono(11, style: .caption2)).foregroundStyle(Look.dim) }
                }.lineLimit(1)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 20).padding(.vertical, 6).frame(minHeight: 48).contentShape(Rectangle())
        }
        .buttonStyle(.plain).accessibilityAddTraits(chosen ? .isSelected : [])
    }

    private func choices<Value: Hashable>(_ title: String, _ all: [Value], _ chosen: Value, _ label: @escaping (Value) -> String, _ choose: @escaping (Value) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            heading(title)
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 62), spacing: 8)], alignment: .leading, spacing: 8) {
                ForEach(all, id: \.self) { value in
                    Button { choose(value) } label: {
                        Text(label(value)).font(Look.mono(12, bold: value == chosen, style: .caption)).foregroundStyle(value == chosen ? Color.white : Look.coldWhite)
                            .lineLimit(1).minimumScaleFactor(0.7).frame(maxWidth: .infinity, minHeight: 40)
                            .background(Capsule().fill(value == chosen ? Look.accent : Look.coldWhite.opacity(0.08)))
                    }
                    .buttonStyle(.plain).accessibilityAddTraits(value == chosen ? .isSelected : [])
                }
            }.padding(.horizontal, 20)
        }
    }
}

/// Drag or tap to seek; the jump happens on release.
private struct SeekBar: View {
    let position: Int64
    let duration: Int64
    let onScrub: (Int64) -> Void
    let onSeek: (Int64) -> Void
    @State private var dragging = false

    var body: some View {
        GeometryReader { area in
            let part = duration > 0 ? min(max(Double(position) / Double(duration), 0), 1) : 0
            ZStack(alignment: .leading) {
                Capsule().fill(Look.coldWhite.opacity(0.18)).frame(height: 3)
                if duration > 0 {
                    Capsule().fill(Look.accent).frame(width: area.size.width * part, height: 3)
                    Circle().fill(Look.accent).frame(width: dragging ? 16 : 12).position(x: area.size.width * part, y: area.size.height / 2)
                }
            }
            .frame(maxHeight: .infinity).contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0).onChanged { touch in
                guard duration > 0 else { return }
                dragging = true
                onScrub(time(touch.location.x, area.size.width))
            }.onEnded { touch in
                dragging = false
                if duration > 0 { onSeek(time(touch.location.x, area.size.width)) }
            })
        }
        .frame(height: 44).padding(.horizontal, 8)
        .accessibilityElement().accessibilityLabel("Position").accessibilityIdentifier("seek")
        .accessibilityValue(duration > 0 ? "\(formatTime(position)) of \(formatTime(duration))" : "Not available")
        .accessibilityAdjustableAction { onSeek(position + ($0 == .increment ? 30_000 : -30_000)) }
    }

    private func time(_ x: CGFloat, _ width: CGFloat) -> Int64 { Int64(Double(min(max(x / max(width, 1), 0), 1)) * Double(duration)) }
}

private struct Video: UIViewRepresentable {
    let model: PlayerModel

    final class Box: UIView {
        var resized: () -> Void = {}
        override func layoutSubviews() {
            super.layoutSubviews()
            subviews.forEach { $0.frame = bounds }
            resized()
        }
    }

    func makeUIView(context: Context) -> Box {
        let box = Box()
        box.backgroundColor = .black
        box.addSubview(model.view)
        box.resized = { [weak model] in model?.fit() }
        return box
    }

    func updateUIView(_ box: Box, context: Context) {}
}

/// Space, K, J, L and the arrows on a keyboard.
private struct Keys: UIViewRepresentable {
    let model: PlayerModel
    let used: () -> Void

    final class Catcher: UIView {
        var model: PlayerModel?
        var used: () -> Void = {}
        override var canBecomeFirstResponder: Bool { true }
        override func didMoveToWindow() {
            super.didMoveToWindow()
            if window != nil { becomeFirstResponder() }
        }
        override var keyCommands: [UIKeyCommand]? {
            [" ", "k", "j", "l", UIKeyCommand.inputLeftArrow, UIKeyCommand.inputRightArrow].map {
                let command = UIKeyCommand(input: $0, modifierFlags: [], action: #selector(key))
                command.wantsPriorityOverSystemBehavior = true
                return command
            }
        }
        @objc private func key(_ command: UIKeyCommand) {
            guard let model, model.problem == nil else { return }
            switch command.input {
            case "j", UIKeyCommand.inputLeftArrow: model.skip(-PlayerModel.step)
            case "l", UIKeyCommand.inputRightArrow: model.skip(PlayerModel.step)
            default: model.toggle()
            }
            used()
        }
    }

    func makeUIView(context: Context) -> Catcher { Catcher() }
    func updateUIView(_ view: Catcher, context: Context) { view.model = model; view.used = used }
}
