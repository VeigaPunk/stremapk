// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "StremapkCore",
    platforms: [.iOS(.v16), .macOS(.v13)],
    products: [.library(name: "StremapkCore", targets: ["StremapkCore"])],
    targets: [
        .target(name: "StremapkCore"),
        .testTarget(name: "StremapkCoreTests", dependencies: ["StremapkCore"]),
    ]
)
