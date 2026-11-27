package xyz.mcxross.flare.venue.jupiter

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import xyz.mcxross.flare.jupiter.JupiterClient
import xyz.mcxross.flare.jupiter.JupiterConfig
import xyz.mcxross.flare.jupiter.solana.SolanaProgramIds
import xyz.mcxross.flare.security.ForegroundWalletVault
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.security.WalletSecretSlot
import xyz.mcxross.flare.security.WalletVault
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.CandleEntity
import xyz.mcxross.flare.store.MarketCacheDao
import xyz.mcxross.flare.store.MarketEntity
import xyz.mcxross.flare.venue.model.MarketKind

class JupiterMarketsAndAccountTest {
  @Test
  fun refreshesJupiterJlpGumPerpsAndSpotCatalogIntoRoomCache() = runTest {
    val engine = MockEngine { request ->
      val path = request.url.encodedPath
      val mint = request.url.parameters["mint"]
      val json =
        when {
          path == "/perps/v1/pool-info" ->
            """{"longAvailableLiquidity":"5000000","shortAvailableLiquidity":"4000000","openInterestLong":"30000000","openInterestShort":"15000000"}"""
          path == "/perps/v1/market-stats" && mint == SolanaProgramIds.SOL_MINT ->
            """{"price":"195.40","priceChange24H":"4.20","volume":"125000000"}"""
          path == "/perps/v1/market-stats" ->
            """{"price":"3200.0","priceChange24H":"1.50","volume":"50000000"}"""
          path == "/gum/v1/perps/markets" ->
            """{"markets":[
              {"symbol":"ZEC","pubkey":"9pWk9ibcH33PWj9wg7qC1hqVkJnMtSwMwcA3SXfvzEav","markPrice":"743.70","priceChangePercent24h":"7.75","volume24hUsd":"1340352.9","openInterestUsd":"243280.2","fundingRateBps1h":"0.125","maxLeverage":50,"stepSize":"0.001","tickSize":"0.01"},
              {"symbol":"HYPE","pubkey":"3f4iReP7hpp7jCgcCVxTritLLTqvNJm9y4FSLXsaaXpk","markPrice":"64.59","priceChangePercent24h":"7.39","volume24hUsd":"583904.0","openInterestUsd":"385201.4","fundingRateBps1h":"0.05","maxLeverage":25,"stepSize":"0.01","tickSize":"0.001"},
              {"symbol":"JUP","pubkey":"85AmsZmsou6iW88qDgvpSxi3xbxjZTWuG9CFKF2yMxVH","markPrice":"0.2459","priceChangePercent24h":"5.43","volume24hUsd":"242772.5","openInterestUsd":"172902.6","maxLeverage":20,"stepSize":"0.1","tickSize":"0.00001"},
              {"symbol":"SKHYNIX","pubkey":"BoLrFCftBY1BjtKKs7x8v1XBdRL9tNDfZ6Y6ybAJWitJ","markPrice":"826.80","priceChangePercent24h":"7.09","volume24hUsd":"213886.3","openInterestUsd":"39827.0","maxLeverage":20,"stepSize":"0.01","tickSize":"0.01"},
              {"symbol":"SNDK","pubkey":"FfYhvEvZnrrBjdUR364myneT28Cyc8gCC6CFM1sWrGG3","markPrice":"84.22","priceChangePercent24h":"11.72","volume24hUsd":"199627.2","openInterestUsd":"757.8","maxLeverage":20,"stepSize":"0.01","tickSize":"0.01"},
              {"symbol":"ANT","pubkey":"bVNiUqUux4JvdXqwSsJrcf6ynitpa2aJgG4G796zwCV","markPrice":"89.90","priceChangePercent24h":"7.42","volume24hUsd":"166920.3","openInterestUsd":"18894.3","maxLeverage":20,"stepSize":"0.01","tickSize":"0.01"},
              {"symbol":"NEAR","pubkey":"BWPFGu67UPxh3vtD753iwerEzQsTb1mY9R5949SkwibW","markPrice":"3.02","priceChangePercent24h":"-0.30","volume24hUsd":"133802.6","openInterestUsd":"23245.2","maxLeverage":50,"stepSize":"0.1","tickSize":"0.001"},
              {"symbol":"SPCX","pubkey":"6YMTk5fL9UtGaKRBbUY2mwGUm9ntzkFPy6FpLUBiYeyQ","markPrice":"131.92","priceChangePercent24h":"2.01","volume24hUsd":"88546.5","openInterestUsd":"128803.7","maxLeverage":20,"stepSize":"0.01","tickSize":"0.01"},
              {"symbol":"BNB","pubkey":"5e6CPzSSc7xHY8vSonZtBSEoxG3sjKEzYoKnzWqDWgHC","markPrice":"553.70","priceChangePercent24h":"0.98","volume24hUsd":"53918.8","openInterestUsd":"5403.8","maxLeverage":50,"stepSize":"0.01","tickSize":"0.01"},
              {"symbol":"SOL","pubkey":"AWkJhPoG84NHfcvHekoE1CFpj2yo4HdRBxAKePEugn5t","markPrice":"72.06","priceChangePercent24h":"1.92","volume24hUsd":"219600.9","openInterestUsd":"18727.0","maxLeverage":50,"stepSize":"0.01","tickSize":"0.001"}
            ]}"""
          path == "/price/v3" ->
            """{"${SolanaProgramIds.SOL_MINT}":{"usdPrice":195.40,"priceChange24h":4.20},"${JupiterMarketRegistry.JUP_MINT}":{"usdPrice":1.15,"priceChange24h":6.10}}"""
          else -> "{}"
        }
      respond(
        content = json,
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
      )
    }

    val client = JupiterClient(JupiterConfig.withWorker(), HttpClient(engine))
    val dao = FakeMarketCacheDao()
    val repo = JupiterMarketsRepository(client, AppPreferences(FakeDataStore()), dao)

    repo.refresh()

    val quotes = repo.catalog.value.quotes
    val perpQuotes = quotes.filter { it.market.kind == MarketKind.PERP }
    val spotQuotes = quotes.filter { it.market.kind == MarketKind.SPOT }
    assertEquals(12, perpQuotes.size)
    assertEquals(8, spotQuotes.size)
    assertEquals(20, quotes.size)

    val solPerp = perpQuotes.firstOrNull { it.market.id == "SOL-PERP" }
    assertNotNull(solPerp)
    assertEquals(250, solPerp.market.maxLeverage)
    assertEquals(195.40, solPerp.markPrice, 1e-4)

    val zecPerp = perpQuotes.firstOrNull { it.market.id == "ZEC-PERP" }
    assertNotNull(zecPerp)
    assertEquals("crypto", zecPerp.market.category)
    assertEquals(50, zecPerp.market.maxLeverage)
    assertEquals(743.70, zecPerp.markPrice, 1e-4)
    assertEquals(0.125, zecPerp.fundingRateBps ?: 0.0, 1e-4)

    val antPerp = perpQuotes.firstOrNull { it.market.id == "ANT-PERP" }
    assertNotNull(antPerp)
    assertEquals("equity", antPerp.market.category)

    val spcxPerp = perpQuotes.firstOrNull { it.market.id == "SPCX-PERP" }
    assertNotNull(spcxPerp)
    assertEquals("equity", spcxPerp.market.category)

    val jupSpot = spotQuotes.firstOrNull { it.market.id == "JUP/USDC" }
    assertNotNull(jupSpot)
    assertEquals("JUP", jupSpot.market.symbol)
    assertEquals(1.15, jupSpot.markPrice, 1e-4)

    val btcSpot = spotQuotes.firstOrNull { it.market.id == "BTC/USDC" }
    assertNotNull(btcSpot)
    assertEquals("BTC", btcSpot.market.symbol)

    val wifSpot = spotQuotes.firstOrNull { it.market.id == "WIF/USDC" }
    assertNotNull(wifSpot)
    assertEquals("WIF", wifSpot.market.symbol)

    val bonkSpot = spotQuotes.firstOrNull { it.market.id == "BONK/USDC" }
    assertNotNull(bonkSpot)
    assertEquals("BONK", bonkSpot.market.symbol)
  }

  @Test
  fun mapsGumOrderbookAndScalesJlpMicroUsdPositionsAndOrders() = runTest {
    val owner = "11111111111111111111111111111111"
    val engine = MockEngine { request ->
      val method = request.method.value
      val path = request.url.encodedPath
      val json =
        when {
          path == "/gum/v1/perps/markets/ZEC/orderbook" ->
            """{"symbol":"ZEC","bids":[["745.23","0.067"],["745.21","0.134"]],"asks":[["745.27","0.02"],["745.40","5.366"]]}"""
          method == "POST" && path == "/rpc/v1" ->
            """{"jsonrpc":"2.0","id":1,"result":{"context":{"slot":1},"value":1000000000}}"""
          path == "/perps/v1/positions" ->
            """{"count":1,"dataList":[{
              "asset":"SOL",
              "assetMint":"${SolanaProgramIds.SOL_MINT}",
              "collateralToken":"USDC",
              "collateralMint":"${SolanaProgramIds.USDC_MINT}",
              "positionPubkey":"pos1",
              "side":"long",
              "leverage":"10.0",
              "sizeUsd":"500000000",
              "sizeTokenAmount":"5000000000",
              "collateralUsd":"50000000",
              "entryPriceUsd":"100000000",
              "markPriceUsd":"105000000",
              "liquidationPriceUsd":"91000000",
              "pnlAfterFeesUsd":"25000000",
              "tpslRequests":[{
                "positionRequestPubkey":"tpReq1",
                "requestType":"tp",
                "desiredMint":"${SolanaProgramIds.USDC_MINT}",
                "desiredToken":"USDC",
                "collateralUsdDelta":"0",
                "entirePosition":true,
                "sizeUsd":"500000000",
                "sizePercentage":"100",
                "triggerPriceUsd":"130000000",
                "openTime":"1795700000"
              }]
            }]}"""
          path == "/perps/v1/orders/limit" ->
            """{"count":1,"dataList":[{
              "positionRequestPubkey":"limReq1",
              "positionPubkey":"pos1",
              "marketMint":"${SolanaProgramIds.SOL_MINT}",
              "collateralMint":"${SolanaProgramIds.USDC_MINT}",
              "inputMint":"${SolanaProgramIds.USDC_MINT}",
              "side":"long",
              "sizeUsdDelta":"200000000",
              "collateralUsd":"20000000",
              "triggerPrice":"80000000",
              "executed":false,
              "openTime":"1795700005"
            }]}"""
          path == "/gum/v1/perps/accounts/$owner" ->
            """{"account":"$owner","address":"$owner","exists":true,"subaccounts":[{
              "subaccountId":0,
              "freeBalanceUsd":"120.50",
              "accountValueUsd":"130.50",
              "availableToTradeUsd":"110.50",
              "positions":[{
                "symbol":"ZEC",
                "side":"long",
                "size":"0.200",
                "avgEntryPrice":"740.00",
                "markPrice":"745.00",
                "margin":"10.00",
                "isolated":false,
                "liquidationPrice":"680.00",
                "selectedLeverage":15,
                "unrealizedPnl":"1.00"
              }],
              "openOrders":[{
                "orderId":"gumOrd1",
                "symbol":"ZEC",
                "side":"buy",
                "price":"730.00",
                "initialSize":"0.100",
                "remainingSize":"0.100",
                "isolated":false,
                "reduceOnly":false,
                "status":"open"
              }]
            }]}"""
          path == "/gum/v1/balances/$owner" ->
            """{"account":"$owner","address":"$owner","usd":"120.50","perpsUsd":"130.50","totalUsd":"130.50"}"""
          path == "/price/v3" ->
            """{"${SolanaProgramIds.SOL_MINT}":{"usdPrice":100.0,"priceChange24h":0.0}}"""
          else -> "{}"
        }
      respond(
        content = json,
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
      )
    }

    val client = JupiterClient(JupiterConfig.withWorker(), HttpClient(engine))
    val detailsRepo = JupiterMarketDetailsRepository(client)
    detailsRepo.refresh("ZEC-PERP")
    val book = detailsRepo.details.value.orderBook
    assertNotNull(book)
    assertEquals("745.23", book.bestBid)
    assertEquals("745.27", book.bestAsk)

    val prefs =
      AppPreferences(FakeDataStore()).apply { setOwnerWallet(owner, backupConfirmed = true) }
    val wallets =
      JupiterWalletRepository(
        VenueWalletVault(ForegroundWalletVault(NoopWalletVault())),
        prefs,
      )
    val accountRepo =
      JupiterAccountRepository(client, JupiterSolanaExecutor(client, wallets), prefs)
    accountRepo.refresh()

    val snap = accountRepo.snapshot.value
    assertEquals(2, snap.positions.size)
    val solPos = snap.positions.first { it.marketId == "SOL-PERP" }
    assertEquals(100.0, solPos.entryPrice, 1e-4)
    assertEquals(130.0, solPos.takeProfitTriggerPrice ?: 0.0, 1e-4)
    assertEquals(91.0, solPos.liquidationPrice ?: 0.0, 1e-4)

    val zecPos = snap.positions.first { it.marketId == "ZEC-PERP" }
    assertEquals("0.200", zecPos.size)
    assertEquals(740.0, zecPos.entryPrice, 1e-4)

    // 1 JLP limit + 1 JLP TP/SL + 1 GUM order = 3 open orders
    assertEquals(3, snap.openOrders.size)
    val jlpLimit = snap.openOrders.first { it.orderId == "limReq1" }
    assertEquals(80.0, jlpLimit.triggerPrice ?: 0.0, 1e-4)
    val jlpTp = snap.openOrders.first { it.orderId == "tpReq1" }
    assertEquals(true, jlpTp.isPositionTpSl)
    assertEquals(130.0, jlpTp.triggerPrice ?: 0.0, 1e-4)
    val gumOrd = snap.openOrders.first { it.orderId == "gumOrd1" }
    assertEquals("ZEC-PERP", gumOrd.marketId)
  }

  private class FakeDataStore : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    override val data: Flow<Preferences> = state

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
      transform(state.value).also { state.value = it }
  }

  private class FakeMarketCacheDao : MarketCacheDao {
    private val rows = mutableListOf<MarketEntity>()

    override suspend fun markets(): List<MarketEntity> = rows.toList()

    override suspend fun upsertMarkets(markets: List<MarketEntity>) {
      rows += markets
    }

    override suspend fun clearMarkets() {
      rows.clear()
    }

    override suspend fun candles(
      market: String,
      interval: String,
      startTimeMs: Long,
      endTimeMs: Long,
    ): List<CandleEntity> = emptyList()

    override suspend fun upsertCandles(candles: List<CandleEntity>) = Unit

    override suspend fun deleteCandlesBefore(cutoffMs: Long) = Unit

    override suspend fun clearCandles() = Unit
  }

  private class NoopWalletVault : WalletVault {
    override suspend fun authenticate(prompt: VaultPrompt) = Unit

    override suspend fun store(slot: WalletSecretSlot, secret: ByteArray, prompt: VaultPrompt) =
      Unit

    override suspend fun read(slot: WalletSecretSlot, prompt: VaultPrompt): ByteArray = ByteArray(0)

    override suspend fun remove(slot: WalletSecretSlot, prompt: VaultPrompt) = Unit

    override fun lock() = Unit
  }
}
