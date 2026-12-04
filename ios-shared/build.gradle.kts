// Unified iOS Kotlin framework for Flare. Links and exports :sharedLogic along with all venue
// modules (:venue-decibel, :venue-hyperliquid, :venue-jupiter, :venue-phoenix) into one
// `SharedLogic` framework.
// Xcode runs :ios-shared:embedAndSignAppleFrameworkForXcode.
plugins {
  alias(libs.plugins.kotlinMultiplatform)
  alias(libs.plugins.skie)
}

kotlin {
  listOf(
      iosArm64(),
      iosSimulatorArm64(),
    )
    .forEach { iosTarget ->
      iosTarget.binaries.framework {
        baseName = "SharedLogic"
        isStatic = true
        binaryOption("bundleId", "xyz.mcxross.flare.sharedLogic")
        export(project(":sharedLogic"))
        export(project(":venue-decibel"))
        export(project(":venue-hyperliquid"))
        export(project(":venue-jupiter"))
        export(project(":venue-phoenix"))
      }
    }

  sourceSets {
    commonMain.dependencies {
      api(project(":sharedLogic"))
      api(project(":venue-decibel"))
      api(project(":venue-hyperliquid"))
      api(project(":venue-jupiter"))
      api(project(":venue-phoenix"))
    }
  }
}
