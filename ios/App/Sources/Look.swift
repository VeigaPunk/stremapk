import SwiftUI
import UIKit

/// The native screens share the web theme: black, cold white, purple, JetBrains Mono NL.
enum Look {
    static let coldWhite = Color(red: 0xE7 / 255, green: 0xEF / 255, blue: 0xF9 / 255)
    static let dim = Color(red: 0x9A / 255, green: 0xA7 / 255, blue: 0xB8 / 255)
    static let accent = Color(red: 0x7B / 255, green: 0x5B / 255, blue: 0xF5 / 255)

    static func mono(_ size: CGFloat, bold: Bool = false, style: Font.TextStyle = .body) -> Font {
        .custom(bold ? "JetBrainsMonoNLNFM-Bold" : "JetBrainsMonoNLNFM-Regular", size: size, relativeTo: style)
    }
    static let caps = mono(12, bold: true, style: .caption)
}

struct Pill: View {
    let text: String
    let primary: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(text).font(Look.caps).tracking(1)
                .foregroundStyle(primary ? Color.white : Look.coldWhite)
                .padding(.horizontal, 22).frame(minHeight: 44)
                .background(Capsule().fill(primary ? Look.accent : Color.clear))
                .overlay(Capsule().strokeBorder(primary ? Color.clear : Look.dim.opacity(0.5)))
        }
        .buttonStyle(.plain)
    }
}

/// The player is landscape, everything else turns freely.
@MainActor
enum Turn {
    static var allowed: UIInterfaceOrientationMask = .all

    static func set(_ mask: UIInterfaceOrientationMask) {
        allowed = mask
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            scene.windows.forEach { $0.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations() }
            if mask != .all { scene.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { _ in } }
        }
    }
}
