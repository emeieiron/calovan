// swift-tools-version: 5.9
import PackageDescription
let package = Package(
  name: "_ios-jupiter",
  platforms: [
    .iOS("15.0")
  ],
  products: [
    .library(
      name: "_ios-jupiter",
      type: .none,
      targets: ["_ios-jupiter"]
    )
  ],
  dependencies: [
  ],
  targets: [
    .target(
      name: "_ios-jupiter",
      dependencies: [
      ]
    )
  ]
)
