package com.calovan.app

import com.calovan.app.venue.BuilderFeeConfig
import com.calovan.app.venue.FeePolicy
import com.calovan.app.venue.Network
import com.calovan.app.venue.StakeUnit
import com.calovan.app.venue.VaultMinimums
import com.calovan.app.venue.VaultPolicy
import com.calovan.app.venue.VenueCapabilities
import com.calovan.app.venue.VenueChain
import com.calovan.app.venue.VenueDescriptor
import com.calovan.app.venue.VenueExplorer
import com.calovan.app.venue.VenueSetup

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
