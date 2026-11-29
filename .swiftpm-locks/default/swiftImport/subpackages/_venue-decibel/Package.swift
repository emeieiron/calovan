// swift-tools-version: 5.9
import PackageDescription
let package = Package(
  name: "_venue-decibel",
  platforms: [
    .iOS("15.0")
  ],
  products: [
    .library(
      name: "_venue-decibel",
      type: .none,
      targets: ["_venue-decibel"]
    )
  ],
  dependencies: [
  ],
  targets: [
    .target(
      name: "_venue-decibel",
      dependencies: [
      ]
    )
  ]
)
