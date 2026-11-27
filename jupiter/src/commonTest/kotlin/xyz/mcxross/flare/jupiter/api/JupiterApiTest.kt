package xyz.mcxross.flare.jupiter.api

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import xyz.mcxross.flare.jupiter.JupiterClient
import xyz.mcxross.flare.jupiter.JupiterConfig
import xyz.mcxross.flare.jupiter.model.GumOrderQuoteRequest
import xyz.mcxross.flare.jupiter.model.GumSubmitSignedRequest
import xyz.mcxross.flare.jupiter.model.PerpsCancelPositionRequest
import xyz.mcxross.flare.jupiter.model.PerpsCreateTpslRequest
import xyz.mcxross.flare.jupiter.model.PerpsExecuteTransactionRequest
import xyz.mcxross.flare.jupiter.model.PerpsTpslItem
import xyz.mcxross.flare.jupiter.model.PredictionCreateOrderRequest
import xyz.mcxross.flare.jupiter.solana.SolanaProgramIds

class JupiterApiTest {
  @Test
  fun configRejectsCleartextRemoteHttp() {
    assertFailsWith<IllegalArgumentException> {
      JupiterConfig.withWorker(workerBaseUrl = "http://example.com")
    }
    JupiterConfig.withWorker(workerBaseUrl = "http://127.0.0.1:8787")
    JupiterConfig.withWorker(workerBaseUrl = "http://10.0.2.2:8787")
  }

  @Test
  fun getRetriesTransientErrorsAndDecodesPerpsAndPredictionResponses() = runTest {
    var marketStatsAttempts = 0
    val engine = MockEngine { request ->
      val path = request.url.encodedPath
      when {
        path == "/perps/v1/market-stats" -> {
          marketStatsAttempts += 1
          if (marketStatsAttempts < 2) {
            respond(
              content = """{"error":"busy"}""",
              status = HttpStatusCode.ServiceUnavailable,
              headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
          } else {
            respond(
              content = """{"price":"182.45","priceChange24H":"3.12","volume":"954120000.50"}""",
              status = HttpStatusCode.OK,
              headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
          }
        }
        path == "/prediction/v1/events" -> {
          respond(
            content =
              """{"data":[{"eventId":"evt-fed-1","isActive":true,"isLive":true,"category":"economics","metadata":{"title":"Fed Rate Cut 2026","subtitle":"FOMC"},"markets":[{"marketId":"mkt-yes-50bps","status":"open","pricing":{"buyYesPriceUsd":420000,"sellYesPriceUsd":410000,"buyNoPriceUsd":590000,"sellNoPriceUsd":580000,"volume":1250000.0}}]}],"pagination":{"start":0,"end":25,"total":1,"hasNext":false}}""",
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        }
        else -> error("Unexpected path $path")
      }
    }

    val client =
      JupiterClient(
        config = JupiterConfig.withWorker("https://jupiter.mcxross.xyz"),
        httpClient = HttpClient(engine),
      )

    val stats = client.perps.marketStats(SolanaProgramIds.SOL_MINT)
    assertEquals(2, marketStatsAttempts)
    assertEquals("182.45", stats.price)

    val events = client.prediction.events(category = "economics")
    assertEquals(1, events.data.size)
    assertEquals("evt-fed-1", events.data.first().eventId)
    assertEquals(420_000L, events.data.first().markets.first().pricing?.buyYesPriceUsd)
  }

  @Test
  fun postDoesNotRetryAndRejectsPathTraversalSegments() = runTest {
    var postAttempts = 0
    val engine = MockEngine { request ->
      postAttempts += 1
      respond(
        content = """{"message":"upstream failure"}""",
        status = HttpStatusCode.InternalServerError,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
      )
    }
    val client =
      JupiterClient(
        config = JupiterConfig.withWorker("https://jupiter.mcxross.xyz"),
        httpClient = HttpClient(engine),
      )

    val err =
      assertFailsWith<JupiterApiError> {
        client.prediction.createOrder(
          PredictionCreateOrderRequest(
            ownerPubkey = SolanaProgramIds.SYSTEM_PROGRAM,
            depositAmount = "5000000",
            depositMint = SolanaProgramIds.USDC_MINT,
            marketId = "mkt-1",
            isYes = true,
            isBuy = true,
          ),
        )
      }
    assertEquals(1, postAttempts)
    assertTrue(err.retryable)

    assertFailsWith<IllegalArgumentException> { client.prediction.event("..") }
  }

  @Test
  fun perpsLimitTpslAndGumEndpointsUseRealPathsAndSchemas() = runTest {
    val seen = mutableListOf<String>()
    val engine = MockEngine { request ->
      val method = request.method.value
      val path = request.url.encodedPath
      seen += "$method $path"
      val content =
        when {
          method == "GET" && path == "/perps/v1/orders/limit" ->
            """{"count":1,"dataList":[{"positionRequestPubkey":"req1","positionPubkey":"pos1","marketMint":"${SolanaProgramIds.SOL_MINT}","collateralMint":"${SolanaProgramIds.USDC_MINT}","inputMint":"${SolanaProgramIds.USDC_MINT}","side":"long","sizeUsdDelta":"10000000","collateralUsd":"2000000","triggerPrice":"65000000","executed":false}]}"""
          method == "DELETE" && path == "/perps/v1/orders/limit" ->
            """{"serializedTxBase64":"AQID","txMetadata":{"blockhash":"bh","lastValidBlockHeight":"100","transactionFeeLamports":"5000","accountRentLamports":"0"},"positionPubkey":"pos1","positionRequestPubkey":"req1","requireKeeperSignature":false}"""
          method == "POST" && path == "/perps/v1/tpsl" ->
            """{"tpslPubkeys":["tpsl1"],"requireKeeperSignature":true,"serializedTxBase64":"AQID","transactionType":"instant","txMetadata":{"blockhash":"bh","lastValidBlockHeight":"100","transactionFeeLamports":"5000","accountRentLamports":"0"},"tpslRequests":[{"positionRequestPubkey":"tpsl1","requestType":"tp","estimatedPnlUsd":"10.0","estimatedPnlPercent":"50.0","hasProfit":true}]}"""
          method == "DELETE" && path == "/perps/v1/tpsl" ->
            """{"requireKeeperSignature":true,"serializedTxBase64":"AQID","transactionType":"instant","txMetadata":{"blockhash":"bh","lastValidBlockHeight":"100","transactionFeeLamports":"5000","accountRentLamports":"0"}}"""
          method == "POST" && path == "/perps/v1/transaction/execute" ->
            """{"action":"create-tpsl","txid":"sig123"}"""
          method == "GET" && path == "/gum/v1/perps/markets" ->
            """{"markets":[{"symbol":"ZEC","pubkey":"9pWk","markPrice":"743.7","priceChangePercent24h":"7.74","volume24hUsd":"1340352.9","openInterestUsd":"243280.2","fundingRateBps1h":"0.125","maxLeverage":50,"stepSize":"0.001","tickSize":"0.01"}]}"""
          method == "GET" && path == "/gum/v1/perps/markets/ZEC/orderbook" ->
            """{"symbol":"ZEC","bids":[["745.23","0.067"]],"asks":[["745.27","0.02"]]}"""
          method == "GET" && path == "/gum/v1/perps/accounts/wallet1" ->
            """{"account":"wallet1","address":"wallet1","exists":true,"subaccounts":[{"subaccountId":0,"freeBalanceUsd":"100.0","accountValueUsd":"100.0","availableToTradeUsd":"100.0","positions":[],"openOrders":[]}]}"""
          method == "POST" && path == "/gum/v1/perps/orders/quote" ->
            """{"account":"wallet1","symbol":"ZEC","side":"buy","orderType":"market","price":"745.5","quantity":"0.1","usdValue":"74.55","message":"bXNn","transaction":"dHg=","signer":{"address":"wallet1","signWith":"solana"}}"""
          method == "POST" && path == "/gum/v1/perps/orders" ->
            """{"account":"wallet1","type":"perps_order","status":"accepted","final":false,"symbol":"ZEC","clientOrderId":"42"}"""
          else -> error("Unexpected request $method $path")
        }
      respond(
        content = content,
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
      )
    }

    val client =
      JupiterClient(JupiterConfig.withWorker("https://jupiter.mcxross.xyz"), HttpClient(engine))

    val limits = client.perps.limitOrders("wallet1")
    assertEquals(1, limits.count)
    assertEquals("req1", limits.dataList.first().positionRequestPubkey)

    val cancelLim = client.perps.cancelLimitOrder(PerpsCancelPositionRequest("req1"))
    assertEquals("100", cancelLim.txMetadata?.lastValidBlockHeight)

    val createTp =
      client.perps.createTpsl(
        PerpsCreateTpslRequest(
          walletAddress = "wallet1",
          positionPubkey = "pos1",
          tpsl =
            listOf(
              PerpsTpslItem(receiveToken = "USDC", triggerPrice = "90000000", requestType = "tp"),
            ),
        ),
      )
    assertEquals(true, createTp.requireKeeperSignature)

    val cancelTp = client.perps.cancelTpsl(PerpsCancelPositionRequest("tpsl1"))
    assertEquals(true, cancelTp.requireKeeperSignature)

    val exec =
      client.perps.executeTransaction(
        PerpsExecuteTransactionRequest(action = "create-tpsl", serializedTxBase64 = "signed"),
      )
    assertEquals("sig123", exec.txid)

    val markets = client.gum.markets()
    assertEquals("ZEC", markets.markets.first().symbol)

    val ob = client.gum.orderbook("ZEC", depth = 25)
    assertEquals("745.23", ob.bids.first().first())

    val acct = client.gum.account("wallet1")
    assertEquals("100.0", acct.subaccounts.first().accountValueUsd)

    val quote =
      client.gum.quoteOrder(
        GumOrderQuoteRequest(address = "wallet1", symbol = "ZEC", side = "buy", size = "0.1"),
      )
    assertEquals("solana", quote.signer.signWith)

    val submitted =
      client.gum.submitOrder(GumSubmitSignedRequest(transaction = "dHg=", signature = "sig"))
    assertEquals("accepted", submitted.status)

    assertEquals(10, seen.size)
  }
}
