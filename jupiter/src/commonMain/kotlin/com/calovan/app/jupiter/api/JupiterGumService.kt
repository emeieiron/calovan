package com.calovan.app.jupiter.api

import com.calovan.app.jupiter.model.GumBalancesResponse
import com.calovan.app.jupiter.model.GumCancelQuoteRequest
import com.calovan.app.jupiter.model.GumCancelQuoteResponse
import com.calovan.app.jupiter.model.GumFundingHistoryResponse
import com.calovan.app.jupiter.model.GumLeverageQuoteRequest
import com.calovan.app.jupiter.model.GumLeverageQuoteResponse
import com.calovan.app.jupiter.model.GumOrderQuoteRequest
import com.calovan.app.jupiter.model.GumOrderQuoteResponse
import com.calovan.app.jupiter.model.GumOrderbookResponse
import com.calovan.app.jupiter.model.GumPerpsAccountResponse
import com.calovan.app.jupiter.model.GumPerpsMarketsResponse
import com.calovan.app.jupiter.model.GumSubmissionResponse
import com.calovan.app.jupiter.model.GumSubmitSignedRequest
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody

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
