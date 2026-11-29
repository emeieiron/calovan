// The iOS app's Kotlin framework for the Hyperliquid build. It links :sharedLogic and
// :venue-hyperliquid and exports them, so Swift sees the pure KMP `SharedLogic` framework whichever
// exchange builds.
// Xcode runs :ios-${FLARE_VENUE}:embedAndSignAppleFrameworkForXcode; see iosApp/Configuration.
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
        export(project(":venue-hyperliquid"))
      }
    }

  sourceSets {
    commonMain.dependencies {
      api(project(":sharedLogic"))
      api(project(":venue-hyperliquid"))
    }
  }
}
