package xyz.mcxross.flare.data

import kotlinx.coroutines.flow.StateFlow
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.venue.model.PredictionActivityItem
import xyz.mcxross.flare.venue.model.PredictionCategory
import xyz.mcxross.flare.venue.model.PredictionEvent
import xyz.mcxross.flare.venue.model.PredictionOrderReceipt
import xyz.mcxross.flare.venue.model.PredictionOrderRequest
import xyz.mcxross.flare.venue.model.PredictionOrderbook
import xyz.mcxross.flare.venue.model.PredictionPosition

data class PredictionCatalogSnapshot(
  val events: List<PredictionEvent> = emptyList(),
  val category: PredictionCategory = PredictionCategory.ALL,
  val query: String = "",
  val loading: Boolean = false,
  val error: String? = null,
  val stale: Boolean = true,
)

data class PredictionAccountSnapshot(
  val positions: List<PredictionPosition> = emptyList(),
  val history: List<PredictionActivityItem> = emptyList(),
  val loading: Boolean = false,
  val error: String? = null,
  val stale: Boolean = true,
)

/** Exchange-neutral repository for binary & multi-outcome prediction markets. */
interface PredictionsRepository {
  val catalog: StateFlow<PredictionCatalogSnapshot>
  val account: StateFlow<PredictionAccountSnapshot>

  suspend fun refreshEvents(
    category: PredictionCategory = PredictionCategory.ALL,
    query: String = "",
  )

  suspend fun loadEventDetail(eventId: String): PredictionEvent

  suspend fun loadOrderbook(marketId: String): PredictionOrderbook

  suspend fun refreshPositions()

  suspend fun refreshHistory()

  suspend fun placeOrder(
    request: PredictionOrderRequest,
    prompt: VaultPrompt,
  ): PredictionOrderReceipt

  suspend fun closePosition(
    positionId: String,
    minSellPriceUsd: Double? = null,
    prompt: VaultPrompt,
  ): PredictionOrderReceipt

  suspend fun claimPosition(
    positionId: String,
    prompt: VaultPrompt,
  ): PredictionOrderReceipt
}
