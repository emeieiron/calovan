// swift-tools-version: 5.9
import PackageDescription
let package = Package(
  name: "_venue-hyperliquid",
  platforms: [
    .iOS("15.0")
  ],
  products: [
    .library(
      name: "_venue-hyperliquid",
      type: .none,
      targets: ["_venue-hyperliquid"]
    )
  ],
  dependencies: [
  ],
  targets: [
    .target(
      name: "_venue-hyperliquid",
      dependencies: [
      ]
    )
  ]
)
