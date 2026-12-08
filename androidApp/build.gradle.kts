import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

val calovanEdgeWorkerUrl =
  providers.gradleProperty("calovanEdgeWorkerUrl").orElse("https://markets.calovan.xyz")

// Decibel venue settings: the Calovan Worker it talks to and the builder that receives Calovan's fee.
val calovanWorkerUrl =
  providers
    .gradleProperty("calovanWorkerUrl")
    // Decibel is mainnet-only, so an unqualified build is a real one. For a local Worker pass
    // -PcalovanWorkerUrl=http://10.0.2.2:8787; the Android Emulator routes 10.0.2.2 to the
    // development host, where 127.0.0.1 would address the emulator itself.
    .orElse("https://api.calovan.xyz")

val calovanBuilderAddress =
  providers
    .gradleProperty("calovanBuilderAddress")
    .orElse("0xe05e75a9f25b254fcc354d5a68d7d15f7b97ac6ee56922fac3c1c27009d0c25b")

// Calovan's builder on Hyperliquid, which receives the optional builder fee; none unless set.
val calovanHyperliquidBuilderAddress =
  providers.gradleProperty("calovanHyperliquidBuilderAddress").orElse("")

// Jupiter Worker proxy URL (holds Jupiter x-api-key + Helius RPC server-side) and optional direct
// RPC/referral overrides for local development.
val calovanJupiterWorkerUrl =
  providers.gradleProperty("calovanJupiterWorkerUrl").orElse("https://jupiter.calovan.xyz")
val calovanRoomsUrl = providers.gradleProperty("calovanRoomsUrl").orElse("https://live.calovan.xyz")
val calovanJupiterRpcUrl = providers.gradleProperty("calovanJupiterRpcUrl").orElse("")
val calovanJupiterReferralAccount = providers.gradleProperty("calovanJupiterReferralAccount").orElse("")

// Phoenix Perpetuals (Ellipsis Labs on Solana): defaults to Phoenix mainnet API + Calovan's Solana
// RPC proxy; optional direct RPC override and Flight builder authority (empty by default).
val calovanPhoenixApiUrl =
  providers.gradleProperty("calovanPhoenixApiUrl").orElse("https://perp-api.phoenix.trade")
val calovanPhoenixRpcUrl = providers.gradleProperty("calovanPhoenixRpcUrl").orElse("")
val calovanPhoenixBuilderAddress = providers.gradleProperty("calovanPhoenixBuilderAddress").orElse("")

// A distributable release build is signed with the key CI passes in; without it, release builds
// stay unsigned for local use. See .github/workflows/release-android.yml.
val releaseKeystore = providers.gradleProperty("calovanKeystoreFile")
val releaseSigned = releaseKeystore.isPresent

// Calovan public version and build number live in version.properties, which iOS reads too.
val calovanVersionProperties =
  providers
    .fileContents(rootProject.layout.projectDirectory.file("version.properties"))
    .asText
    .map { Properties().apply { load(it.reader()) } }
    .get()

data class CalovanVersion(val name: String, val code: Int)

fun calovanVersion(versionKey: String, buildKey: String): CalovanVersion {
  val name = calovanVersionProperties.getProperty(versionKey).orEmpty().trim()
  require(Regex("""(\d+)\.(\d{1,2})\.(\d{1,2})""").matches(name)) {
    "$versionKey in version.properties must look like 1.2.3 with minor and patch below 100, got '$name'"
  }
  val build = calovanVersionProperties.getProperty(buildKey).orEmpty().trim()
  val code =
    build.toIntOrNull()?.takeIf { Regex("[1-9][0-9]{0,9}").matches(build) && it in 1..2100000000 }
      ?: error(
        "$buildKey in version.properties must be an integer from 1 to 2100000000, got '$build'",
      )
  return CalovanVersion(name, code)
}

val appVersion = calovanVersion("CALOVAN_VERSION", "CALOVAN_BUILD")

// Apply google-services only when a google-services.json matching com.calovan.app is present,
// so unified builds never break before the unified applicationId is registered in Firebase.
val hasUnifiedGoogleServices =
  listOf(file("google-services.json"), file("src/main/google-services.json")).any { candidate ->
    candidate.isFile && candidate.readText().contains("\"package_name\": \"com.calovan.app\"")
  }

plugins {
  alias(libs.plugins.androidApplication)
  alias(libs.plugins.composeCompiler)
  alias(libs.plugins.baselineprofile)
}

if (hasUnifiedGoogleServices) {
  apply(plugin = "com.google.gms.google-services")
}

kotlin {
  compilerOptions {
    jvmTarget = JvmTarget.JVM_11
  }
}

dependencies {
  coreLibraryDesugaring(libs.desugar.jdk.libs)
  implementation(project(":sharedUI"))
  implementation(project(":venue-decibel"))
  implementation(project(":venue-hyperliquid"))
  implementation(project(":venue-jupiter"))
  implementation(project(":venue-phoenix"))

  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.core.splashscreen)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.fragment)
  implementation(libs.coil.compose)
  implementation(libs.kotlinx.coroutines.core)
  // Keep kotlinx-datetime on the 0.6.x binary-compat artifact required by Cloudflare RealtimeKit
  // (RtkLogger references kotlinx.datetime.Clock.System), preventing transitive upgrades (e.g.
  // 0.8.0 from kaptos) from stripping the Clock$System shim at runtime.
  implementation(libs.kotlinx.datetime) {
    version { strictly(libs.versions.kotlinx.datetime.get()) }
  }
  implementation(libs.gitlive.firebase.app)
  implementation(libs.gitlive.firebase.messaging)
  // Hands the shipped baseline profile to ART on installs that don't apply it themselves, like
  // sideloads.
  implementation(libs.androidx.profileinstaller)
  baselineProfile(project(":baselineprofile"))

  implementation(libs.compose.uiToolingPreview)
  debugImplementation(libs.compose.uiTooling)

  androidTestImplementation(libs.androidx.testExt.junit)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.uiautomator)
}

android {
  namespace = "com.calovan.app"
  compileSdk {
    version =
      release(libs.versions.android.compileSdk.get().toInt()) {
        minorApiLevel = 0
      }
  }

  defaultConfig {
    applicationId = "com.calovan.app"
    minSdk = libs.versions.android.minSdk.get().toInt()
    targetSdk {
      version = release(libs.versions.android.targetSdk.get().toInt())
    }
    versionCode = appVersion.code
    versionName = appVersion.name
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    resValue("string", "calovan_edge_worker_url", calovanEdgeWorkerUrl.get())
    resValue("string", "calovan_rooms_url", calovanRoomsUrl.get())
    resValue("string", "calovan_worker_url", calovanWorkerUrl.get())
    resValue("string", "calovan_builder_address", calovanBuilderAddress.get())
    resValue("string", "calovan_hyperliquid_builder_address", calovanHyperliquidBuilderAddress.get())
    resValue("string", "calovan_jupiter_worker_url", calovanJupiterWorkerUrl.get())
    resValue("string", "calovan_jupiter_rpc_url", calovanJupiterRpcUrl.get())
    resValue("string", "calovan_jupiter_referral_account", calovanJupiterReferralAccount.get())
    resValue("string", "calovan_phoenix_api_url", calovanPhoenixApiUrl.get())
    resValue("string", "calovan_phoenix_rpc_url", calovanPhoenixRpcUrl.get())
    resValue("string", "calovan_phoenix_builder_address", calovanPhoenixBuilderAddress.get())

    if (releaseSigned) {
      check(calovanEdgeWorkerUrl.get().startsWith("https://")) {
        "A signed release needs an HTTPS calovanEdgeWorkerUrl, not ${calovanEdgeWorkerUrl.get()}"
      }
      check(calovanRoomsUrl.get().startsWith("https://")) {
        "A signed release needs an HTTPS calovanRoomsUrl, not ${calovanRoomsUrl.get()}"
      }
      check(calovanWorkerUrl.get().startsWith("https://")) {
        "A signed release needs an HTTPS calovanWorkerUrl, not ${calovanWorkerUrl.get()}"
      }
      check(calovanJupiterWorkerUrl.get().startsWith("https://")) {
        "A signed release needs an HTTPS calovanJupiterWorkerUrl, not ${calovanJupiterWorkerUrl.get()}"
      }
      check(calovanPhoenixApiUrl.get().startsWith("https://")) {
        "A signed release needs an HTTPS calovanPhoenixApiUrl, not ${calovanPhoenixApiUrl.get()}"
      }
    }
  }
  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
  signingConfigs {
    if (releaseSigned) {
      create("release") {
        storeFile = file(releaseKeystore.get())
        storePassword = providers.gradleProperty("calovanKeystorePassword").get()
        keyAlias = providers.gradleProperty("calovanKeyAlias").get()
        keyPassword = providers.gradleProperty("calovanKeyPassword").get()
      }
    }
  }
  buildTypes {
    release {
      if (releaseSigned) {
        signingConfig = signingConfigs.getByName("release")
      }
      // Phones only: 64- and 32-bit ARM. The x86 and obsolete ABIs some libraries carry add ~14 MB.
      ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
      // R8 shrinks, optimises and obfuscates the release build; resources nothing references go
      // too.
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(
        getDefaultProguardFile("proguard-android-optimize.txt"),
        "proguard-rules.pro",
      )
    }
  }
  compileOptions {
    isCoreLibraryDesugaringEnabled = true
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    resValues = true
  }
}

androidComponents {
  onVariants { variant ->
    if (variant.buildType in setOf("nonMinifiedRelease", "benchmarkRelease")) {
      variant.sources.manifests.addStaticManifestFile(
        file("src/benchmark/AndroidManifest.xml").path,
      )
    }
  }
}
