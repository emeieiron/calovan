# Contributing to Flare

Flare handles private keys and leveraged trading. A small patch can have financial consequences, so correctness and explicit failure behavior take priority over convenience.

## Development principles

1. Keep protocol and chain code out of ViewModels and composables.
2. Use Kaptos for every Aptos payload, simulation, signature, submission, balance query, and transaction wait.
3. Keep the protocol and chain modules (`:decibel`, `:hyperliquid`, `:jupiter`, `:phoenix`, `:solana-core`, `:aptos-*`) Compose-free and multiplatform.
4. Accept transaction prices, quantities, and collateral amounts as decimal strings. Do not introduce `Double` into transaction construction.
5. Simulate before authorization, journal the signed hash before submission, and preserve uncertain outcomes for reconciliation.
6. Never log secrets, signatures, complete transaction payloads, session tokens, or private account responses.
7. Preserve Flare's pinned dependency baseline. When integration fails because Kaptos lacks an API, update Kaptos rather than lowering Flare's Compose, Kotlin, Android, or Vico versions.

## Modules

- `:sharedLogic` is exchange-neutral: ViewModels, repositories, storage, and the venue interfaces (`Venue`, `VenueDescriptor`, the repositories, `OrderRules`, `CredentialParser`). It must not depend on any exchange or chain SDK (`:decibel`, `:hyperliquid`, `:jupiter`, `:phoenix`, `:solana-core`, Kaptos, FastKrypto).
- `:sharedUI` holds the Android screens in Compose and `iosApp` the SwiftUI screens. Both render the same ViewModels.
- Each exchange lives in a `:venue-*` module (`decibel`, `hyperliquid`, `jupiter`, `phoenix`) that implements those interfaces with its SDK and binds them in `Venue.module()`. Its words, limits and links reach the screens through the `VenueDescriptor`.
- `:decimals` holds exact decimal math, `:strategies` the auto-trading strategies and paper simulator, and `:jev` the client for the optional Jev decision service.
- One app carries every venue: `:androidApp` on Android and, on iOS, the `SharedLogic` framework from `:ios-shared`, built by the `Flare` scheme. `:baselineprofile` generates the Android startup profiles.
- Features one exchange lacks are gated by `VenueCapabilities`, never by checking which exchange it is.

## Local setup

Follow the prerequisites and setup steps in [README.md](README.md).

### Integration configuration

`./gradlew :androidApp:installDebug` builds one app with all four venues. Endpoints and builder addresses default to the deployed services and can be overridden with Gradle properties: `calovanWorkerUrl` (the Decibel worker), `calovanEdgeWorkerUrl`, `calovanRoomsUrl`, `calovanBuilderAddress`, `calovanHyperliquidBuilderAddress`, `calovanJupiterWorkerUrl`, `calovanJupiterRpcUrl`, `calovanJupiterReferralAccount`, `calovanPhoenixApiUrl`, `calovanPhoenixRpcUrl` and `calovanPhoenixBuilderAddress`. On iOS, the same settings are the `FLARE_*` values in `iosApp/Configuration/Config.xcconfig`. Hyperliquid offers Flare's builder fee only when `calovanHyperliquidBuilderAddress` (`CALOVAN_HYPERLIQUID_BUILDER_ADDRESS`) is set.

See the [swap module documentation](aptos-swap/README.md) for swap integration details.

### Developing with Local Kaptos Builds

For unpublished dependency work, publish FastKrypto and then Kaptos to Maven Local:

```sh
# In the FastKrypto repository
rustup run 1.92 ./gradlew -PenableSigning=false publishToMavenLocal

# In the Kaptos repository
./gradlew -PenableSigning=false publishToMavenLocal
```

Then build Flare with local dependency resolution enabled:

```sh
FLARE_MAVEN_LOCAL=true ./gradlew :decibel:jvmTest
```

Do not commit absolute paths or use checkout paths as Gradle dependencies.

## Change workflow

- Add focused tests for protocol JSON, fixed-point math, BCS payloads, authentication policy, or UI-state transitions as appropriate.
- Run the local gate below before opening a pull request. Key derivation and signing call FastKrypto natively, whose Android artifact has device ABIs only, so those tests run in the SDKs' `jvmTest` or the iOS tests, never Android host tests. Changes spanning the proxy contract must also pass the separate mainnet-only `decibel-worker` repository's checks.
- Explain any security-boundary change in the pull request and update [THREAT_MODEL.md](THREAT_MODEL.md) when an assumption changes.
- Keep unrelated formatting and generated changes out of the patch.
- [version.properties](version.properties) versions the app on both platforms: `CALOVAN_VERSION` sets Android `versionName` and iOS `MARKETING_VERSION`, and `CALOVAN_BUILD` sets Android `versionCode` and iOS `CURRENT_PROJECT_VERSION`.

Local gate, the same checks CI runs:

```sh
./gradlew :decimals:jvmTest :strategies:jvmTest :jev:jvmTest :solana-core:jvmTest \
  :aptos-transaction:jvmTest :aptos-swap:jvmTest :decibel:jvmTest :hyperliquid:jvmTest \
  :jupiter:jvmTest :phoenix:jvmTest \
  :sharedLogic:testAndroidHostTest :sharedUI:testAndroidHostTest \
  :venue-decibel:testAndroidHostTest :venue-hyperliquid:testAndroidHostTest \
  :venue-jupiter:testAndroidHostTest :venue-phoenix:testAndroidHostTest \
  :androidApp:lintDebug :androidApp:assembleDebug
```

On macOS, also run the iOS tests and build the app:

```sh
./gradlew :decimals:iosSimulatorArm64Test :strategies:iosSimulatorArm64Test \
  :jev:iosSimulatorArm64Test :solana-core:iosSimulatorArm64Test \
  :aptos-transaction:iosSimulatorArm64Test :aptos-swap:iosSimulatorArm64Test \
  :decibel:iosSimulatorArm64Test :hyperliquid:iosSimulatorArm64Test \
  :jupiter:iosSimulatorArm64Test :phoenix:iosSimulatorArm64Test \
  :sharedLogic:iosSimulatorArm64Test :venue-decibel:iosSimulatorArm64Test \
  :venue-hyperliquid:iosSimulatorArm64Test :venue-jupiter:iosSimulatorArm64Test \
  :venue-phoenix:iosSimulatorArm64Test :ios-shared:compileKotlinIosSimulatorArm64
xcodebuild -project iosApp/iosApp.xcodeproj -scheme Flare -configuration Debug \
  -sdk iphonesimulator CODE_SIGNING_ALLOWED=NO build
```

## Android releases

Release with [Release Android](.github/workflows/release-android.yml). One APK, `com.calovan.app`, carries every venue.

1. Merge the verified change to `main`, tag that commit `vX.Y.Z` to match `CALOVAN_VERSION`, and push the tag. `CALOVAN_BUILD` must be a decimal integer from 1 to 2100000000 without leading zeros.
2. Approve the run in the `android-release` environment. Its variables set the release's network configuration: `CALOVAN_DECIBEL_WORKER_URL` (the mainnet HTTPS Worker) and `CALOVAN_BUILDER_ADDRESS` are required, `CALOVAN_HYPERLIQUID_BUILDER_ADDRESS` and `CALOVAN_JUPITER_WORKER_URL` optional. The workflow checks them before building.
3. The workflow tests the shared code and every venue, signs and verifies the APK, and publishes `calovan-X.Y.Z-buildN.apk` with the stable `calovan-android.apk` alias and SHA-256 checksums.

Keep the package ID and signing key unchanged so installed apps update in place, and record the build number and source commit in the release notes. The earlier per-exchange apps (`xyz.mcxross.flare.decibel`, `xyz.mcxross.flare.hyperliquid`) have their own package IDs, so the unified app installs alongside them rather than replacing them.

## Protocol changes

Treat the [Decibel full documentation](https://docs.decibel.trade/llms-full.txt) and published Move entry functions as the source of truth. Capture new response shapes as JSON fixtures and new transaction calls as golden ABI/BCS tests. Large Aptos integers and IDs must remain strings or explicit integer wrappers.

## Security reports

Do not open public issues for vulnerabilities involving key material, authorization, Worker credentials, sponsorship, replay, or transaction integrity.
