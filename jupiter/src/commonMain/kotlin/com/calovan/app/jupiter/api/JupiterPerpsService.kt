package com.calovan.app.jupiter.api

import com.calovan.app.jupiter.model.PerpsCancelPositionRequest
import com.calovan.app.jupiter.model.PerpsCreateLimitOrderRequest
import com.calovan.app.jupiter.model.PerpsCreateTpslRequest
import com.calovan.app.jupiter.model.PerpsDecreasePositionRequest
import com.calovan.app.jupiter.model.PerpsExecuteTransactionRequest
import com.calovan.app.jupiter.model.PerpsExecuteTransactionResponse
import com.calovan.app.jupiter.model.PerpsIncreasePositionRequest
import com.calovan.app.jupiter.model.PerpsLimitOrdersResponse
import com.calovan.app.jupiter.model.PerpsMarketStats
import com.calovan.app.jupiter.model.PerpsPoolInfo
import com.calovan.app.jupiter.model.PerpsPositionsResponse
import com.calovan.app.jupiter.model.PerpsTradesResponse
import com.calovan.app.jupiter.model.PerpsTransactionResponse
import com.calovan.app.jupiter.model.PerpsUpdateLimitOrderRequest
import com.calovan.app.jupiter.model.PerpsUpdateTpslRequest
import com.calovan.app.solana.SolanaProgramIds
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody

/** Jupiter Perpetuals API service routed through the Flare Worker `/perps/v1` proxy. */
class JupiterPerpsService internal constructor(private val api: JupiterApi) {
  suspend fun marketStats(marketMint: String): PerpsMarketStats =
    api.get(listOf("perps", "v1", "market-stats")) { parameter("mint", marketMint) }

  suspend fun poolInfo(mint: String = SolanaProgramIds.SOL_MINT): PerpsPoolInfo =
    api.get(listOf("perps", "v1", "pool-info")) { parameter("mint", mint) }

  suspend fun positions(walletAddress: String): PerpsPositionsResponse =
    api.get(listOf("perps", "v1", "positions")) { parameter("walletAddress", walletAddress) }

  suspend fun limitOrders(walletAddress: String): PerpsLimitOrdersResponse =
    api.get(listOf("perps", "v1", "orders", "limit")) { parameter("walletAddress", walletAddress) }

  suspend fun trades(walletAddress: String): PerpsTradesResponse =
    api.get(listOf("perps", "v1", "trades")) { parameter("walletAddress", walletAddress) }

  suspend fun increasePosition(request: PerpsIncreasePositionRequest): PerpsTransactionResponse =
    api.post(listOf("perps", "v1", "positions", "increase")) {
      setBody(api.json.encodeToString(PerpsIncreasePositionRequest.serializer(), request))
    }

  suspend fun decreasePosition(request: PerpsDecreasePositionRequest): PerpsTransactionResponse =
    api.post(listOf("perps", "v1", "positions", "decrease")) {
      setBody(api.json.encodeToString(PerpsDecreasePositionRequest.serializer(), request))
    }

  suspend fun createLimitOrder(request: PerpsCreateLimitOrderRequest): PerpsTransactionResponse =
    api.post(listOf("perps", "v1", "orders", "limit")) {
      setBody(api.json.encodeToString(PerpsCreateLimitOrderRequest.serializer(), request))
    }

  suspend fun updateLimitOrder(request: PerpsUpdateLimitOrderRequest): PerpsTransactionResponse =
    api.patch(listOf("perps", "v1", "orders", "limit")) {
      setBody(api.json.encodeToString(PerpsUpdateLimitOrderRequest.serializer(), request))
    }

  suspend fun cancelLimitOrder(request: PerpsCancelPositionRequest): PerpsTransactionResponse =
    api.delete(listOf("perps", "v1", "orders", "limit")) {
      setBody(api.json.encodeToString(PerpsCancelPositionRequest.serializer(), request))
    }

  suspend fun createTpsl(request: PerpsCreateTpslRequest): PerpsTransactionResponse =
    api.post(listOf("perps", "v1", "tpsl")) {
      setBody(api.json.encodeToString(PerpsCreateTpslRequest.serializer(), request))
    }

  suspend fun updateTpsl(request: PerpsUpdateTpslRequest): PerpsTransactionResponse =
    api.patch(listOf("perps", "v1", "tpsl")) {
      setBody(api.json.encodeToString(PerpsUpdateTpslRequest.serializer(), request))
    }

  suspend fun cancelTpsl(request: PerpsCancelPositionRequest): PerpsTransactionResponse =
    api.delete(listOf("perps", "v1", "tpsl")) {
      setBody(api.json.encodeToString(PerpsCancelPositionRequest.serializer(), request))
    }

  suspend fun executeTransaction(
    request: PerpsExecuteTransactionRequest,
  ): PerpsExecuteTransactionResponse =
    api.post(listOf("perps", "v1", "transaction", "execute")) {
      setBody(api.json.encodeToString(PerpsExecuteTransactionRequest.serializer(), request))
    }

  companion object {
    const val JLP_POOL_ADDRESS: String = "5BUwFW4nRbftYTDMbgxykoFWqWHPzahFSNAaaaJtVKsq"
  }
}
