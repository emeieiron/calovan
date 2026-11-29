package xyz.mcxross.flare

import xyz.mcxross.flare.venue.BuilderFeeConfig
import xyz.mcxross.flare.venue.FeePolicy
import xyz.mcxross.flare.venue.Network
import xyz.mcxross.flare.venue.StakeUnit
import xyz.mcxross.flare.venue.VaultMinimums
import xyz.mcxross.flare.venue.VaultPolicy
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.VenueChain
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.VenueExplorer
import xyz.mcxross.flare.venue.VenueSetup

/** A venue for ViewModel tests: every feature on unless [capabilities] says otherwise. */
fun testVenue(
  capabilities: VenueCapabilities = VenueCapabilities.All,
  setup: VenueSetup = VenueSetup(),
  feePolicy: FeePolicy = FeePolicy.SponsoredWithFallback,
  builderFee: BuilderFeeConfig? =
    BuilderFeeConfig(
      address = "0xb0b",
      defaultBps = 5,
      maxBps = 10,
      separateSpotApproval = true,
      offeredInSetup = true,
    ),
) =
  VenueDescriptor(
    id = "test",
    displayName = "Test",
    network = Network.MAINNET,
    chain = VenueChain("Aptos", "APT", 8),
    capabilities = capabilities,
    explorer = VenueExplorer("Test Explorer", "https://explorer.test/${VenueExplorer.REFERENCE}"),
    feePolicy = feePolicy,
    proxyUrl = "https://proxy.test",
    builderFee = builderFee,
    rewardPointsName = "Amps",
    referralGate = "Trade to unlock your code.",
    vaults =
      VaultPolicy(
        stakeUnit = StakeUnit.SHARES,
        minimums = VaultMinimums(deposit = 10.0, redemptionShares = 5.0, vaults = "DLP vaults"),
      ),
    setup = setup,
  )

/** A venue with none of the exchange-specific features. */
val BareCapabilities =
  VenueCapabilities(
    spot = false,
    twap = false,
    subaccounts = false,
    inAppDeposit = false,
  )
