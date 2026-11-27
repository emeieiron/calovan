package xyz.mcxross.flare.feature.portfolio

import xyz.mcxross.flare.data.AccountSnapshot
import xyz.mcxross.flare.data.OrderFeeReview
import xyz.mcxross.flare.data.PendingTransaction
import xyz.mcxross.flare.data.SetupNeed
import xyz.mcxross.flare.data.SwapAmountKind
import xyz.mcxross.flare.data.WalletProfile
import xyz.mcxross.flare.data.formatPrice
import xyz.mcxross.flare.store.WithdrawalContinuation
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.NetworkFee
import xyz.mcxross.flare.venue.model.PortfolioChartRange
import xyz.mcxross.flare.venue.model.PortfolioMetric
import xyz.mcxross.flare.venue.model.Position
import xyz.mcxross.flare.venue.model.PredictionPosition
import xyz.mcxross.flare.venue.model.Rewards
import xyz.mcxross.flare.venue.model.SeriesPoint
import xyz.mcxross.flare.venue.model.VaultCollateral
import xyz.mcxross.flare.venue.model.VaultPosition
import xyz.mcxross.flare.venue.model.VaultSummary

enum class FundingMode {
  DEPOSIT,
  WITHDRAW,
  /** USDC from perpetuals to spot, where the venue keeps them apart. */
  TO_SPOT,
  /** USDC from spot to perpetuals. */
  TO_PERPS,
}

enum class VaultActionMode {
  DEPOSIT,
  REDEEM,
  /** Put the stake to work as margin. */
  PLEDGE,
  /** Take it back out of margin. */
  RELEASE,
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
  val chartPoints: List<SeriesPoint> = emptyList(),
  val chartRange: PortfolioChartRange = PortfolioChartRange.DAY_1,
  val chartMetric: PortfolioMetric = PortfolioMetric.EQUITY,
  val chartLoading: Boolean = false,
  val chartLoaded: Boolean = false,
  val historyVisible: Boolean = false,
  val chartError: String? = null,
  val holdingsError: String? = null,
  /** True where the venue binds a vaults port. */
  val vaultsAvailable: Boolean = true,
  /** True where the venue binds a rewards port. */
  val rewardsAvailable: Boolean = true,
  /** True where the venue binds a predictions repository. */
  val predictionsAvailable: Boolean = false,
  val predictionPositions: List<PredictionPosition> = emptyList(),
  val closingPredictionIds: Set<String> = emptySet(),
  val claimingPredictionIds: Set<String> = emptySet(),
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
  val selectedVault: VaultSummary? = null,
  val vaultAction: VaultActionMode? = null,
  /** The inspected vault's shares as margin, where the venue takes them. See [collateralFor]. */
  val vaultCollateral: VaultCollateral? = null,
  /** Which vault [vaultCollateral] was read for. */
  val vaultCollateralAddress: String? = null,
  val vaultAmountInput: String = "",
  val vaultTransaction: ActionState? = null,
  val busy: Boolean = false,
  val actionError: String? = null,
) {
  val isLive: Boolean
    get() = account.overview != null && !account.stale

  val totalBalance: Double
    get() {
      val perpEquity = account.overview?.equity ?: 0.0
      val spotAssetsValue = totalSpotValue
      val vaultAssetsValue = account.overview?.vaultEquity ?: 0.0
      // Spot value that also backs perpetuals is already in the perpetuals equity.
      val shared = account.overview?.balances?.sharedWithEquity ?: 0.0
      return perpEquity + spotAssetsValue + vaultAssetsValue - shared
    }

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

  /** This vault's shares as margin, or null while the only reading in hand is another vault's. */
  fun collateralFor(vaultAddress: String): VaultCollateral? = vaultCollateral?.takeIf {
    vaultCollateralAddress == vaultAddress
  }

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
  data object Refresh : PortfolioIntent

  data class SetHistoryVisible(val visible: Boolean) : PortfolioIntent

  data class SelectChartRange(val range: PortfolioChartRange) : PortfolioIntent

  data class SelectChartMetric(val metric: PortfolioMetric) : PortfolioIntent

  data class OpenFunding(val mode: FundingMode) : PortfolioIntent

  data class ChangeWithdrawalDestination(val value: String) : PortfolioIntent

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

  data object RefreshFundingWallet : PortfolioIntent

  data object ReconcileSwap : PortfolioIntent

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

  data class OpenVaultAction(val vault: VaultSummary, val mode: VaultActionMode) : PortfolioIntent

  data class ChangeVaultAmount(val value: String) : PortfolioIntent

  data object SubmitVaultAction : PortfolioIntent

  data object DismissVaultAction : PortfolioIntent

  data object RefreshVaults : PortfolioIntent

  /** Reads how much of [vaultAddress] may be pledged as margin, and how much already is. */
  data class InspectVaultCollateral(val vaultAddress: String) : PortfolioIntent

  data class ClosePrediction(val positionId: String) : PortfolioIntent

  data class ClaimPrediction(val positionId: String) : PortfolioIntent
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
internal data class ExitChanges(val takeProfit: String?, val stopLoss: String?) {
  val any: Boolean
    get() = takeProfit != null || stopLoss != null
}

internal fun exitChanges(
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
