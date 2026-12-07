package com.calovan.app.feature.portfolio

import com.calovan.app.data.AccountSnapshot
import com.calovan.app.data.OrderFeeReview
import com.calovan.app.data.PendingTransaction
import com.calovan.app.data.SetupNeed
import com.calovan.app.data.SwapAmountKind
import com.calovan.app.data.WalletProfile
import com.calovan.app.data.formatPrice
import com.calovan.app.store.WithdrawalContinuation
import com.calovan.app.venue.VenueCapabilities
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.NetworkFee
import com.calovan.app.venue.model.Position
import com.calovan.app.venue.model.PredictionPosition
import com.calovan.app.venue.model.Rewards
import com.calovan.app.venue.model.SeriesPoint
import com.calovan.app.venue.model.VaultPosition
import com.calovan.app.venue.model.VaultSummary
import com.calovan.app.venue.model.totalValue

enum class FundingMode {
  DEPOSIT,
  WITHDRAW,
  /** USDC from perpetuals to spot, where the venue keeps them apart. */
  TO_SPOT,
  /** USDC from spot to perpetuals. */
  TO_PERPS,
}

data class SpotHolding(
  val symbol: String,
  val name: String,
  val assetId: String? = null,
  val marketAddress: String? = null,
  val quantity: Double,
  val markPrice: Double,
  val valueUsd: Double,
  val isCollateral: Boolean = false,
  val badge: String? = null,
  val reservedQuantity: Double = 0.0,
)

/** What the portfolio overview's Holdings card shows. */
sealed interface HoldingsPreview {
  data object Loading : HoldingsPreview

  data object NoneHeld : HoldingsPreview

  /** [valueUsd] is null while it isn't known. */
  data class Holding(val symbol: String, val subtitle: String, val valueUsd: Double?) :
    HoldingsPreview
}

data class PortfolioUiState(
  /** What the venue supports; screens hide the rest. */
  val capabilities: VenueCapabilities = VenueCapabilities.All,
  val showsNetworkFees: Boolean = true,
  val feeToken: String = "",
  /** What the wallet still needs when its setup was left for later; its actions wait meanwhile. */
  val setupNeed: SetupNeed? = null,
  /** What the venue calls its reward points, such as Amps. */
  val rewardPointsName: String? = null,
  /** What unlocks a referral code, shown while the venue withholds it. */
  val referralGate: String? = null,
  val profile: WalletProfile = WalletProfile(),
  val marketSymbols: Map<String, String> = emptyMap(),
  val markPrices: Map<String, Double> = emptyMap(),
  val account: AccountSnapshot = AccountSnapshot(),
  val pendingTransactions: List<PendingTransaction> = emptyList(),
  val spotHoldings: List<SpotHolding> = emptyList(),
  val fundingMode: FundingMode? = null,
  val fundingAmount: String = "",
  val primaryUsdcBalance: Double = 0.0,
  val withdrawalDestination: String = "",
  val pendingWithdrawal: WithdrawalContinuation? = null,
  val fundingTransaction: ActionState? = null,
  val fundingNetworkFee: NetworkFee? = null,
  val fundingFeeError: String? = null,
  val fundingSwap: FundingSwapState = FundingSwapState(),
  val managedPositionMarket: String? = null,
  val takeProfitInput: String = "",
  val stopLossInput: String = "",
  val positionTransaction: ActionState? = null,
  /** The position a close is running for. */
  val closingMarket: String? = null,
  /** Set once a close lands, until the screen that asked for it has reacted. */
  val closedMarket: String? = null,
  /** The network fee of the close being confirmed; null until reviewed or where none applies. */
  val closeReview: OrderFeeReview? = null,
  val closeReviewLoading: Boolean = false,
  /** Positions whose close is on its way; each row says so until the network settles it. */
  val closingPositions: Set<String> = emptySet(),
  /** A close that failed after its sheet had gone, said once above the positions. */
  val positionNotice: String? = null,
  /** Exits sent and still settling; saving again waits for them. */
  val exitsSettling: Boolean = false,
  val holdingsError: String? = null,
  /** True where the venue binds a vaults port. */
  val vaultsAvailable: Boolean = true,
  /** True where the venue binds a rewards port. */
  val rewardsAvailable: Boolean = true,
  /** True where the venue binds a predictions repository. */
  val predictionsAvailable: Boolean = false,
  val predictionPositions: List<PredictionPosition> = emptyList(),
  val predictionNotice: String? = null,
  /** Points earned per day, oldest first; empty where the venue keeps no history. */
  val pointsHistory: List<SeriesPoint> = emptyList(),
  val vaultsLoading: Boolean = false,
  val vaultsLoaded: Boolean = false,
  val vaultsError: String? = null,
  val rewardsLoaded: Boolean = false,
  val rewardsError: Boolean = false,
  val rewards: Rewards? = null,
  val vaults: List<VaultSummary> = emptyList(),
  val accountVaults: List<VaultPosition> = emptyList(),
  val busy: Boolean = false,
  val actionError: String? = null,
) {
  val isLive: Boolean
    get() = account.overview != null && !account.stale

  val totalBalance: Double
    get() = account.overview?.totalValue(totalSpotValue) ?: totalSpotValue

  val totalSpotValue: Double
    get() =
      account.overview?.balances?.spot?.totalUsd
        ?: spotHoldings.filterNot { it.isCollateral }.sumOf { it.valueUsd }

  val holdingsPreview: HoldingsPreview
    get() {
      val overview = account.overview
      if (overview == null && account.error == null) return HoldingsPreview.Loading
      val usdc = spotHoldings.filter { it.symbol.equals("USDC", ignoreCase = true) }
      val top = spotHoldings.maxByOrNull { it.valueUsd }
      return when {
        usdc.isNotEmpty() ->
          HoldingsPreview.Holding("USDC", "Spot and trading collateral", usdc.sumOf { it.quantity })
        top != null ->
          HoldingsPreview.Holding(top.symbol, top.name, top.valueUsd.takeIf { top.markPrice > 0 })
        overview != null && !account.stale && !balanceIncomplete -> HoldingsPreview.NoneHeld
        else -> HoldingsPreview.Holding("USDC", "Spot and trading collateral", null)
      }
    }

  val balanceIncomplete: Boolean
    get() =
      account.overview?.balances?.spot == null ||
        holdingsError != null ||
        (account.overview?.vaultEquity == null && accountVaults.isNotEmpty()) ||
        vaultsError != null

  val collateralBalance: Double
    get() = account.overview?.withdrawable ?: 0.0

  /** Spot USDC free to move, where the venue reports spot with the account. */
  val spotUsdc: Double
    get() =
      account.overview
        ?.balances
        ?.spot
        ?.assets
        ?.filter { it.symbol.equals("USDC", ignoreCase = true) }
        ?.sumOf { it.amount } ?: 0.0

  /** Whether USDC can move between perpetuals and spot for this account. */
  val canMovePerpSpot: Boolean
    get() = capabilities.perpSpotTransfer && account.overview?.perpSpotSeparate == true

  /** What [mode] can move now. */
  fun fundingAvailable(mode: FundingMode): Double =
    when (mode) {
      FundingMode.DEPOSIT -> primaryUsdcBalance
      FundingMode.WITHDRAW,
      FundingMode.TO_SPOT -> account.overview?.withdrawable ?: 0.0
      FundingMode.TO_PERPS -> spotUsdc
    }
}

sealed interface PortfolioIntent {
  data class OpenFunding(val mode: FundingMode) : PortfolioIntent

  /** Switches an open transfer between withdrawing and moving USDC between perps and spot. */
  data class SelectFundingMode(val mode: FundingMode) : PortfolioIntent

  data class ChangeFundingAmount(val value: String, val immediate: Boolean = false) :
    PortfolioIntent

  data object SubmitFunding : PortfolioIntent

  data object CloseFunding : PortfolioIntent

  data object BeginFundingSwap : PortfolioIntent

  data class ChangeSwapAmount(val value: String, val kind: SwapAmountKind? = null) : PortfolioIntent

  data object UseMaximumSwap : PortfolioIntent

  data object ConfirmSwap : PortfolioIntent

  data object ConfirmSwapSelfPay : PortfolioIntent

  data object BackFromSwap : PortfolioIntent

  data class ManagePosition(val market: String) : PortfolioIntent

  data object DismissPositionManagement : PortfolioIntent

  /** Reviews the network fee of closing [market] while its confirmation is open. */
  data class PrepareClose(val market: String) : PortfolioIntent

  /** Sells or buys back the whole position in [market] at the market price. */
  data class ClosePosition(val market: String) : PortfolioIntent

  /** The close confirmation was dismissed without closing. */
  data object CancelClose : PortfolioIntent

  /** The screen reacted to [PortfolioUiState.closedMarket]. */
  data object CloseHandled : PortfolioIntent

  data class ChangeTakeProfit(val value: String) : PortfolioIntent

  data class ChangeStopLoss(val value: String) : PortfolioIntent

  data object SubmitTpSl : PortfolioIntent
}

internal fun decimalCharacters(value: String): String =
  value
    .filter { it.isDigit() || it == '.' }
    .let { filtered ->
      val dot = filtered.indexOf('.')
      if (dot < 0) filtered else filtered.take(dot + 1) + filtered.drop(dot + 1).replace(".", "")
    }

/** A saved exit price as the plain number the exit fields edit. */
internal fun exitPriceInput(price: Double?): String =
  price?.let { formatPrice(it).replace(",", "").replace("$", "").trim() }.orEmpty()

/** The exit prices entered that differ from the position's own; null where one is left as it is. */
data class ExitChanges(val takeProfit: String?, val stopLoss: String?) {
  val any: Boolean
    get() = takeProfit != null || stopLoss != null
}

fun exitChanges(
  takeProfitInput: String,
  stopLossInput: String,
  position: Position?,
): ExitChanges =
  ExitChanges(
    takeProfit = changedExit(takeProfitInput, position?.takeProfitTriggerPrice),
    stopLoss = changedExit(stopLossInput, position?.stopLossTriggerPrice),
  )

private fun changedExit(input: String, current: Double?): String? {
  val entered = input.trim().takeIf(String::isNotEmpty) ?: return null
  if (
    current != null && (entered == exitPriceInput(current) || entered.toDoubleOrNull() == current)
  )
    return null
  return entered
}
