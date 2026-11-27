package xyz.mcxross.flare.jupiter.api

import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import xyz.mcxross.flare.jupiter.model.PriceV3Entry
import xyz.mcxross.flare.jupiter.model.SwapExecuteRequest
import xyz.mcxross.flare.jupiter.model.SwapExecuteResponse
import xyz.mcxross.flare.jupiter.model.SwapOrderResponse
import xyz.mcxross.flare.jupiter.model.TokenInfoV2
import xyz.mcxross.flare.jupiter.model.TriggerOrderCancelRequest
import xyz.mcxross.flare.jupiter.model.TriggerOrderCancelResponse
import xyz.mcxross.flare.jupiter.model.TriggerOrderCreateRequest
import xyz.mcxross.flare.jupiter.model.TriggerOrderCreateResponse
import xyz.mcxross.flare.jupiter.model.TriggerOrdersResponse
import xyz.mcxross.flare.jupiter.model.UltraHoldingsResponse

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
