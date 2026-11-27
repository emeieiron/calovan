// The iOS app's Kotlin framework for the Jupiter build. It links :shared with
// :venue-jupiter and exports both so Swift sees the same `Shared` framework.
plugins {
  alias(libs.plugins.kotlinMultiplatform)
  alias(libs.plugins.composeMultiplatform)
  alias(libs.plugins.composeCompiler)
}

kotlin {
  listOf(
      iosArm64(),
      iosSimulatorArm64(),
    )
    .forEach { iosTarget ->
      iosTarget.binaries.framework {
        baseName = "Shared"
        isStatic = true
        binaryOption("bundleId", "xyz.mcxross.flare.shared")
        export(project(":shared"))
        export(project(":venue-jupiter"))
      }
    }

  sourceSets {
    commonMain.dependencies {
      api(project(":shared"))
      api(project(":venue-jupiter"))
      implementation(libs.compose.runtime)
      implementation(libs.compose.ui)
    }
  }
}
