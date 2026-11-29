// swift-tools-version: 5.9
import PackageDescription
let package = Package(
  name: "_ios-decibel",
  platforms: [
    .iOS("15.0")
  ],
  products: [
    .library(
      name: "_ios-decibel",
      type: .none,
      targets: ["_ios-decibel"]
    )
  ],
  dependencies: [
  ],
  targets: [
    .target(
      name: "_ios-decibel",
      dependencies: [
      ]
    )
  ]
)
