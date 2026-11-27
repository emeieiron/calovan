package xyz.mcxross.flare.jupiter.api

import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import xyz.mcxross.flare.jupiter.model.GumBalancesResponse
import xyz.mcxross.flare.jupiter.model.GumCancelQuoteRequest
import xyz.mcxross.flare.jupiter.model.GumCancelQuoteResponse
import xyz.mcxross.flare.jupiter.model.GumFundingHistoryResponse
import xyz.mcxross.flare.jupiter.model.GumLeverageQuoteRequest
import xyz.mcxross.flare.jupiter.model.GumLeverageQuoteResponse
import xyz.mcxross.flare.jupiter.model.GumOrderQuoteRequest
import xyz.mcxross.flare.jupiter.model.GumOrderQuoteResponse
import xyz.mcxross.flare.jupiter.model.GumOrderbookResponse
import xyz.mcxross.flare.jupiter.model.GumPerpsAccountResponse
import xyz.mcxross.flare.jupiter.model.GumPerpsMarketsResponse
import xyz.mcxross.flare.jupiter.model.GumSubmissionResponse
import xyz.mcxross.flare.jupiter.model.GumSubmitSignedRequest

/** Jupiter GUM Orderbook Perpetuals API service routed through the Flare Worker `/gum/v1` proxy. */
class JupiterGumService internal constructor(private val api: JupiterApi) {
  suspend fun markets(): GumPerpsMarketsResponse = api.get(listOf("gum", "v1", "perps", "markets"))

  suspend fun orderbook(symbol: String, depth: Int? = null): GumOrderbookResponse =
    api.get(listOf("gum", "v1", "perps", "markets", symbol, "orderbook")) {
      depth?.let { parameter("depth", it) }
    }

  suspend fun fundingHistory(symbol: String, limit: Int? = null): GumFundingHistoryResponse =
    api.get(listOf("gum", "v1", "perps", "markets", symbol, "funding-history")) {
      limit?.let { parameter("limit", it) }
    }

  suspend fun account(address: String, subaccountId: Int? = null): GumPerpsAccountResponse =
    api.get(listOf("gum", "v1", "perps", "accounts", address)) {
      subaccountId?.let { parameter("subaccountId", it) }
    }

  suspend fun balances(address: String): GumBalancesResponse =
    api.get(listOf("gum", "v1", "balances", address))

  suspend fun quoteOrder(request: GumOrderQuoteRequest): GumOrderQuoteResponse =
    api.post(listOf("gum", "v1", "perps", "orders", "quote")) {
      setBody(api.json.encodeToString(GumOrderQuoteRequest.serializer(), request))
    }

  suspend fun submitOrder(request: GumSubmitSignedRequest): GumSubmissionResponse =
    api.post(listOf("gum", "v1", "perps", "orders")) {
      setBody(api.json.encodeToString(GumSubmitSignedRequest.serializer(), request))
    }

  suspend fun quoteCancel(request: GumCancelQuoteRequest): GumCancelQuoteResponse =
    api.post(listOf("gum", "v1", "perps", "orders", "cancel", "quote")) {
      setBody(api.json.encodeToString(GumCancelQuoteRequest.serializer(), request))
    }

  suspend fun submitCancel(request: GumSubmitSignedRequest): GumSubmissionResponse =
    api.post(listOf("gum", "v1", "perps", "orders", "cancel")) {
      setBody(api.json.encodeToString(GumSubmitSignedRequest.serializer(), request))
    }

  suspend fun quoteLeverage(request: GumLeverageQuoteRequest): GumLeverageQuoteResponse =
    api.post(listOf("gum", "v1", "perps", "leverage", "quote")) {
      setBody(api.json.encodeToString(GumLeverageQuoteRequest.serializer(), request))
    }

  suspend fun submitLeverage(request: GumSubmitSignedRequest): GumSubmissionResponse =
    api.post(listOf("gum", "v1", "perps", "leverage")) {
      setBody(api.json.encodeToString(GumSubmitSignedRequest.serializer(), request))
    }
}
