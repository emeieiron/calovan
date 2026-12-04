import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

val flareEdgeWorkerUrl =
  providers.gradleProperty("flareEdgeWorkerUrl").orElse("https://markets.mcxross.xyz")

// Decibel venue settings: the Flare Worker it talks to and the builder that receives Flare's fee.
val flareWorkerUrl =
  providers
    .gradleProperty("flareWorkerUrl")
    // Decibel is mainnet-only, so an unqualified build is a real one. For a local Worker pass
    // -PflareWorkerUrl=http://10.0.2.2:8787; the Android Emulator routes 10.0.2.2 to the
    // development host, where 127.0.0.1 would address the emulator itself.
    .orElse("https://api.mcxross.xyz")

val flareBuilderAddress =
  providers
    .gradleProperty("flareBuilderAddress")
    .orElse("0xe05e75a9f25b254fcc354d5a68d7d15f7b97ac6ee56922fac3c1c27009d0c25b")

// Flare's builder on Hyperliquid, which receives the optional builder fee; none unless set.
val flareHyperliquidBuilderAddress =
  providers.gradleProperty("flareHyperliquidBuilderAddress").orElse("")

// Jupiter Worker proxy URL (holds Jupiter x-api-key + Helius RPC server-side) and optional direct
// RPC/referral overrides for local development.
val flareJupiterWorkerUrl =
  providers.gradleProperty("flareJupiterWorkerUrl").orElse("https://jupiter.mcxross.xyz")
val flareRoomsUrl = providers.gradleProperty("flareRoomsUrl").orElse("https://live.mcxross.xyz")
val flareJupiterRpcUrl = providers.gradleProperty("flareJupiterRpcUrl").orElse("")
val flareJupiterReferralAccount = providers.gradleProperty("flareJupiterReferralAccount").orElse("")

// Phoenix Perpetuals (Ellipsis Labs on Solana): defaults to Phoenix mainnet API + Flare's Solana
// RPC proxy; optional direct RPC override and Flight builder authority (empty by default).
val flarePhoenixApiUrl =
  providers.gradleProperty("flarePhoenixApiUrl").orElse("https://perp-api.phoenix.trade")
val flarePhoenixRpcUrl = providers.gradleProperty("flarePhoenixRpcUrl").orElse("")
val flarePhoenixBuilderAddress = providers.gradleProperty("flarePhoenixBuilderAddress").orElse("")

// A distributable release build is signed with the key CI passes in; without it, release builds
// stay unsigned for local use. See .github/workflows/release-android.yml.
val releaseKeystore = providers.gradleProperty("flareKeystoreFile")
val releaseSigned = releaseKeystore.isPresent

// Unified Flare public version and build number live in version.properties, which iOS reads too.
val flareVersionProperties =
  providers
    .fileContents(rootProject.layout.projectDirectory.file("version.properties"))
    .asText
    .map { Properties().apply { load(it.reader()) } }
    .get()

data class FlareVersion(val name: String, val code: Int)

fun flareVersion(versionKey: String, buildKey: String): FlareVersion {
  val name = flareVersionProperties.getProperty(versionKey).orEmpty().trim()
  require(Regex("""(\d+)\.(\d{1,2})\.(\d{1,2})""").matches(name)) {
    "$versionKey in version.properties must look like 1.2.3 with minor and patch below 100, got '$name'"
  }
  val build = flareVersionProperties.getProperty(buildKey).orEmpty().trim()
  val code =
    build.toIntOrNull()?.takeIf { Regex("[1-9][0-9]{0,9}").matches(build) && it in 1..2100000000 }
      ?: error(
        "$buildKey in version.properties must be an integer from 1 to 2100000000, got '$build'",
      )
  return FlareVersion(name, code)
}

val appVersion = flareVersion("FLARE_VERSION", "FLARE_BUILD")

// Apply google-services only when a google-services.json matching xyz.mcxross.flare is present,
// so unified builds never break before the unified applicationId is registered in Firebase.
val hasUnifiedGoogleServices =
  listOf(file("google-services.json"), file("src/main/google-services.json")).any { candidate ->
    candidate.isFile && candidate.readText().contains("\"package_name\": \"xyz.mcxross.flare\"")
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
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.core.splashscreen)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.fragment)
  implementation(libs.androidx.room3.runtime)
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
  debugImplementation(libs.compose.material3)
  debugImplementation(libs.compose.foundation)

  androidTestImplementation(libs.androidx.testExt.junit)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.uiautomator)
}

android {
  namespace = "xyz.mcxross.flare"
  compileSdk {
    version =
      release(libs.versions.android.compileSdk.get().toInt()) {
        minorApiLevel = 0
      }
  }

  defaultConfig {
    applicationId = "xyz.mcxross.flare"
    minSdk = libs.versions.android.minSdk.get().toInt()
    targetSdk {
      version = release(libs.versions.android.targetSdk.get().toInt())
    }
    versionCode = appVersion.code
    versionName = appVersion.name
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    resValue("string", "flare_edge_worker_url", flareEdgeWorkerUrl.get())
    resValue("string", "flare_rooms_url", flareRoomsUrl.get())
    resValue("string", "flare_worker_url", flareWorkerUrl.get())
    resValue("string", "flare_builder_address", flareBuilderAddress.get())
    resValue("string", "flare_hyperliquid_builder_address", flareHyperliquidBuilderAddress.get())
    resValue("string", "flare_jupiter_worker_url", flareJupiterWorkerUrl.get())
    resValue("string", "flare_jupiter_rpc_url", flareJupiterRpcUrl.get())
    resValue("string", "flare_jupiter_referral_account", flareJupiterReferralAccount.get())
    resValue("string", "flare_phoenix_api_url", flarePhoenixApiUrl.get())
    resValue("string", "flare_phoenix_rpc_url", flarePhoenixRpcUrl.get())
    resValue("string", "flare_phoenix_builder_address", flarePhoenixBuilderAddress.get())

    if (releaseSigned) {
      check(flareEdgeWorkerUrl.get().startsWith("https://")) {
        "A signed release needs an HTTPS flareEdgeWorkerUrl, not ${flareEdgeWorkerUrl.get()}"
      }
      check(flareRoomsUrl.get().startsWith("https://")) {
        "A signed release needs an HTTPS flareRoomsUrl, not ${flareRoomsUrl.get()}"
      }
      check(flareWorkerUrl.get().startsWith("https://")) {
        "A signed release needs an HTTPS flareWorkerUrl, not ${flareWorkerUrl.get()}"
      }
      check(flareJupiterWorkerUrl.get().startsWith("https://")) {
        "A signed release needs an HTTPS flareJupiterWorkerUrl, not ${flareJupiterWorkerUrl.get()}"
      }
      check(flarePhoenixApiUrl.get().startsWith("https://")) {
        "A signed release needs an HTTPS flarePhoenixApiUrl, not ${flarePhoenixApiUrl.get()}"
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
        storePassword = providers.gradleProperty("flareKeystorePassword").get()
        keyAlias = providers.gradleProperty("flareKeyAlias").get()
        keyPassword = providers.gradleProperty("flareKeyPassword").get()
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
