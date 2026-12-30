import SwiftUI
import UIKit

final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        MainActor.assumeIsolated { Turn.allowed }
    }
}

@main
struct StremapkApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    @StateObject private var shell = Shell()
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            RootView(shell: shell)
                .preferredColorScheme(.dark)
                .onOpenURL { shell.open(link: $0.absoluteString) }
                .task { shell.start() }
        }
        .onChange(of: phase) { now in
            switch now {
            case .active: shell.returned()
            case .background: shell.left()
            default: break
            }
        }
    }
}

private struct RootView: View {
    @ObservedObject var shell: Shell

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            WebPage(view: shell.web)
                .opacity(shell.boot == .ready ? 1 : 0)
                .accessibilityHidden(shell.player != nil || shell.boot != .ready)
            if shell.boot == .starting, shell.player == nil { Starting() }
            if case .failed(let reason) = shell.boot { failed(reason) }
            if let player = shell.player {
                PlayerScreen(model: player, downloads: shell.downloads) { shell.closePlayer() }
                    .transition(.opacity)
                    .zIndex(1)
            }
        }
        .statusBarHidden(shell.player != nil)
        .persistentSystemOverlays(shell.player != nil ? .hidden : .automatic)
    }

    private func failed(_ reason: String) -> some View {
        VStack(spacing: 12) {
            Text("STREAMING SERVER UNAVAILABLE").font(Look.caps).foregroundStyle(Look.accent).accessibilityAddTraits(.isHeader)
            Text("The app's own server did not start on 127.0.0.1:11470. \(reason). The interface and torrent streams need it. Close other streaming apps, then retry.")
                .font(Look.mono(14)).foregroundStyle(Look.coldWhite).multilineTextAlignment(.center)
            Pill(text: "RETRY", primary: true) { shell.start() }.padding(.top, 12)
        }
        .frame(maxWidth: 420).padding(24)
    }
}

private struct Starting: View {
    // Most starts finish in well under a second; avoid flashing a spinner.
    @State private var visible = false

    var body: some View {
        ZStack {
            if visible {
                VStack(spacing: 16) {
                    ProgressView().controlSize(.large).tint(Look.accent)
                    Text("STARTING STREAMING SERVER").font(Look.caps).foregroundStyle(Look.dim)
                }
                .accessibilityElement(children: .combine)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .accessibilityHidden(!visible)
        .task {
            try? await Task.sleep(nanoseconds: 600_000_000)
            if !Task.isCancelled {
                visible = true
                UIAccessibility.post(notification: .announcement, argument: "STARTING STREAMING SERVER")
            }
        }
    }
}

private struct WebPage: UIViewRepresentable {
    let view: UIView
    func makeUIView(context: Context) -> UIView { view }
    func updateUIView(_ view: UIView, context: Context) {}
}
