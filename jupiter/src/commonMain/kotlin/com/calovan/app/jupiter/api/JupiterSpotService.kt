package com.calovan.app.jupiter.api

import com.calovan.app.jupiter.model.PriceV3Entry
import com.calovan.app.jupiter.model.SwapExecuteRequest
import com.calovan.app.jupiter.model.SwapExecuteResponse
import com.calovan.app.jupiter.model.SwapOrderResponse
import com.calovan.app.jupiter.model.TokenInfoV2
import com.calovan.app.jupiter.model.TriggerOrderCancelRequest
import com.calovan.app.jupiter.model.TriggerOrderCancelResponse
import com.calovan.app.jupiter.model.TriggerOrderCreateRequest
import com.calovan.app.jupiter.model.TriggerOrderCreateResponse
import com.calovan.app.jupiter.model.TriggerOrdersResponse
import com.calovan.app.jupiter.model.UltraHoldingsResponse
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody

/** Jupiter Spot, Trigger/Limit, Tokens V2, Price V3, and Ultra Holdings service. */
class JupiterSpotService internal constructor(private val api: JupiterApi) {
  suspend fun swapOrder(
    inputMint: String,
    outputMint: String,
    amount: String,
    taker: String? = null,
    slippageBps: Int? = null,
    referralAccount: String? = null,
    referralFeeBps: Int? = null,
  ): SwapOrderResponse =
    api.get(listOf("swap", "v2", "order")) {
      parameter("inputMint", inputMint)
      parameter("outputMint", outputMint)
      parameter("amount", amount)
      if (!taker.isNullOrBlank()) parameter("taker", taker)
      if (slippageBps != null) parameter("slippageBps", slippageBps)
      if (!referralAccount.isNullOrBlank()) parameter("referralAccount", referralAccount)
      if (referralFeeBps != null) parameter("referralFee", referralFeeBps)
    }

  suspend fun executeSwap(request: SwapExecuteRequest): SwapExecuteResponse =
    api.post(listOf("swap", "v2", "execute")) {
      setBody(api.json.encodeToString(SwapExecuteRequest.serializer(), request))
    }

  suspend fun createTriggerOrder(
    request: TriggerOrderCreateRequest,
  ): TriggerOrderCreateResponse =
    api.post(listOf("trigger", "v2", "orders")) {
      setBody(api.json.encodeToString(TriggerOrderCreateRequest.serializer(), request))
    }

  suspend fun cancelTriggerOrder(
    request: TriggerOrderCancelRequest,
  ): TriggerOrderCancelResponse =
    api.post(listOf("trigger", "v2", "orders", "cancel")) {
      setBody(api.json.encodeToString(TriggerOrderCancelRequest.serializer(), request))
    }

  suspend fun triggerOrders(
    user: String,
    orderStatus: String = "active",
    page: Int = 1,
  ): TriggerOrdersResponse =
    api.get(listOf("trigger", "v2", "orders")) {
      parameter("user", user)
      parameter("orderStatus", orderStatus)
      parameter("page", page)
    }

  suspend fun verifiedTokens(tag: String = "verified"): List<TokenInfoV2> =
    api.get(listOf("tokens", "v2", "tag")) { parameter("query", tag) }

  suspend fun searchTokens(query: String): List<TokenInfoV2> =
    api.get(listOf("tokens", "v2", "search")) { parameter("query", query) }

  suspend fun prices(mints: List<String>): Map<String, PriceV3Entry> {
    if (mints.isEmpty()) return emptyMap()
    return api.get(listOf("price", "v3")) { parameter("ids", mints.joinToString(",")) }
  }

  suspend fun holdings(walletAddress: String): UltraHoldingsResponse =
    api.get(listOf("ultra", "v1", "holdings", walletAddress))
}
