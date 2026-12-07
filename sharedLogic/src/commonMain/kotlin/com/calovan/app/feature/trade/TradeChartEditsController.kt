package com.calovan.app.feature.trade

import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.AccountRepository
import com.calovan.app.data.CreatePriceAlertResult
import com.calovan.app.data.FeePayment
import com.calovan.app.data.PriceAlertMonitor
import com.calovan.app.data.TradingRepository
import com.calovan.app.data.formatQuantity
import com.calovan.app.design.actionFailure
import com.calovan.app.security.VaultPrompt
import com.calovan.app.security.isAuthorizationCancelled
import com.calovan.app.store.AppPreferences
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.OpenOrder
import com.calovan.app.venue.model.OrderRequest
import com.calovan.app.venue.model.OrderSide
import com.calovan.app.venue.model.OrderType
import com.calovan.app.venue.model.TradeAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class TradeChartEditsController(
  private val trading: TradingRepository,
  private val accounts: AccountRepository,
  private val preferences: AppPreferences,
  private val priceAlertMonitor: PriceAlertMonitor?,
  private val scope: CoroutineScope,
  private val mutableUiState: MutableStateFlow<TradeUiState>,
) {
  fun applyRiskUsd(side: OrderSide, riskUsd: Double) {
    val state = mutableUiState.value
    val quote = state.quote ?: return
    val entry = state.entryPrice(side)?.toDoubleOrNull() ?: return
    val stop = state.stopLossInput.toDoubleOrNull() ?: return
    val maxSize =
      state.quoteBalance
        ?.takeIf { it > 0.0 }
        ?.let { avail ->
          (avail * state.leverage.coerceAtLeast(1)) / entry
        }
    val computed =
      computeRiskBasedSize(
        entryPrice = entry,
        stopPrice = stop,
        side = side,
        riskUsd = riskUsd,
        sizeDecimals = quote.market.sizeDecimals,
        maxSize = maxSize,
      ) ?: return
    mutableUiState.update { it.copy(sizeInput = computed, orderError = null) }
  }

  fun createPriceAlert(targetPrice: Double, notifyRoom: Boolean) {
    val monitor = priceAlertMonitor ?: return
    val quote = mutableUiState.value.quote ?: return
    if (mutableUiState.value.alertBusy) return
    if (!targetPrice.isFinite() || targetPrice <= 0.0) return
    val roomId = mutableUiState.value.room?.roomId
    scope.launch {
      mutableUiState.update { it.copy(alertBusy = true, alertError = null) }
      val outcome = runSuspendCatching {
        monitor.createAlert(
          marketId = quote.market.id,
          symbol = quote.market.symbol,
          targetPrice = targetPrice,
          currentMarkPrice = quote.markPrice,
          notifyRoom = notifyRoom && roomId != null,
          roomId = roomId,
        )
      }
        .getOrNull()
      when (outcome) {
        is CreatePriceAlertResult.Created ->
          mutableUiState.update {
            it.copy(
              alertBusy = false,
              alertError = null,
              alertCreatedSeq = it.alertCreatedSeq + 1,
            )
          }
        is CreatePriceAlertResult.LimitReached ->
          mutableUiState.update {
            it.copy(
              alertBusy = false,
              maxActiveAlerts = outcome.maxActiveAlerts,
              alertError = outcome.message,
            )
          }
        is CreatePriceAlertResult.Duplicate ->
          mutableUiState.update { it.copy(alertBusy = false, alertError = outcome.message) }
        is CreatePriceAlertResult.RateLimited ->
          mutableUiState.update { it.copy(alertBusy = false, alertError = outcome.message) }
        null ->
          mutableUiState.update {
            it.copy(alertBusy = false, alertError = "Couldn't save alert. Try again.")
          }
      }
    }
  }

  fun deletePriceAlert(alertId: String) {
    val monitor = priceAlertMonitor ?: return
    mutableUiState.update { it.copy(alertError = null) }
    scope.launch { runSuspendCatching { monitor.deleteAlert(alertId) } }
  }

  fun updatePositionTpSlFromChart(takeProfit: Double?, stopLoss: Double?) {
    val state = mutableUiState.value
    if (state.chartPositionBusy) return
    val quote = state.quote ?: return
    val position = state.activePosition ?: return
    val finalTp = takeProfit ?: position.takeProfitTriggerPrice
    val finalSl = stopLoss ?: position.stopLossTriggerPrice
    if (finalTp == null && finalSl == null) return
    val tpStr = takeProfit?.let { formatEditablePrice(it, quote.market.priceDecimals) }
    val slStr = stopLoss?.let { formatEditablePrice(it, quote.market.priceDecimals) }
    val checkMsg = quote.market.rules.checkExitPrices(tpStr, slStr)
    if (checkMsg != null) {
      mutableUiState.update { it.copy(chartPositionNotice = checkMsg) }
      return
    }
    scope.launch {
      mutableUiState.update { it.copy(chartPositionBusy = true, chartPositionNotice = null) }
      runSuspendCatching {
        val subaccount =
          accounts.snapshot.value.account
            ?: preferences.values.first().selectedSubaccount
            ?: error("Complete account setup")
        val prompt = VaultPrompt("Update position exits", "Confirm your identity")
        trading.confirmedAction(prompt) {
          accounts.refresh()
          var terminal: ActionState? = null
          trading
            .execute(
              TradeAction.SetPositionTpSl(
                account = subaccount,
                market = quote.market,
                takeProfitTrigger = tpStr,
                takeProfitLimit = tpStr,
                stopLossTrigger = slStr,
                stopLossLimit = slStr,
              ),
              prompt = prompt,
              feePayment = FeePayment.WALLET_FALLBACK,
            )
            .collect { terminal = it }
          val outcome = terminal
          if (outcome is ActionState.Failed) error(outcome.message)
          accounts.refresh()
        }
      }
        .onSuccess {
          mutableUiState.update {
            it.copy(chartPositionBusy = false, chartPositionNotice = "Exits updated.")
          }
        }
        .onFailure { err ->
          mutableUiState.update {
            it.copy(
              chartPositionBusy = false,
              chartPositionNotice =
                if (err.isAuthorizationCancelled()) null
                else actionFailure(err.message, "Exits weren’t updated."),
            )
          }
        }
    }
  }

  fun replaceLimitOrderFromChart(order: OpenOrder, newPrice: Double) {
    val state = mutableUiState.value
    if (state.chartPositionBusy) return
    val quote = state.quote ?: return
    if (!newPrice.isFinite() || newPrice <= 0.0 || order.isPositionTpSl || order.reduceOnly) return
    val rawSize = order.remainingSize ?: order.originalSize ?: return
    val sizeStr = formatQuantity(rawSize, quote.market.sizeDecimals)
    val priceStr = formatEditablePrice(newPrice, quote.market.priceDecimals)
    val side = if (order.isBuy) OrderSide.BUY else OrderSide.SELL
    val check =
      quote.market.rules.check(
        OrderRequest(
          marketId = quote.market.id,
          side = side,
          type = OrderType.LIMIT,
          size = sizeStr,
          price = priceStr,
          slippageBps = state.slippageBps,
        ),
        state.marketDetails.orderBook,
      )
    val checkedOrder =
      (check as? com.calovan.app.venue.model.OrderCheck.Valid)?.order
        ?: run {
          val reason =
            (check as? com.calovan.app.venue.model.OrderCheck.Invalid)?.errors?.firstOrNull()
          mutableUiState.update {
            it.copy(chartPositionNotice = reason ?: "Invalid limit price for market rules.")
          }
          return
        }
    scope.launch {
      mutableUiState.update { it.copy(chartPositionBusy = true, chartPositionNotice = null) }
      runSuspendCatching {
        val subaccount =
          accounts.snapshot.value.account
            ?: preferences.values.first().selectedSubaccount
            ?: error("Complete account setup")
        val prompt = VaultPrompt("Move limit order", "Confirm your identity")
        trading.confirmedAction(prompt) {
          accounts.refresh()
          var cancelTerminal: ActionState? = null
          trading
            .execute(
              TradeAction.CancelOrder(
                account = subaccount,
                marketId = quote.market.id,
                orderId = order.orderId,
                kind = quote.market.kind,
              ),
              prompt = prompt,
              feePayment = FeePayment.WALLET_FALLBACK,
            )
            .collect { cancelTerminal = it }
          if (cancelTerminal is ActionState.Failed) {
            error((cancelTerminal as ActionState.Failed).message)
          }
          var placeTerminal: ActionState? = null
          trading
            .execute(
              TradeAction.PlaceOrder(subaccount, quote.market, checkedOrder),
              prompt = prompt,
              feePayment = FeePayment.WALLET_FALLBACK,
            )
            .collect { placeTerminal = it }
          if (placeTerminal is ActionState.Failed) {
            error((placeTerminal as ActionState.Failed).message)
          }
          accounts.refresh()
        }
      }
        .onSuccess {
          mutableUiState.update {
            it.copy(chartPositionBusy = false, chartPositionNotice = "Order moved to $priceStr.")
          }
        }
        .onFailure { err ->
          mutableUiState.update {
            it.copy(
              chartPositionBusy = false,
              chartPositionNotice =
                if (err.isAuthorizationCancelled()) null
                else actionFailure(err.message, "Order wasn’t moved."),
            )
          }
        }
    }
  }
}
