package xyz.mcxross.flare.venue.phoenix

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import xyz.mcxross.flare.feature.referrals.ReferralEligibility
import xyz.mcxross.flare.feature.referrals.ReferralIntentStore
import xyz.mcxross.flare.phoenix.PhoenixClient
import xyz.mcxross.flare.phoenix.PhoenixConfig
import xyz.mcxross.flare.security.ForegroundWalletVault
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.solana.SolanaProgramIds
import xyz.mcxross.flare.solana.SolanaTransactionExecutor
import xyz.mcxross.flare.store.AccountProfile
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.strategies.StrategyMarketKey
import xyz.mcxross.flare.testing.MemoryMarketCacheDao
import xyz.mcxross.flare.testing.MemoryPreferences
import xyz.mcxross.flare.testing.MemoryWalletVault
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.ChartTimeframe
import xyz.mcxross.flare.venue.model.MarketKind

class PhoenixRepositoriesTest {
  private val exchangeJson =
    """
    {
      "exchange": {
        "programId": "PERP7g3sX1g24Q41P1v256u197xX63827Y3G77t8a9x",
        "globalConfig": "11111111111111111111111111111111",
        "canonicalMint": "${SolanaProgramIds.USDC_MINT}",
        "usdcMint": "${SolanaProgramIds.USDC_MINT}",
        "globalVault": "11111111111111111111111111111111",
        "perpAssetMap": "11111111111111111111111111111111",
        "withdrawQueue": "11111111111111111111111111111111",
        "gated": true,
        "currentAuthorities": {
          "rootAuthority": "11111111111111111111111111111111"
        }
      },
      "markets": [
        {
          "assetId": 1,
          "symbol": "SOL-PERP",
          "displayName": "SOL",
          "marketPubkey": "11111111111111111111111111111111",
          "splinePubkey": "11111111111111111111111111111111",
          "tickSize": 100,
          "baseLotsDecimals": 3,
          "leverageTiers": [{ "maxLeverage": 50.0, "maxSizeBaseLots": 1000000 }],
          "isolatedOnly": false,
          "metadata": { "assetClass": "crypto" }
        },
        {
          "assetId": 2,
          "symbol": "NVDA-PERP",
          "displayName": "NVDA",
          "marketPubkey": "11111111111111111111111111111111",
          "splinePubkey": "11111111111111111111111111111111",
          "tickSize": 100,
          "baseLotsDecimals": 2,
          "leverageTiers": [{ "maxLeverage": 20.0, "maxSizeBaseLots": 500000 }],
          "isolatedOnly": true,
          "metadata": { "assetClass": "equities" }
        },
        {
          "assetId": 3,
          "symbol": "XAU-PERP",
          "displayName": "XAU",
          "marketPubkey": "11111111111111111111111111111111",
          "splinePubkey": "11111111111111111111111111111111",
          "tickSize": 1000,
          "baseLotsDecimals": 3,
          "leverageTiers": [{ "maxLeverage": 40.0, "maxSizeBaseLots": 500000 }],
          "isolatedOnly": false,
          "metadata": { "assetClass": "commodities" }
        }
      ]
    }
    """
      .trimIndent()

  private val statsJson =
    """
    {
      "markets": [
        {
          "symbol": "SOL-PERP",
          "mark_price": 182.5,
          "oracle_price": 182.4,
          "prev_day_mark_price": 175.0,
          "day_volume_usd": 42000000.0,
          "open_interest": 18000000.0,
          "current_funding_rate": 0.00015
        },
        {
          "symbol": "NVDA-PERP",
          "mark_price": 135.2,
          "oracle_price": 135.1,
          "prev_day_mark_price": 130.0,
          "day_volume_usd": 15000000.0,
          "open_interest": 6000000.0,
          "current_funding_rate": 0.00005
        },
        {
          "symbol": "XAU-PERP",
          "mark_price": 2650.0,
          "oracle_price": 2649.5,
          "prev_day_mark_price": 2640.0,
          "day_volume_usd": 9000000.0,
          "open_interest": 4000000.0,
          "current_funding_rate": 0.00002
        }
      ]
    }
    """
      .trimIndent()

  private class MemoryReferralIntentStore : ReferralIntentStore {
    private val map = mutableMapOf<String, String>()

    override suspend fun code(owner: String): String? = map[owner.lowercase()]

    override suspend fun save(owner: String, code: String?) {
      if (code == null) map.remove(owner.lowercase()) else map[owner.lowercase()] = code
    }
  }

  @Test
  fun refreshesMarketsChartsOrderbookTradesAndStrategyFeed() = runTest {
    val candleTimeMs = kotlin.time.Clock.System.now().toEpochMilliseconds() - 60_000L
    val engine = MockEngine { request ->
      val path = request.url.encodedPath
      val body =
        when (path) {
          "/v1/exchange/snapshot" -> exchangeJson
          "/v1/markets/stats/latest" -> statsJson
          "/v1/candles_v2/SOL-PERP" ->
            """
            {
              "symbol": "SOL-PERP",
              "timeframe": "15m",
              "bars": [
                {"time": $candleTimeMs, "open": 180.0, "high": 184.0, "low": 179.5, "close": 182.5, "volume": 1200.0}
              ]
            }
            """
              .trimIndent()
          "/v1/view/orderbook/SOL-PERP" ->
            """{"symbol":"SOL-PERP","bids":[[182.4,12.5],[182.3,20.0]],"asks":[[182.6,8.0],[182.7,15.0]]}"""
          "/v1/trades/SOL-PERP/fills" ->
            """{"data":[{"marketSymbol":"SOL-PERP","baseQty":"5.0","quoteQty":"912.5","price":"182.5","timestamp":"2026-12-04T18:49:49Z"}]}"""
          else -> "{}"
        }
      respond(
        content = body,
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
      )
    }

    val client = PhoenixClient(PhoenixConfig(), HttpClient(engine))
    val exchangeStore = PhoenixExchangeStore(client)
    val prefs = AppPreferences(MemoryPreferences())
    val cache = MemoryMarketCacheDao()

    val marketsRepo = PhoenixMarketsRepository(client, exchangeStore, prefs, cache)
    marketsRepo.refresh()

    val quotes = marketsRepo.catalog.value.quotes
    assertEquals(3, quotes.size)
    val sol = assertNotNull(quotes.firstOrNull { it.market.id == "SOL-PERP" })
    assertEquals("crypto", sol.market.category)
    assertEquals(182.5, sol.markPrice, 1e-4)
    val nvda = assertNotNull(quotes.firstOrNull { it.market.id == "NVDA-PERP" })
    assertEquals("equity", nvda.market.category)
    val xau = assertNotNull(quotes.firstOrNull { it.market.id == "XAU-PERP" })
    assertEquals("commodity", xau.market.category)

    val chartRepo = PhoenixChartRepository(client, cache)
    val chartSnapshot = chartRepo.candles("SOL-PERP", ChartTimeframe.FIFTEEN_MINUTES)
    assertEquals(1, chartSnapshot.candles.size)
    assertEquals(182.5, chartSnapshot.candles.single().close, 1e-6)

    val detailsRepo = PhoenixMarketDetailsRepository(client, exchangeStore)
    detailsRepo.refresh("SOL-PERP")
    val details = detailsRepo.details.value
    assertEquals("182.4", details.orderBook?.bestBid)
    assertEquals("182.6", details.orderBook?.bestAsk)
    assertEquals(1, details.recentTrades.size)
    assertTrue(details.recentTrades.single().isBuy)
    assertEquals(182.5, details.recentTrades.single().price, 1e-6)
    assertTrue(details.recentTrades.single().timeMs > 1_700_000_000_000L)

    val strategyFeed = PhoenixStrategyMarketFeed(client, exchangeStore, PhoenixVenue().descriptor)
    val strategySnapshot =
      strategyFeed.snapshot(
        StrategyMarketKey(
          venueId = "phoenix",
          network = "mainnet",
          marketId = "SOL-PERP",
          timeframeMs = ChartTimeframe.FIFTEEN_MINUTES.durationMs,
        ),
      )
    assertEquals(1, strategySnapshot.candles.size)
    assertEquals("182.4", strategySnapshot.book?.bids?.firstOrNull()?.price)
  }

  @Test
  fun accountHandlesUnregisteredWalletAndMapsPopulatedSnapshotAndBuilderFee() = runTest {
    val owner = SolanaProgramIds.USDC_MINT
    var registered = false

    val engine = MockEngine { request ->
      val path = request.url.encodedPath
      when {
        path == "/v1/exchange/snapshot" ->
          respond(
            exchangeJson,
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        path == "/v1/markets/stats/latest" ->
          respond(
            statsJson,
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        path.startsWith("/v1/trader/state/") && !registered ->
          respond(
            """{"error":"not found"}""",
            HttpStatusCode.NotFound,
            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        path.startsWith("/v1/trader/state/") && registered ->
          respond(
            """
            {
              "authority": "$owner",
              "traderPdaIndex": 0,
              "slot": 123,
              "snapshot": {
                "version": 1,
                "capabilities": { "flags": 1, "state": "active" },
                "subaccounts": [
                  {
                    "subaccountIndex": 0,
                    "collateral": "1000000000",
                    "spotCollaterals": [
                      { "assetIndex": 1, "symbol": "SOL", "balance": "1000000000", "decimals": 9 }
                    ],
                    "margin": {
                      "portfolioValue": { "value": 1182.5, "ui": "1182.50" },
                      "unrealizedPnl": { "value": 12.5, "ui": "12.50" },
                      "initialMargin": { "value": 100.0, "ui": "100.00" },
                      "maintenanceMargin": { "value": 50.0, "ui": "50.00" },
                      "withdrawableQuoteCollateral": { "value": 900.0, "ui": "900.00" }
                    },
                    "positions": [
                      {
                        "symbol": "SOL-PERP",
                        "basePositionLots": "5000",
                        "basePositionUnits": "5",
                        "entryPriceTicks": "18000",
                        "entryPriceUsd": "180.00"
                      }
                    ],
                    "orders": []
                  }
                ]
              }
            }
            """
              .trimIndent(),
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        path.endsWith("/trades-history") ->
          respond(
            """{"data":[]}""",
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        path.endsWith("/funding-history") ->
          respond(
            """{"events":[]}""",
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        path.endsWith("/orders") ->
          respond(
            """{"data":[]}""",
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        path.startsWith("/v1/invite/check/") ->
          respond(
            """{"whitelisted":$registered,"invite_code_used":${if (registered) "\"FLARE1\"" else "null"}}""",
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        else ->
          respond(
            """{"jsonrpc":"2.0","id":1,"result":{"context":{"slot":1},"value":null}}""",
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
      }
    }

    val client = PhoenixClient(PhoenixConfig(), HttpClient(engine))
    val exchangeStore = PhoenixExchangeStore(client)
    val prefs = AppPreferences(MemoryPreferences())
    prefs.registerProfile(AccountProfile(id = "owner_$owner", ownerAddress = owner))
    val wallets =
      PhoenixWalletRepository(VenueWalletVault(ForegroundWalletVault(MemoryWalletVault())), prefs)
    val executor = SolanaTransactionExecutor(client.rpc)
    val referrals = PhoenixReferrals(client, exchangeStore, wallets, MemoryReferralIntentStore())
    val accounts =
      PhoenixAccountRepository(client, exchangeStore, wallets, prefs, executor, referrals)

    // Unregistered trader 404 yields empty overview without failing
    accounts.refresh()
    assertEquals(0.0, accounts.snapshot.value.overview?.equity ?: 0.0, 1e-6)
    assertTrue(accounts.snapshot.value.positions.isEmpty())

    // Populated trader displays total multi-collateral equity + SOL secondary collateral
    registered = true
    accounts.refresh()
    val state = accounts.snapshot.value
    val overview = assertNotNull(state.overview)
    assertEquals(1182.5, overview.equity, 1e-4)
    assertEquals(900.0, overview.withdrawable, 1e-4)
    assertEquals(1, overview.secondaryCollateral.size)
    assertEquals("SOL", overview.secondaryCollateral.single().name)
    assertEquals(182.5, overview.secondaryCollateral.single().valueUsd, 1e-3)
    assertEquals(1, state.positions.size)

    // Flight builder fee approval/revocation updates preferences
    val prompt = VaultPrompt("Phoenix", "Confirm")
    val approved =
      accounts.approveBuilderFee(
        builderAddress = SolanaProgramIds.USDC_MINT,
        feeBps = 5u,
        prompt = prompt,
        product = MarketKind.PERP,
      )
    assertIs<ActionState.Committed>(approved)
    assertTrue(prefs.values.first().builderApproved)

    val revoked =
      accounts.revokeBuilderFee(
        builderAddress = SolanaProgramIds.USDC_MINT,
        prompt = prompt,
        product = MarketKind.PERP,
      )
    assertIs<ActionState.Committed>(revoked)
    assertFalse(prefs.values.first().builderApproved)

    // Referral repository reports BOUND once whitelisted
    assertTrue(referrals.program().enabled)
    assertTrue(referrals.validate("FLARE2026"))
    assertFalse(referrals.validate("ab"))
    val status = referrals.status(owner)
    assertEquals(ReferralEligibility.BOUND, status.eligibility)
    assertEquals("FLARE1", status.code)
  }
}
