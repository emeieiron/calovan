package xyz.mcxross.flare.feature.predictions

import xyz.mcxross.flare.data.SetupNeed
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.model.ActionKind
import xyz.mcxross.flare.venue.model.PredictionEvent
import xyz.mcxross.flare.venue.model.PredictionMarketOption
import xyz.mcxross.flare.venue.model.PredictionMarketStatus
import xyz.mcxross.flare.venue.model.PredictionOrderReceipt
import xyz.mcxross.flare.venue.model.PredictionOrderbook
import xyz.mcxross.flare.venue.model.PredictionOutcomeSide
import xyz.mcxross.flare.venue.model.PredictionPosition

data class PredictionDetailUiState(
  val eventId: String,
  val event: PredictionEvent? = null,
  val selectedMarketId: String? = null,
  val selectedSide: PredictionOutcomeSide = PredictionOutcomeSide.YES,
  val orderbook: PredictionOrderbook? = null,
  val positions: List<PredictionPosition> = emptyList(),
  val loading: Boolean = true,
  val error: String? = null,
  val capabilities: VenueCapabilities = VenueCapabilities.All,
  val setupNeed: SetupNeed? = null,
  val hasWallet: Boolean = true,
  val availableUsd: Double = 0.0,
  /** Whether [availableUsd] has been read from the account yet, rather than defaulting to zero. */
  val balanceKnown: Boolean = false,
  val sheetOpen: Boolean = false,
  val isBuy: Boolean = true,
  val stakeInput: String = "",
  val submitting: Boolean = false,
  val tradeError: String? = null,
  val receipt: PredictionOrderReceipt? = null,
) {
  val selectedMarket: PredictionMarketOption?
    get() = event?.markets?.firstOrNull { it.marketId == selectedMarketId } ?: event?.primaryMarket

  val activePosition: PredictionPosition?
    get() {
      val marketId = selectedMarket?.marketId ?: return null
      return positions.firstOrNull { it.marketId == marketId && it.contracts > 0.0 }
    }

  val sharePriceUsd: Double
    get() {
      val market = selectedMarket ?: return 0.5
      return if (isBuy) {
        if (selectedSide == PredictionOutcomeSide.YES) market.yesPriceUsd else market.noPriceUsd
      } else {
        if (selectedSide == PredictionOutcomeSide.YES) market.sellYesPriceUsd
        else market.sellNoPriceUsd
      }
    }

  val parsedStakeUsd: Double
    get() = stakeInput.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0

  val estimatedContracts: Double
    get() {
      val price = sharePriceUsd
      if (parsedStakeUsd <= 0.0 || price <= 0.0) return 0.0
      return parsedStakeUsd / price
    }

  val estimatedMaxPayoutUsd: Double
    get() = estimatedContracts

  val canTradeSelectedMarket: Boolean
    get() = selectedMarket?.status == PredictionMarketStatus.OPEN

  val actionsUnavailable: String?
    get() = setupNeed?.reason ?: capabilities.unavailableReason(ActionKind.TRADING)

  val needsSetup: Boolean
    get() = setupNeed != null || !hasWallet

  val belowMinimumStake: Boolean
    get() = isBuy && parsedStakeUsd > 0.0 && parsedStakeUsd < MIN_BUY_STAKE_USD

  val exceedsBalance: Boolean
    get() = isBuy && balanceKnown && parsedStakeUsd > availableUsd

  val canSubmit: Boolean
    get() =
      !submitting &&
        canTradeSelectedMarket &&
        actionsUnavailable == null &&
        parsedStakeUsd >= (if (isBuy) MIN_BUY_STAKE_USD else 0.01) &&
        (!isBuy || (balanceKnown && parsedStakeUsd <= availableUsd))

  companion object {
    const val MIN_BUY_STAKE_USD: Double = 5.0
  }
}

sealed interface PredictionDetailIntent {
  data object Retry : PredictionDetailIntent

  data class SelectMarket(val marketId: String) : PredictionDetailIntent

  data class SelectSide(val side: PredictionOutcomeSide) : PredictionDetailIntent

  data class OpenTradeSheet(
    val side: PredictionOutcomeSide,
    val isBuy: Boolean = true,
  ) : PredictionDetailIntent

  data object CloseTradeSheet : PredictionDetailIntent

  data class ChangeStake(val value: String) : PredictionDetailIntent

  data class PresetStake(val amountUsd: Double) : PredictionDetailIntent

  data object SubmitOrder : PredictionDetailIntent

  data object DismissReceipt : PredictionDetailIntent
}
