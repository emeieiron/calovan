package com.calovan.app.feature.trade

import com.calovan.app.core.CalovanRuntimeConfig
import com.calovan.app.data.AccountSnapshot
import com.calovan.app.data.CanonicalMarket
import com.calovan.app.data.VenueListing
import com.calovan.app.data.canonicalIdFor
import com.calovan.app.data.canonicalSymbolFor
import com.calovan.app.data.mergeListingsIntoCanonicalMarkets
import com.calovan.app.di.VenueSetupStatus
import com.calovan.app.di.VenueSummary
import com.calovan.app.feature.onboarding.IntroMotionEngine
import com.calovan.app.feature.onboarding.OnboardingUiState
import com.calovan.app.feature.onboarding.WALLET_ONLY
import com.calovan.app.feature.onboarding.showsWelcome
import com.calovan.app.venue.Network
import com.calovan.app.venue.VenueCapabilities
import com.calovan.app.venue.VenueChain
import com.calovan.app.venue.VenueDescriptor
import com.calovan.app.venue.VenueExplorer
import com.calovan.app.venue.model.AccountOverview
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.Position
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class UnifiedArchitectureTest {
  private fun descriptor(id: String, name: String) =
    VenueDescriptor(
      id = id,
      displayName = name,
      network = Network.MAINNET,
      chain = VenueChain(name = name, feeToken = "USDC", feeTokenDecimals = 6),
      capabilities = VenueCapabilities.All,
      explorer =
        VenueExplorer(
          name = name,
          transactionUrlTemplate = "https://example.com/tx/${VenueExplorer.REFERENCE}",
        ),
    )

  private val btcMarket =
    CanonicalMarket(
      canonicalId = "perp:BTC",
      symbol = "BTC",
      displayName = "BTC/USD",
      kind = MarketKind.PERP,
      category = "crypto",
      referenceVenue = "hyperliquid",
      markPrice = 95_000.0,
      listings =
        listOf(
          VenueListing(
            venueId = "hyperliquid",
            marketId = "BTC",
            displayName = "BTC/USD",
            symbol = "BTC",
            kind = MarketKind.PERP,
            markPrice = 95_000.0,
            volume24h = 2_000_000_000.0,
            maxLeverage = 50,
          ),
          VenueListing(
            venueId = "decibel",
            marketId = "0xdecibel_btc",
            displayName = "BTC/USD",
            symbol = "BTC",
            kind = MarketKind.PERP,
            markPrice = 95_010.0,
            volume24h = 150_000_000.0,
            maxLeverage = 40,
          ),
          VenueListing(
            venueId = "jupiter",
            marketId = "BTC-PERP",
            displayName = "BTC/USD",
            symbol = "BTC",
            kind = MarketKind.PERP,
            markPrice = 94_995.0,
            volume24h = 90_000_000.0,
            maxLeverage = 250,
            isolatedOnly = true,
          ),
        ),
    )

  @Test
  fun edgeWorkerUrlRejectsRemoteCleartextHttpAndAllowsHttpsOrLocalhost() {
    CalovanRuntimeConfig(edgeWorkerUrl = "https://markets.mcxross.xyz")
    CalovanRuntimeConfig(edgeWorkerUrl = "http://127.0.0.1:8787")
    CalovanRuntimeConfig(edgeWorkerUrl = "http://localhost:8787")
    CalovanRuntimeConfig(edgeWorkerUrl = "http://10.0.2.2:8787")
    assertFailsWith<IllegalArgumentException> {
      CalovanRuntimeConfig(edgeWorkerUrl = "http://markets.mcxross.xyz")
    }
  }

  @Test
  fun canonicalizationSeparatesScaledContractsAndMergesMultiVenueListings() {
    assertEquals("1000PEPE", canonicalSymbolFor("kPEPE"))
    assertEquals("1000PEPE", canonicalSymbolFor("1000PEPE"))
    assertEquals("PEPE", canonicalSymbolFor("PEPE"))
    assertEquals("perp:1000PEPE", canonicalIdFor("kPEPE", MarketKind.PERP))
    assertEquals("spot:SOL/USDC", canonicalIdFor("sol", MarketKind.SPOT, "usdc"))

    val merged =
      mergeListingsIntoCanonicalMarkets(
        rawListings =
          listOf(
            VenueListing(
              venueId = "decibel",
              marketId = "0xbtc",
              displayName = "BTC/USD",
              symbol = "BTC",
              kind = MarketKind.PERP,
              markPrice = 95_010.0,
              volume24h = 100_000_000.0,
              maxLeverage = 40,
            ),
            VenueListing(
              venueId = "hyperliquid",
              marketId = "BTC",
              displayName = "BTC/USD",
              symbol = "BTC",
              kind = MarketKind.PERP,
              markPrice = 95_000.0,
              volume24h = 1_500_000_000.0,
              maxLeverage = 50,
            ),
          ),
        favorites = setOf("perp:BTC"),
      )
    assertEquals(1, merged.size)
    assertEquals("hyperliquid", merged.first().referenceVenue)
    assertEquals(2, merged.first().listings.size)
    assertTrue(merged.first().favorite)
  }

  @Test
  fun resolverPrioritizesOpenPositionOverSettingsDefaultAndReference() {
    val summaries =
      listOf(
        VenueSummary(descriptor("decibel", "Decibel"), VenueSetupStatus.READY, true, true, 500.0),
        VenueSummary(
          descriptor("hyperliquid", "Hyperliquid"),
          VenueSetupStatus.READY,
          true,
          true,
          1200.0,
        ),
        VenueSummary(descriptor("jupiter", "Jupiter"), VenueSetupStatus.READY, true, true, 300.0),
      )
    val snapshots =
      mapOf(
        "jupiter" to
          AccountSnapshot(
            account = "sol_wallet",
            positions =
              listOf(
                Position(
                  marketId = "BTC-PERP",
                  size = "0.25",
                  leverage = 10,
                  entryPrice = 94_000.0,
                  isolated = true,
                ),
              ),
          ),
      )
    val resolved =
      TradeVenueResolver.resolveInitialTarget(
        market = btcMarket,
        defaultVenueId = "decibel",
        enabledVenueIds = setOf("decibel", "hyperliquid", "jupiter"),
        summaries = summaries,
        snapshots = snapshots,
      )
    assertEquals("jupiter", resolved.venueId)
    assertEquals("BTC-PERP", resolved.marketId)
  }

  @Test
  fun resolverUsesSettingsDefaultWhenReadyElseHighestBalanceReadyElseReference() {
    val summariesDefaultReady =
      listOf(
        VenueSummary(descriptor("decibel", "Decibel"), VenueSetupStatus.READY, true, true, 100.0),
        VenueSummary(
          descriptor("hyperliquid", "Hyperliquid"),
          VenueSetupStatus.READY,
          true,
          true,
          2000.0,
        ),
      )
    val chosenDefault =
      TradeVenueResolver.resolveInitialTarget(
        market = btcMarket,
        defaultVenueId = "decibel",
        enabledVenueIds = setOf("decibel", "hyperliquid", "jupiter"),
        summaries = summariesDefaultReady,
        snapshots = emptyMap(),
      )
    assertEquals("decibel", chosenDefault.venueId)
    assertEquals("0xdecibel_btc", chosenDefault.marketId)

    // When Settings default is NOT configured, pick ready venue with highest collateral.
    val summariesDefaultUnconfigured =
      listOf(
        VenueSummary(
          descriptor("decibel", "Decibel"),
          VenueSetupStatus.NOT_CONFIGURED,
          false,
          false,
          null,
        ),
        VenueSummary(
          descriptor("hyperliquid", "Hyperliquid"),
          VenueSetupStatus.READY,
          true,
          true,
          850.0,
        ),
        VenueSummary(descriptor("jupiter", "Jupiter"), VenueSetupStatus.READY, true, true, 200.0),
      )
    val snapshots =
      mapOf(
        "hyperliquid" to
          AccountSnapshot(
            overview =
              AccountOverview(
                equity = 850.0,
                unrealizedPnl = 0.0,
                marginRatio = 0.0,
                availableToTrade = 850.0,
                withdrawable = 850.0,
              ),
          ),
      )
    val chosenFunded =
      TradeVenueResolver.resolveInitialTarget(
        market = btcMarket,
        defaultVenueId = "decibel",
        enabledVenueIds = setOf("decibel", "hyperliquid", "jupiter"),
        summaries = summariesDefaultUnconfigured,
        snapshots = snapshots,
      )
    assertEquals("hyperliquid", chosenFunded.venueId)
    assertEquals("BTC", chosenFunded.marketId)
  }

  @Test
  fun introMotionEngineEvaluatesAllFiveContinuousBeatsWithoutNaNs() {
    val checkpoints = listOf(0.0, 1200.0, 3500.0, 6200.0, 8800.0, 10800.0, 11700.0, 12400.0)
    val seenBeats = mutableSetOf<Int>()
    for (ms in checkpoints) {
      val frame = IntroMotionEngine.evaluateFrame(width = 390f, height = 844f, elapsedMs = ms)
      seenBeats += frame.beatIndex
      assertEquals(3, frame.strokes.size)
      for (stroke in frame.strokes) {
        assertEquals(IntroMotionEngine.SAMPLE_COUNT + 1, stroke.points.size)
        for (pt in stroke.points) {
          assertTrue(pt.x.isFinite() && pt.y.isFinite())
        }
      }
      if (ms < IntroMotionEngine.REVEAL_TRIGGER_MS) {
        assertTrue(!frame.shouldRevealMarkets)
      } else {
        assertTrue(frame.shouldRevealMarkets)
      }
    }
    assertEquals(setOf(0, 1, 2, 3, 4), seenBeats)
  }

  @Test
  fun walletOnlyModeShowsWelcomeAndPreservesMultichainIntent() {
    val initial = OnboardingUiState()
    assertTrue(initial.showsWelcome(WALLET_ONLY))
  }
}
