// swift-tools-version: 5.9
import PackageDescription
let package = Package(
  name: "KotlinMultiplatformLinkedPackage",
  platforms: [
    .iOS("15.0")
  ],
  products: [
    .library(
      name: "KotlinMultiplatformLinkedPackage",
      type: .none,
      targets: ["KotlinMultiplatformLinkedPackage"]
    )
  ],
  dependencies: [
    .package(path: "subpackages/_ios-decibel"),
    .package(path: "subpackages/_ios-hyperliquid"),
    .package(path: "subpackages/_ios-jupiter"),
    .package(path: "subpackages/_sharedLogic"),
    .package(path: "subpackages/_sharedUI"),
    .package(path: "subpackages/_venue-decibel"),
    .package(path: "subpackages/_venue-hyperliquid"),
    .package(path: "subpackages/_venue-jupiter"),
    .package(path: "subpackages/dev_gitlive_firebase_app_3_0_0_beta1"),
    .package(path: "subpackages/dev_gitlive_firebase_messaging_3_0_0_beta1")
  ],
  targets: [
    .target(
      name: "KotlinMultiplatformLinkedPackage",
      dependencies: [
        .product(name: "_ios-decibel", package: "_ios-decibel"),
        .product(name: "_ios-hyperliquid", package: "_ios-hyperliquid"),
        .product(name: "_ios-jupiter", package: "_ios-jupiter"),
        .product(name: "_sharedLogic", package: "_sharedLogic"),
        .product(name: "_sharedUI", package: "_sharedUI"),
        .product(name: "_venue-decibel", package: "_venue-decibel"),
        .product(name: "_venue-hyperliquid", package: "_venue-hyperliquid"),
        .product(name: "_venue-jupiter", package: "_venue-jupiter"),
        .product(name: "dev_gitlive_firebase_app_3_0_0_beta1", package: "dev_gitlive_firebase_app_3_0_0_beta1"),
        .product(name: "dev_gitlive_firebase_messaging_3_0_0_beta1", package: "dev_gitlive_firebase_messaging_3_0_0_beta1")
      ]
    )
  ]
)
