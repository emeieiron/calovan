// swift-tools-version: 5.9
import PackageDescription
let package = Package(
  name: "_ios-hyperliquid",
  platforms: [
    .iOS("15.0")
  ],
  products: [
    .library(
      name: "_ios-hyperliquid",
      type: .none,
      targets: ["_ios-hyperliquid"]
    )
  ],
  dependencies: [
  ],
  targets: [
    .target(
      name: "_ios-hyperliquid",
      dependencies: [
      ]
    )
  ]
)
