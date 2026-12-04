package xyz.mcxross.flare.phoenix.api

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import xyz.mcxross.flare.phoenix.PhoenixConfig
import xyz.mcxross.flare.phoenix.model.ActivateReferralTxRequest
import xyz.mcxross.flare.phoenix.model.ActivateReferralTxResponse
import xyz.mcxross.flare.phoenix.model.BuildRegisterIxsRequest
import xyz.mcxross.flare.phoenix.model.BuildRegisterIxsResponse
import xyz.mcxross.flare.phoenix.model.CandlesV2Response
import xyz.mcxross.flare.phoenix.model.CheckWalletResponse
import xyz.mcxross.flare.phoenix.model.ExchangeSnapshotView
import xyz.mcxross.flare.phoenix.model.FillsResponse
import xyz.mcxross.flare.phoenix.model.LatestMarketsStatsResponse
import xyz.mcxross.flare.phoenix.model.MarketFillsResponse
import xyz.mcxross.flare.phoenix.model.OrderHistoryResponse
import xyz.mcxross.flare.phoenix.model.OrderbookView
import xyz.mcxross.flare.phoenix.model.PnlDataPoint
import xyz.mcxross.flare.phoenix.model.PortfolioValueDataPoint
import xyz.mcxross.flare.phoenix.model.ReferralActivationPermissionResponse
import xyz.mcxross.flare.phoenix.model.SendRegisterIxsRequest
import xyz.mcxross.flare.phoenix.model.SendRegisterIxsResponse
import xyz.mcxross.flare.phoenix.model.TraderFundingHistoryResponse
import xyz.mcxross.flare.phoenix.model.TraderStateSnapshotResponse

class PhoenixApiException(
  val statusCode: Int,
  val endpoint: String,
  override val message: String,
  val rawBody: String? = null,
) : Exception(message)

class PhoenixHttpService(
  private val httpClient: HttpClient,
  private val config: PhoenixConfig,
  private val json: Json = DefaultPhoenixJson,
) {
  private val baseUrl: String = config.apiBaseUrl.trimEnd('/')

  suspend fun getExchangeSnapshot(): ExchangeSnapshotView =
    get("/v1/exchange/snapshot", ExchangeSnapshotView.serializer())

  suspend fun getLatestMarketsStats(): LatestMarketsStatsResponse =
    get("/v1/markets/stats/latest", LatestMarketsStatsResponse.serializer())

  suspend fun getOrderbook(symbol: String): OrderbookView =
    get("/v1/view/orderbook/${symbol.encodeURLPathPart()}", OrderbookView.serializer())

  suspend fun getCandlesV2(
    symbol: String,
    timeframe: String,
    fromMs: Long,
    toMs: Long,
    limit: Int = 1000,
    includePartial: Boolean = true,
  ): CandlesV2Response =
    get(
      path = "/v1/candles_v2/${symbol.encodeURLPathPart()}",
      serializer = CandlesV2Response.serializer(),
      params =
        mapOf(
          "timeframe" to timeframe,
          "from" to fromMs.toString(),
          "to" to toMs.toString(),
          "limit" to limit.toString(),
          "includePartial" to includePartial.toString(),
        ),
    )

  suspend fun getMarketFills(
    symbol: String,
    limit: Int = 50,
  ): MarketFillsResponse =
    get(
      path = "/v1/trades/${symbol.encodeURLPathPart()}/fills",
      serializer = MarketFillsResponse.serializer(),
      params = mapOf("limit" to limit.toString()),
    )

  suspend fun getTraderStateSnapshot(
    authority: String,
    traderPdaIndex: Int = 0,
  ): TraderStateSnapshotResponse =
    get(
      path = "/v1/trader/state/${authority.encodeURLPathPart()}",
      serializer = TraderStateSnapshotResponse.serializer(),
      params = mapOf("traderPdaIndex" to traderPdaIndex.toString()),
    )

  suspend fun getTraderTradesHistory(
    authority: String,
    pdaIndex: Int = 0,
    marketSymbol: String? = null,
    limit: Int = 100,
  ): FillsResponse =
    get(
      path = "/v1/trader/${authority.encodeURLPathPart()}/trades-history",
      serializer = FillsResponse.serializer(),
      params =
        buildMap {
          put("pdaIndex", pdaIndex.toString())
          put("limit", limit.toString())
          if (!marketSymbol.isNullOrBlank()) put("marketSymbol", marketSymbol)
        },
    )

  suspend fun getTraderOrderHistory(
    authority: String,
    traderPdaIndex: Int = 0,
    marketSymbol: String? = null,
    limit: Int = 100,
  ): OrderHistoryResponse =
    get(
      path = "/v1/trader/${authority.encodeURLPathPart()}/order-history",
      serializer = OrderHistoryResponse.serializer(),
      params =
        buildMap {
          put("traderPdaIndex", traderPdaIndex.toString())
          put("limit", limit.toString())
          if (!marketSymbol.isNullOrBlank()) put("marketSymbol", marketSymbol)
        },
    )

  suspend fun getTraderFundingHistory(
    authority: String,
    pdaIndex: Int = 0,
    symbol: String? = null,
    limit: Int = 100,
  ): TraderFundingHistoryResponse =
    get(
      path = "/v1/trader/${authority.encodeURLPathPart()}/funding-history",
      serializer = TraderFundingHistoryResponse.serializer(),
      params =
        buildMap {
          put("pdaIndex", pdaIndex.toString())
          put("limit", limit.toString())
          if (!symbol.isNullOrBlank()) put("symbol", symbol)
        },
    )

  suspend fun getTraderPortfolioValues(
    traderPubkey: String,
    resolution: String = "1h",
    startTimeMs: Long? = null,
    endTimeMs: Long? = null,
    limit: Int? = null,
  ): List<PortfolioValueDataPoint> =
    get(
      path = "/v1/traders/${traderPubkey.encodeURLPathPart()}/portfolio-values",
      serializer = ListSerializer(PortfolioValueDataPoint.serializer()),
      params =
        buildMap {
          put("resolution", resolution)
          startTimeMs?.let { put("startTime", it.toString()) }
          endTimeMs?.let { put("endTime", it.toString()) }
          limit?.let { put("limit", it.toString()) }
        },
    )

  suspend fun getTraderPnlValues(
    traderPubkey: String,
    resolution: String? = null,
    startTimeMs: Long? = null,
    endTimeMs: Long? = null,
    limit: Int? = null,
  ): List<PnlDataPoint> =
    get(
      path = "/v1/traders/${traderPubkey.encodeURLPathPart()}/pnl",
      serializer = ListSerializer(PnlDataPoint.serializer()),
      params =
        buildMap {
          resolution?.let { put("resolution", it) }
          startTimeMs?.let { put("startTime", it.toString()) }
          endTimeMs?.let { put("endTime", it.toString()) }
          limit?.let { put("limit", it.toString()) }
        },
    )

  suspend fun checkInviteWallet(wallet: String): CheckWalletResponse =
    get("/v1/invite/check/${wallet.encodeURLPathPart()}", CheckWalletResponse.serializer())

  suspend fun getReferralActivationPermission(): ReferralActivationPermissionResponse =
    get("/v1/referral/activation-permission", ReferralActivationPermissionResponse.serializer())

  suspend fun activateReferralTx(request: ActivateReferralTxRequest): ActivateReferralTxResponse =
    post(
      path = "/v1/referral/activate-tx",
      body = request,
      requestSerializer = ActivateReferralTxRequest.serializer(),
      responseSerializer = ActivateReferralTxResponse.serializer(),
    )

  suspend fun buildRegisterIxs(request: BuildRegisterIxsRequest): BuildRegisterIxsResponse =
    post(
      path = "/v1/exchange/build-register-ixs",
      body = request,
      requestSerializer = BuildRegisterIxsRequest.serializer(),
      responseSerializer = BuildRegisterIxsResponse.serializer(),
    )

  suspend fun sendRegisterIxs(request: SendRegisterIxsRequest): SendRegisterIxsResponse =
    post(
      path = "/v1/exchange/send-register-ixs",
      body = request,
      requestSerializer = SendRegisterIxsRequest.serializer(),
      responseSerializer = SendRegisterIxsResponse.serializer(),
    )

  private suspend fun <T> get(
    path: String,
    serializer: KSerializer<T>,
    params: Map<String, String> = emptyMap(),
  ): T {
    val response =
      httpClient.get("$baseUrl$path") {
        params.forEach { (k, v) -> parameter(k, v) }
      }
    return decodeResponse(path, response, serializer)
  }

  private suspend fun <Req, Res> post(
    path: String,
    body: Req,
    requestSerializer: KSerializer<Req>,
    responseSerializer: KSerializer<Res>,
  ): Res {
    val encoded = json.encodeToString(requestSerializer, body)
    val response =
      httpClient.post("$baseUrl$path") {
        contentType(ContentType.Application.Json)
        setBody(encoded)
      }
    return decodeResponse(path, response, responseSerializer)
  }

  private suspend fun <T> decodeResponse(
    endpoint: String,
    response: HttpResponse,
    serializer: KSerializer<T>,
  ): T {
    val text = response.bodyAsText()
    val status = response.status.value
    if (status !in 200..299) {
      val serverMessage = extractServerErrorMessage(text)
      throw PhoenixApiException(
        statusCode = status,
        endpoint = endpoint,
        message = serverMessage ?: "Phoenix API HTTP $status on $endpoint",
        rawBody = text,
      )
    }
    return runCatching { json.decodeFromString(serializer, text) }
      .getOrElse { err ->
        throw PhoenixApiException(
          statusCode = status,
          endpoint = endpoint,
          message = "Failed to decode Phoenix response from $endpoint: ${err.message}",
          rawBody = text,
        )
      }
  }

  private fun extractServerErrorMessage(body: String): String? {
    val trimmed = body.trim()
    if (trimmed.isEmpty()) return null
    val parsed = runCatching { json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
    val extracted = parsed?.let { obj ->
      (obj["error"] as? JsonPrimitive)?.contentOrNull
        ?: (obj["message"] as? JsonPrimitive)?.contentOrNull
        ?: (obj["detail"] as? JsonPrimitive)?.contentOrNull
    }
    return extracted?.takeIf { it.isNotBlank() } ?: trimmed.take(240)
  }

  companion object {
    val DefaultPhoenixJson: Json = Json {
      ignoreUnknownKeys = true
      isLenient = true
      encodeDefaults = true
      explicitNulls = false
    }
  }
}
