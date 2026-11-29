// The iOS app's Kotlin framework for the Jupiter build. It links :sharedLogic and
// :venue-jupiter and exports them so Swift sees the pure KMP `SharedLogic` framework.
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
        export(project(":venue-jupiter"))
      }
    }

  sourceSets {
    commonMain.dependencies {
      api(project(":sharedLogic"))
      api(project(":venue-jupiter"))
    }
  }
}
