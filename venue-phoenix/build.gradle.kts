import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Phoenix Perpetuals behind Flare's venue seam: Solana on-chain orderbook perps with direct owner
// signing, optional delegated device trading key (DelegateTrader), Ember USDC margin
// deposit/withdraw, referral activation, and optional Flight builder fees.
plugins {
  alias(libs.plugins.kotlinMultiplatform)
  alias(libs.plugins.androidMultiplatformLibrary)
  alias(libs.plugins.kotlinSerialization)
}

kotlin {
  listOf(iosArm64(), iosSimulatorArm64())

  android {
    namespace = "xyz.mcxross.flare.venue.phoenix"
    compileSdk {
      version =
        release(libs.versions.android.compileSdk.get().toInt()) {
          minorApiLevel = 0
        }
    }
    minSdk = libs.versions.android.minSdk.get().toInt()
    compilerOptions.jvmTarget = JvmTarget.JVM_11
    withHostTest {}
  }

  sourceSets {
    commonTest.get().kotlin.srcDir("../sharedLogic/src/commonTestFixtures/kotlin")
    commonMain.dependencies {
      api(project(":sharedLogic"))
      implementation(project(":strategies"))
      implementation(project(":decimals"))
      implementation(project(":phoenix"))
      implementation(libs.koin.core)
      implementation(libs.ktor.client.core)
      implementation(libs.androidx.room3.runtime)
      implementation(libs.kotlinx.serialization.json)
    }
    commonTest.dependencies {
      implementation(libs.kotlin.test)
      implementation(libs.kotlinx.coroutines.test)
      implementation(libs.ktor.client.mock)
      implementation(libs.ktor.client.content.negotiation)
      implementation(libs.ktor.serialization.kotlinx.json)
      implementation(libs.androidx.datastore.preferences)
    }
  }
}
