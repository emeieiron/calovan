// swift-tools-version: 5.9
import PackageDescription
let package = Package(
  name: "_sharedUI",
  platforms: [
    .iOS("15.0")
  ],
  products: [
    .library(
      name: "_sharedUI",
      type: .none,
      targets: ["_sharedUI"]
    )
  ],
  dependencies: [
  ],
  targets: [
    .target(
      name: "_sharedUI",
      dependencies: [
      ]
    )
  ]
)
