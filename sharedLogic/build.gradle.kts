import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.kotlinMultiplatform)
  alias(libs.plugins.androidMultiplatformLibrary)
  alias(libs.plugins.kotlinSerialization)
  alias(libs.plugins.ksp)
  alias(libs.plugins.androidxRoom3)
}

kotlin {
  listOf(iosArm64(), iosSimulatorArm64())

  android {
    namespace = "xyz.mcxross.flare.sharedLogic"
    compileSdk {
      version =
        release(libs.versions.android.compileSdk.get().toInt()) {
          minorApiLevel = 0
        }
    }
    minSdk = libs.versions.android.minSdk.get().toInt()

    compilerOptions {
      jvmTarget = JvmTarget.JVM_11
    }
    androidResources {
      enable = true
    }
    withHostTest {
      isIncludeAndroidResources = true
    }
    withDeviceTestBuilder {
      sourceSetTreeName = "test"
    }
      .configure {
        instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
      }
  }

  sourceSets {
    androidMain.dependencies {
      implementation(libs.androidx.biometric)
      implementation(libs.androidx.core.ktx)
      implementation(libs.ktor.client.okhttp)
      api(libs.gitlive.firebase.app)
      implementation(libs.gitlive.firebase.messaging)
    }
    commonMain.dependencies {
      implementation(project(":decimals"))
      api(project(":strategies"))
      implementation(project(":jev"))
      api(libs.androidx.lifecycle.viewmodel)
      implementation(libs.androidx.datastore.preferences)
      api(libs.androidx.room3.runtime)
      implementation(libs.androidx.sqlite.bundled)
      implementation(libs.koin.core)
      implementation(libs.koin.core.viewmodel)
      implementation(libs.kotlinx.coroutines.core)
      // Exposed by TradingStreak.qualifyingDates, so consumers compile against it.
      api(libs.kotlinx.datetime)
      implementation(libs.kotlinx.serialization.json)
      implementation(libs.ktor.client.content.negotiation)
      implementation(libs.ktor.client.core)
      implementation(libs.ktor.client.websockets)
      implementation(libs.ktor.serialization.kotlinx.json)
    }
    commonTest.get().kotlin.srcDir("src/commonTestFixtures/kotlin")
    commonTest.dependencies {
      implementation(libs.kotlin.test)
      implementation(libs.kotlinx.coroutines.test)
      implementation(libs.ktor.client.mock)
    }
    iosMain.dependencies {
      implementation(libs.ktor.client.darwin)
    }
  }
}

dependencies {
  add("kspAndroid", libs.androidx.room3.compiler)
  add("kspIosArm64", libs.androidx.room3.compiler)
  add("kspIosSimulatorArm64", libs.androidx.room3.compiler)
}

room3 {
  schemaDirectory("$projectDir/schemas")
}

// AGP's host-test lint tasks consume Room's KSP output, but the current
// Android-KMP/KSP integration does not declare that relationship itself.
// Keep clean and parallel verification builds deterministic until the plugins do.
afterEvaluate {
  val kspAndroidHostTest = tasks.named("kspAndroidHostTest")
  listOf("generateAndroidHostTestLintModel", "lintAnalyzeAndroidHostTest").forEach { taskName ->
    tasks.named(taskName).configure {
      dependsOn(kspAndroidHostTest)
    }
  }
}
