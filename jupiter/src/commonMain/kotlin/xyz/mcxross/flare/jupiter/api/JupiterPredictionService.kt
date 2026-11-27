package xyz.mcxross.flare.jupiter.api

import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import xyz.mcxross.flare.jupiter.model.PredictionClaimResponse
import xyz.mcxross.flare.jupiter.model.PredictionClosePositionRequest
import xyz.mcxross.flare.jupiter.model.PredictionCreateOrderRequest
import xyz.mcxross.flare.jupiter.model.PredictionCreateOrderResponse
import xyz.mcxross.flare.jupiter.model.PredictionEventDto
import xyz.mcxross.flare.jupiter.model.PredictionEventsResponse
import xyz.mcxross.flare.jupiter.model.PredictionHistoryResponse
import xyz.mcxross.flare.jupiter.model.PredictionMarketDto
import xyz.mcxross.flare.jupiter.model.PredictionOrderStatusDto
import xyz.mcxross.flare.jupiter.model.PredictionOrderbookDto
import xyz.mcxross.flare.jupiter.model.PredictionPositionsResponse

/** Jupiter Prediction Markets API service (`/prediction/v1/...`). */
class JupiterPredictionService internal constructor(private val api: JupiterApi) {
  suspend fun events(
    category: String? = null,
    filter: String? = null,
    sortBy: String? = "volume",
    sortDirection: String? = "desc",
    start: Int = 0,
    end: Int = 25,
    includeMarkets: Boolean = true,
  ): PredictionEventsResponse =
    api.get(listOf("prediction", "v1", "events")) {
      if (!category.isNullOrBlank() && category != "all") parameter("category", category)
      if (!filter.isNullOrBlank()) parameter("filter", filter)
      if (!sortBy.isNullOrBlank()) parameter("sortBy", sortBy)
      if (!sortDirection.isNullOrBlank()) parameter("sortDirection", sortDirection)
      parameter("start", start)
      parameter("end", end)
      parameter("includeMarkets", includeMarkets)
    }

  suspend fun searchEvents(query: String, limit: Int = 25): PredictionEventsResponse =
    api.get(listOf("prediction", "v1", "events", "search")) {
      parameter("query", query)
      parameter("limit", limit)
    }

  suspend fun event(eventId: String): PredictionEventDto =
    api.get(listOf("prediction", "v1", "events", eventId))

  suspend fun market(marketId: String): PredictionMarketDto =
    api.get(listOf("prediction", "v1", "markets", marketId))

  suspend fun orderbook(marketId: String): PredictionOrderbookDto =
    api.get(listOf("prediction", "v1", "orderbook", marketId))

  suspend fun createOrder(request: PredictionCreateOrderRequest): PredictionCreateOrderResponse =
    api.post(listOf("prediction", "v1", "orders")) {
      setBody(api.json.encodeToString(PredictionCreateOrderRequest.serializer(), request))
    }

  suspend fun orderStatus(orderPubkey: String): PredictionOrderStatusDto =
    api.get(listOf("prediction", "v1", "orders", "status", orderPubkey))

  suspend fun positions(ownerPubkey: String): PredictionPositionsResponse =
    api.get(listOf("prediction", "v1", "positions")) { parameter("ownerPubkey", ownerPubkey) }

  suspend fun closePosition(
    positionPubkey: String,
    request: PredictionClosePositionRequest,
  ): PredictionCreateOrderResponse =
    api.delete(listOf("prediction", "v1", "positions", positionPubkey)) {
      setBody(api.json.encodeToString(PredictionClosePositionRequest.serializer(), request))
    }

  suspend fun claimPosition(positionPubkey: String): PredictionClaimResponse =
    api.post(listOf("prediction", "v1", "positions", positionPubkey, "claim"))

  suspend fun history(
    ownerPubkey: String,
    start: Int = 0,
    end: Int = 50,
  ): PredictionHistoryResponse =
    api.get(listOf("prediction", "v1", "history")) {
      parameter("ownerPubkey", ownerPubkey)
      parameter("start", start)
      parameter("end", end)
    }
}
