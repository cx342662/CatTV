// swift-tools-version: 5.9
import PackageDescription
let package = Package(
    name: "CatTVCore",
    platforms: [.iOS(.v16), .macOS(.v13)],
    products: [.library(name: "CatTVCore", targets: ["CatTVCore"])],
    dependencies: [.package(url: "https://github.com/scinfu/SwiftSoup.git", revision: "aa85ee96017a730031bafe411cde24a08a17a9c9")],
    targets: [
        .target(name: "CatTVCore", dependencies: [.product(name: "SwiftSoup", package: "SwiftSoup")]),
        .testTarget(name: "CatTVCoreTests", dependencies: ["CatTVCore"])
    ]
)
