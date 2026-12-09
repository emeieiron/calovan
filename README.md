<h1 align="center">Calovan</h1>

<p align="center">One app for perps, spot and predictions, traded together.</p>

<p align="center">
  <a href="https://calovan.xyz">Website</a> · <a href="#download">Download</a> · <a href="#build">Build</a>
</p>

Calovan is a mobile trading app for Android and iOS. It brings several onchain
venues into one app behind a single wallet, and lets people open a live room on
any chart to trade it together.

## Solana Perps Hackathon week

Built during the hackathon week:

- **Phoenix and Jupiter.** Phoenix Perpetuals and Jupiter joined Decibel and
  Hyperliquid in the one app, on a shared Solana core (`solana-core`,
  `phoenix`, `venue-phoenix`, `jupiter`, `venue-jupiter`).
- **Live rooms.** Shared charts, drawings, positions and trade callouts with
  optional voice, joined by code or link, with Live Activities on iOS and Live
  Updates on Android.
- **Native iOS app.** A SwiftUI app on top of the shared Kotlin framework
  (`iosApp`).
- **Browser extension.** Calovan Live for Chrome joins live rooms from the
  desktop: [emeieiron/calovan-extension](https://github.com/emeieiron/calovan-extension).

## What it does

- **Every venue in one app.** Markets from Decibel (Aptos), Hyperliquid,
  Jupiter and Phoenix (Solana) are merged per asset, so one chart covers every
  venue an asset trades on. Switching venues is one tap on the trade screen.
- **Perps, spot and predictions.** Crypto, stocks and commodities perps, and
  prediction markets on crypto, sports, tech and more.
- **Live rooms.** Open a room on a chart and share it with a six-character code
  or link. Everyone sees the same chart, drawings, positions and trade callouts,
  with optional voice. Rooms stay on the Lock Screen through Live Activities on
  iOS and Live Updates on Android.
- **Fast trading.** Long-press a market to describe a trade and slide to
  confirm, or use market, limit and TWAP orders with leverage, take profit and
  stop loss.
- **Charts and alerts.** Candles with RSI and MACD, drawings and price alerts.
- **Portfolio.** Balances, P&L, positions, vaults and transfers across venues.
- **Strategies.** Signals, paper simulation and explicitly authorized auto
  trading. See the [strategy guide](docs/strategies.md).

### Calovan Live for Chrome

A companion browser extension (separate repository) joins the same live rooms
from the desktop: the chart, drawings and voice stay in sync with the phone.

## Wallet and security

- One recovery phrase, created on the device, opens every venue.
- Secrets stay in Android Keystore or the iOS Keychain, behind biometrics, and
  are excluded from backups.
- Orders sign with delegated trading keys that cannot withdraw funds.
- Browsing markets needs no wallet; trading and venue setup do.
- Decibel node and gas credentials stay on the server-side worker.

See [THREAT_MODEL.md](THREAT_MODEL.md) and the
[security reporting guidance](CONTRIBUTING.md#security-reports).

## Download

Android releases are published on this repository's
[Releases](https://github.com/emeieiron/calovan/releases) page, built and signed
by CI. Each release lists its build number, source commit and SHA-256
checksums. See the [installation guide](docs/installation.md).

Release builds run on mainnet and trade real funds.

For iOS, build from source.

## Build

Requires JDK 21+, Android SDK 37, and Xcode 26 for iOS.

### Android

```sh
./gradlew :androidApp:installDebug
```

This builds one app with every venue, pointed at the deployed services.
To use a local Decibel worker:

```sh
./gradlew :androidApp:installDebug \
  -PcalovanWorkerUrl=http://10.0.2.2:8787
```

`10.0.2.2` reaches the development host from the Android emulator.
Using a local worker does not switch Decibel to testnet.

### iOS

Open `iosApp/iosApp.xcodeproj` in Xcode and run the `Flare` scheme.

## Project layout

Built with Kotlin Multiplatform and Compose Multiplatform; the iOS app is
SwiftUI on top of the shared Kotlin framework.

- `androidApp`, `iosApp`: the platform apps.
- `sharedLogic`, `sharedUI`, `ios-shared`: shared state, data and UI.
- `venue-*`: one adapter per venue behind shared application interfaces.
- `decibel`, `hyperliquid`, `jupiter`, `phoenix`, `aptos-*`, `solana-core`:
  protocol SDKs, independent of the UI.
- `strategies`, `jev`: strategy signals and confluence.

Guidance for developers and coding agents:

- [Architecture](skills/flare-architecture/SKILL.md)
- [Design system](skills/flare-design-system/SKILL.md)
- [DESIGN.md](DESIGN.md) for interface decisions
- [CONTRIBUTING.md](CONTRIBUTING.md) for checks, release builds and
  configuration

## History

Calovan grew out of Flare, which shipped a separate Android app per venue
([emeieiron/flare](https://github.com/emeieiron/flare)). This repository
carries that history forward as one app with every venue, live rooms and
the Calovan name.

## License

See [LICENSE](LICENSE).
