# Installation

[Back to Calovan](../README.md)

**Android:** one app (`com.calovan.app`) carries every venue. Download `calovan-android.apk` from the latest [release](https://github.com/emeieiron/calovan/releases) and open it on your phone; Android asks once to allow installs from your browser. Release builds run on mainnet and trade real funds.

Each release lists its build number and source commit. To verify a download, compare its SHA-256 with `SHA256SUMS` and check that the signing certificate matches the one in the release notes. Later releases are signed with the same key, so they install as updates and keep your wallet.

**Coming from Flare?** The earlier per-venue Flare apps use different package IDs, so Calovan installs alongside them. Wallet data does not transfer between apps: restore your wallet in Calovan from its recovery phrase.

**Fees on Decibel.** Deposit USDC on Aptos and keep a little APT for fees that sponsorship does not cover. Calovan shows network fees in one row before order confirmation. Sponsored fees fall back automatically to APT payment within the same confirmation. When this device holds the owner key, the owner wallet can pay directly; devices holding only a trading key use that key's APT. The fee row shows an estimate when available or a maximum when the order requires a preceding leverage change.

**iOS:** [build it yourself](../README.md#build) for now. App Store and Google Play listings will follow.
