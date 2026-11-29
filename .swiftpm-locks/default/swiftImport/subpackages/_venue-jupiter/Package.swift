// swift-tools-version: 5.9
import PackageDescription
let package = Package(
  name: "_venue-jupiter",
  platforms: [
    .iOS("15.0")
  ],
  products: [
    .library(
      name: "_venue-jupiter",
      type: .none,
      targets: ["_venue-jupiter"]
    )
  ],
  dependencies: [
  ],
  targets: [
    .target(
      name: "_venue-jupiter",
      dependencies: [
      ]
    )
  ]
)
