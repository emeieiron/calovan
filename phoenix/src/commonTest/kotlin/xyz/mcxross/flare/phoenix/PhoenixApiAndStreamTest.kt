package xyz.mcxross.flare.phoenix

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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import xyz.mcxross.flare.phoenix.api.DefaultPhoenixStreamService
import xyz.mcxross.flare.phoenix.api.PhoenixApiException
import xyz.mcxross.flare.phoenix.api.PhoenixHttpService
import xyz.mcxross.flare.phoenix.api.PhoenixStreamData
import xyz.mcxross.flare.phoenix.api.PhoenixStreamEvent
import xyz.mcxross.flare.phoenix.api.PhoenixStreamSocket
import xyz.mcxross.flare.phoenix.api.PhoenixStreamTransport
import xyz.mcxross.flare.phoenix.api.PhoenixSubscription

class PhoenixApiAndStreamTest {
  @Test
  fun decodesExchangeSnapshotStatsOrderbookCandlesAndTraderState() = runTest {
    val engine = MockEngine { request ->
      val path = request.url.encodedPath
      val body =
        when (path) {
          "/v1/exchange/snapshot" ->
            """
            {
              "version": 1,
              "slot": "320000100",
              "slotIndex": 0,
              "exchange": {
                "programId": "${PhoenixProgramIds.PHOENIX_PROGRAM}",
                "globalConfig": "${PhoenixProgramIds.PHOENIX_GLOBAL_CONFIG}",
                "canonicalMint": "11111111111111111111111111111111",
                "usdcMint": "${PhoenixProgramIds.USDC_MINT}",
                "globalVault": "11111111111111111111111111111111",
                "perpAssetMap": "11111111111111111111111111111111",
                "globalTraderIndex": ["11111111111111111111111111111111"],
                "activeTraderBuffer": ["11111111111111111111111111111111"],
                "withdrawQueue": "11111111111111111111111111111111",
                "active": true,
                "gated": false
              },
              "markets": [
                {
                  "symbol": "SOL-PERP",
                  "displayName": "SOL",
                  "assetId": 0,
                  "marketStatus": "active",
                  "marketPubkey": "11111111111111111111111111111111",
                  "splinePubkey": "11111111111111111111111111111111",
                  "tickSize": 100,
                  "baseLotsDecimals": 2,
                  "takerFee": 0.0004,
                  "makerFee": 0.0001,
                  "leverageTiers": [{"maxLeverage": 50, "maxSizeBaseLots": "1000000", "limitOrderRiskFactor": 60}],
                  "isolatedOnly": false
                }
              ]
            }
            """
              .trimIndent()
          "/v1/markets/stats/latest" ->
            """
            {
              "markets": [
                {
                  "symbol": "SOL-PERP",
                  "timestamp_ms": "1730000000000",
                  "mark_price": 152.35,
                  "oracle_price": 152.30,
                  "prev_day_mark_price": 145.00,
                  "open_interest": 1250000.0,
                  "day_volume_usd": 45000000.0,
                  "day_volume_base": 295000.0,
                  "current_funding_rate": 0.000012,
                  "eight_hour_funding_rate": 0.000096,
                  "annualized_funding_rate": 0.105
                }
              ]
            }
            """
              .trimIndent()
          "/v1/view/orderbook/SOL-PERP" ->
            """{"slot": 320000101, "symbol": "SOL-PERP", "bids": [[152.30, 12.5]], "asks": [[152.35, 8.0]], "mid": 152.325}"""
          "/v1/candles_v2/SOL-PERP" ->
            """
            {
              "symbol": "SOL-PERP",
              "timeframe": "15m",
              "from": 1730000000000,
              "to": 1730003600000,
              "bars": [
                {"time": 1730000000000, "open": 150.0, "high": 153.0, "low": 149.5, "close": 152.35, "volume": 1200.5, "isFinal": true}
              ],
              "page": {"hasMore": false}
            }
            """
              .trimIndent()
          "/v1/trader/state/Auth111" ->
            """
            {
              "authority": "Auth111",
              "traderPdaIndex": 0,
              "slot": 320000105,
              "slotIndex": 0,
              "snapshot": {
                "version": 1,
                "capabilities": {"flags": 63, "state": "active"},
                "makerFeeOverrideMultiplier": 1.0,
                "takerFeeOverrideMultiplier": 1.0,
                "subaccounts": [
                  {
                    "subaccountIndex": 0,
                    "sequence": 12,
                    "collateral": "1000000000",
                    "margin": {
                      "effectiveCollateral": {"value": 1000.0, "decimals": 6, "ui": "1000.0"},
                      "withdrawableQuoteCollateral": {"value": 850.0, "decimals": 6, "ui": "850.0"},
                      "unrealizedPnl": {"value": 24.5, "decimals": 6, "ui": "24.5"},
                      "portfolioValue": {"value": 1024.5, "decimals": 6, "ui": "1024.5"},
                      "initialMargin": {"value": 150.0, "decimals": 6, "ui": "150.0"},
                      "maintenanceMargin": {"value": 75.0, "decimals": 6, "ui": "75.0"},
                      "positions": {
                        "SOL-PERP": {
                          "positionValue": {"value": 1523.5, "decimals": 6, "ui": "1523.5"},
                          "liquidationPrice": {"value": 98.25, "decimals": 6, "ui": "98.25"}
                        }
                      }
                    },
                    "positions": [
                      {
                        "symbol": "SOL-PERP",
                        "positionSequenceNumber": "7",
                        "basePositionLots": "1000",
                        "basePositionUnits": "10.0",
                        "entryPriceTicks": "15000",
                        "entryPriceUsd": "150.0",
                        "virtualQuotePositionLots": "-1500000000"
                      }
                    ],
                    "orders": [
                      {
                        "symbol": "SOL-PERP",
                        "orders": [
                          {
                            "orderSequenceNumber": "99",
                            "side": "bid",
                            "orderType": "limit",
                            "priceTicks": "14800",
                            "priceUsd": "148.0",
                            "sizeRemainingLots": "500",
                            "sizeRemainingUnits": "5.0",
                            "initialSizeLots": "500",
                            "reduceOnly": false,
                            "status": "open"
                          }
                        ]
                      }
                    ]
                  }
                ]
              }
            }
            """
              .trimIndent()
          else ->
            return@MockEngine respond(
              content = """{"error":"unknown endpoint $path"}""",
              status = HttpStatusCode.NotFound,
              headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
      respond(
        content = body,
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
      )
    }

    val httpClient = HttpClient(engine)
    val api = PhoenixHttpService(httpClient, PhoenixConfig())

    val snap = api.getExchangeSnapshot()
    assertEquals(1, snap.markets.size)
    assertEquals("SOL-PERP", snap.markets[0].symbol)
    assertEquals(50, snap.markets[0].maxLeverage)

    val stats = api.getLatestMarketsStats()
    assertEquals(152.35, stats.markets[0].markPrice)

    val book = api.getOrderbook("SOL-PERP")
    assertEquals(152.325, book.mid)

    val candles = api.getCandlesV2("SOL-PERP", "15m", 1730000000000L, 1730003600000L)
    assertEquals(1, candles.bars.size)
    assertEquals(152.35, candles.bars[0].close)

    val trader = api.getTraderStateSnapshot("Auth111")
    assertTrue(trader.snapshot.capabilities.canDeposit)
    assertEquals(1024.5, trader.snapshot.subaccounts[0].margin?.portfolioValue?.toDoubleOrZero())
    assertEquals("99", trader.snapshot.subaccounts[0].orders[0].orders[0].orderSequenceNumber)

    val err = assertFailsWith<PhoenixApiException> { api.checkInviteWallet("missing") }
    assertEquals(404, err.statusCode)
    httpClient.close()
  }

  @Test
  fun multiplexesPhoenixWebSocketSubscribeEnvelopesAndRoutesMessages() = runTest {
    val sent = mutableListOf<String>()
    val inbound = Channel<String>(Channel.UNLIMITED)
    inbound.trySend(
      """{"channel":"orderbook","symbol":"SOL-PERP","slot":"320000200","orderbook":{"bids":[[152.0,5.0]],"asks":[[152.5,3.0]],"mid":152.25}}""",
    )
    inbound.trySend(
      """{"channel":"candle","symbol":"SOL-PERP","timeframe":"1m","candle":{"time":1730000000,"open":151.0,"high":152.5,"low":150.5,"close":152.25,"volume":40.0,"tradeCount":5}}""",
    )
    inbound.trySend(
      """{"channel":"marketStatsV2","slot":"320000201","stats":[{"symbol":"SOL-PERP","timestamp":"1730000001000","openInterest":1000.0,"markPrice":152.25,"oraclePrice":152.20,"prevDayMarkPrice":145.0,"dayVolumeUsd":20000000.0,"dayVolumeBase":130000.0,"currentFundingRate":0.00001,"eightHourFundingRate":0.00008,"annualizedFundingRate":0.087}]}""",
    )

    val fakeTransport = PhoenixStreamTransport { block ->
      val socket =
        object : PhoenixStreamSocket {
          override suspend fun send(message: String) {
            sent += message
          }

          override suspend fun receive(): String? = inbound.receiveCatching().getOrNull()
        }
      block(socket)
    }

    val httpClient = HttpClient(MockEngine { respond("") })
    val stream =
      DefaultPhoenixStreamService(
        client = httpClient,
        config = PhoenixConfig(),
        idleTimeoutMs = 0L,
        transport = fakeTransport,
        parentScope = backgroundScope,
      )

    val events =
      stream
        .subscribe(
          setOf(
            PhoenixSubscription.Orderbook("SOL-PERP"),
            PhoenixSubscription.Candles("SOL-PERP", "1m"),
            PhoenixSubscription.MarketStatsV2(listOf("SOL-PERP")),
          ),
        )
        .take(4) // Connected + 3 messages
        .toList()

    assertTrue(events[0] is PhoenixStreamEvent.Connected)
    val bookEvent = (events[1] as PhoenixStreamEvent.Message).data as PhoenixStreamData.Orderbook
    assertEquals(152.25, bookEvent.orderbook.mid)
    val candleEvent = (events[2] as PhoenixStreamEvent.Message).data as PhoenixStreamData.Candle
    assertEquals(1730000000_000L, candleEvent.candle.toCandleV2().time)
    val statsEvent =
      (events[3] as PhoenixStreamEvent.Message).data as PhoenixStreamData.MarketStatsV2
    assertEquals(152.25, statsEvent.stats[0].markPrice)

    assertTrue(
      sent.any { it.contains(""""type":"subscribe"""") && it.contains(""""channel":"allMids"""") },
    )
    assertTrue(
      sent.any {
        it.contains(""""channel":"orderbook"""") && it.contains(""""symbol":"SOL-PERP"""")
      },
    )
    assertTrue(
      sent.any { it.contains(""""channel":"candles"""") && it.contains(""""timeframe":"1m"""") },
    )

    stream.close()
    httpClient.close()
  }
}
