package xyz.mcxross.flare.jupiter.api

import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import xyz.mcxross.flare.jupiter.model.PerpsCancelPositionRequest
import xyz.mcxross.flare.jupiter.model.PerpsCreateLimitOrderRequest
import xyz.mcxross.flare.jupiter.model.PerpsCreateTpslRequest
import xyz.mcxross.flare.jupiter.model.PerpsDecreasePositionRequest
import xyz.mcxross.flare.jupiter.model.PerpsExecuteTransactionRequest
import xyz.mcxross.flare.jupiter.model.PerpsExecuteTransactionResponse
import xyz.mcxross.flare.jupiter.model.PerpsIncreasePositionRequest
import xyz.mcxross.flare.jupiter.model.PerpsLimitOrdersResponse
import xyz.mcxross.flare.jupiter.model.PerpsMarketStats
import xyz.mcxross.flare.jupiter.model.PerpsPoolInfo
import xyz.mcxross.flare.jupiter.model.PerpsPositionsResponse
import xyz.mcxross.flare.jupiter.model.PerpsTradesResponse
import xyz.mcxross.flare.jupiter.model.PerpsTransactionResponse
import xyz.mcxross.flare.jupiter.model.PerpsUpdateLimitOrderRequest
import xyz.mcxross.flare.jupiter.model.PerpsUpdateTpslRequest
import xyz.mcxross.flare.jupiter.solana.SolanaProgramIds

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
