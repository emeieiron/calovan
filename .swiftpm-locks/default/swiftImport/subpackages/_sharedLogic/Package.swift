// swift-tools-version: 5.9
import PackageDescription
let package = Package(
  name: "_sharedLogic",
  platforms: [
    .iOS("15.0")
  ],
  products: [
    .library(
      name: "_sharedLogic",
      type: .none,
      targets: ["_sharedLogic"]
    )
  ],
  dependencies: [
  ],
  targets: [
    .target(
      name: "_sharedLogic",
      dependencies: [
      ]
    )
  ]
)
