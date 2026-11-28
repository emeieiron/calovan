package xyz.mcxross.flare.feature.orders

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.valentinilk.shimmer.shimmer
import org.koin.compose.viewmodel.koinViewModel
import xyz.mcxross.flare.data.formatBalance
import xyz.mcxross.flare.data.formatPercent
import xyz.mcxross.flare.data.formatPrice
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.data.formatRelativeTime
import xyz.mcxross.flare.data.formatSignedBalance
import xyz.mcxross.flare.design.ActionNotice
import xyz.mcxross.flare.design.CompactActionButton
import xyz.mcxross.flare.design.EmptyState
import xyz.mcxross.flare.design.FlareButton
import xyz.mcxross.flare.design.FlareButtonStyle
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareFilterChips
import xyz.mcxross.flare.design.FlareIcons
import xyz.mcxross.flare.design.FlareSegmentedControl
import xyz.mcxross.flare.design.FlareSkeletonBox
import xyz.mcxross.flare.design.FlareTopBar
import xyz.mcxross.flare.design.InstrumentBadge
import xyz.mcxross.flare.design.NoticeTone
import xyz.mcxross.flare.design.UnavailableNotice
import xyz.mcxross.flare.design.rememberFlareShimmer
import xyz.mcxross.flare.design.rememberPlatformSharer
import xyz.mcxross.flare.design.shortAddress
import xyz.mcxross.flare.feature.trade.renderRecapSnapshotPng
import xyz.mcxross.flare.store.SessionRecapEntity
import xyz.mcxross.flare.venue.model.ActionKind
import xyz.mcxross.flare.venue.model.FillDirection
import xyz.mcxross.flare.venue.model.FundMovementKind
import xyz.mcxross.flare.venue.model.FundingPayment
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.OpenOrder
import xyz.mcxross.flare.venue.model.PredictionActivityKind
import xyz.mcxross.flare.venue.model.formatPredictionCents

@Composable
fun OrdersRoute(
  onOpenSetup: () -> Unit,
  modifier: Modifier = Modifier,
  viewModel: OrdersViewModel = koinViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val lifecycleOwner = LocalLifecycleOwner.current
  LaunchedEffect(lifecycleOwner, viewModel) {
    lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      viewModel.followHistoryWhileVisible()
    }
  }
  OrdersScreen(state, viewModel::onIntent, onOpenSetup, modifier)
}

@Composable
fun OrdersScreen(
  state: OrdersUiState,
  onIntent: (OrdersIntent) -> Unit,
  onOpenSetup: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val sharer = rememberPlatformSharer()
  var historySelected by rememberSaveable {
    mutableStateOf(state.section !in listOf(OrdersSection.OPEN, OrdersSection.TWAP))
  }
  Column(
    modifier =
      modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
  ) {
    FlareTopBar("Activity")
    FlareSegmentedControl(
      listOf(false, true),
      historySelected,
      { history ->
        historySelected = history
        onIntent(
          OrdersIntent.SelectSection(if (history) OrdersSection.ORDERS else OrdersSection.OPEN),
        )
      },
      { if (it) "History" else "Open" },
      Modifier.padding(bottom = 12.dp),
    )
    val sections =
      (if (historySelected)
          listOf(
            OrdersSection.ORDERS,
            OrdersSection.TRADES,
            OrdersSection.RECAPS,
            OrdersSection.FUNDING,
            OrdersSection.TRANSFERS,
            OrdersSection.TWAP,
            OrdersSection.PREDICTIONS,
          )
        else listOf(OrdersSection.OPEN, OrdersSection.TWAP))
        .filter {
          (it != OrdersSection.TWAP || state.capabilities.twap) &&
            (it != OrdersSection.PREDICTIONS || state.capabilities.predictions)
        }
    FlareFilterChips(
      labels = sections.map { if (it == OrdersSection.OPEN) "Orders" else it.label },
      selectedIndex = sections.indexOf(state.section).coerceAtLeast(0),
      onSelect = { onIntent(OrdersIntent.SelectSection(sections[it])) },
      modifier = Modifier.padding(bottom = 12.dp),
    )
    val hasReadData =
      when (state.section) {
        OrdersSection.OPEN -> state.account.openOrders.isNotEmpty()
        OrdersSection.TWAP -> state.activeTwaps.isNotEmpty() || state.twapHistory.isNotEmpty()
        OrdersSection.ORDERS -> state.history.orders.isNotEmpty()
        OrdersSection.TRADES -> state.history.trades.isNotEmpty()
        OrdersSection.RECAPS -> state.recaps.isNotEmpty()
        OrdersSection.FUNDING -> state.history.funding.isNotEmpty()
        OrdersSection.TRANSFERS -> state.history.transfers.isNotEmpty()
        OrdersSection.PREDICTIONS -> state.predictionHistory.isNotEmpty()
      }
    state.readAccessError?.let {
      ActionNotice(it, Modifier.padding(bottom = 8.dp), NoticeTone.ALERT)
    }
    if (state.readUnavailable && hasReadData && state.readAccessError == null)
      Text(
        "Last updated earlier",
        Modifier.padding(bottom = 8.dp),
        color = FlareColors.TextTertiary,
        style = MaterialTheme.typography.bodySmall,
      )
    state.error?.let { ActionNotice(it, Modifier.padding(bottom = 12.dp), NoticeTone.ALERT) }
    val actionsUnavailable = state.capabilities.unavailableReason(ActionKind.TRADING)
    val twapUnavailable =
      actionsUnavailable ?: state.capabilities.unavailableReason(ActionKind.TWAP)
    val unavailableNotice =
      when {
        historySelected -> null
        state.section == OrdersSection.TWAP && state.activeTwaps.isNotEmpty() -> twapUnavailable
        state.section == OrdersSection.OPEN && state.account.openOrders.isNotEmpty() ->
          actionsUnavailable
        else -> null
      }
    unavailableNotice?.let {
      UnavailableNotice(it, state.setupNeed, Modifier.padding(bottom = 12.dp))
    }
    if (state.readAccessError != null && !hasReadData) return@Column
    when (state.section) {
      OrdersSection.OPEN ->
        when {
          state.account.openOrders.isNotEmpty() -> {
            Row(
              modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                "${state.account.openOrders.size} open ${if (state.account.openOrders.size == 1) "order" else "orders"}",
                style = MaterialTheme.typography.labelSmall,
                color = FlareColors.TextSecondary,
              )
              CompactActionButton(
                text = "Cancel all",
                positive = false,
                onClick = { onIntent(OrdersIntent.CancelAll) },
                enabled = !state.busy && actionsUnavailable == null,
              )
            }
            state.account.openOrders.forEach { order ->
              val cancelling = state.busy && state.lastCancelOrderId == order.orderId
              val isSpot = order.kind == MarketKind.SPOT || order.marketId in state.spotMarkets
              Row(
                Modifier.fillMaxWidth().padding(vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                Column(Modifier.weight(1f)) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    Text(
                      (state.marketSymbols[order.marketId] ?: shortAddress(order.marketId)),
                      style = MaterialTheme.typography.labelLarge,
                    )
                    if (isSpot) {
                      InstrumentBadge("SPOT")
                    }
                  }
                  OrderConditions(order)
                  Text(
                    openOrderSummary(order),
                    color = FlareColors.TextSecondary,
                    style = MaterialTheme.typography.labelSmall,
                  )
                }
                CompactActionButton(
                  text = if (cancelling) "Cancelling…" else "Cancel",
                  positive = false,
                  onClick = {
                    onIntent(
                      OrdersIntent.Cancel(order.marketId, order.orderId, order.isPositionTpSl),
                    )
                  },
                  enabled = !state.busy && actionsUnavailable == null,
                )
              }
              HorizontalDivider(color = FlareColors.BorderSubtle)
            }
          }
          state.profile.ownerAddress != null || state.profile.apiWalletAddress != null -> {
            if (state.account.stale && !state.readUnavailable) ActivitySkeleton()
            else
              EmptyState(
                title =
                  if (state.account.stale || state.account.error != null) "Orders unavailable"
                  else "No open orders",
                message =
                  if (state.account.stale || state.account.error != null) ""
                  else "Working orders will appear here after submission.",
              )
          }
          else ->
            EmptyState(
              title = "No account orders",
              message = "Connect your account to see orders, trades, and funding in one place.",
              actionLabel = "Connect account",
              onAction = onOpenSetup,
            )
        }
      OrdersSection.TWAP ->
        when {
          (!historySelected && state.activeTwaps.isNotEmpty()) ||
            (historySelected && state.twapHistory.isNotEmpty()) -> {
            if (!historySelected && state.activeTwaps.isNotEmpty()) {
              Text(
                "Active TWAPs",
                style = MaterialTheme.typography.titleSmall,
                color = FlareColors.TextPrimary,
                modifier = Modifier.padding(bottom = 8.dp),
              )
              state.activeTwaps.forEach { twap ->
                val cancelling = state.busy && state.lastCancelTwapId == twap.id
                Row(
                  Modifier.fillMaxWidth().padding(vertical = 12.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                  Column(Modifier.weight(1f)) {
                    Text(
                      state.marketSymbols[twap.marketId] ?: shortAddress(twap.marketId),
                      style = MaterialTheme.typography.labelLarge,
                    )
                    Text(
                      "${if (twap.isBuy) "Buy" else "Sell"} · " +
                        "Interval: ${twap.frequencySeconds}s · Duration: ${twap.durationSeconds / 60}m",
                      color = FlareColors.TextSecondary,
                      style = MaterialTheme.typography.labelSmall,
                    )
                  }
                  CompactActionButton(
                    text = if (cancelling) "Cancelling…" else "Cancel",
                    positive = false,
                    onClick = {
                      onIntent(OrdersIntent.CancelTwap(twap.marketId, twap.id))
                    },
                    enabled = !state.busy && twapUnavailable == null,
                  )
                }
                HorizontalDivider(color = FlareColors.BorderSubtle)
              }
            }
            if (historySelected && state.twapHistory.isNotEmpty()) {
              Text(
                "Past TWAPs",
                style = MaterialTheme.typography.titleSmall,
                color = FlareColors.TextSecondary,
                modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
              )
              state.twapHistory.forEach { twap ->
                Row(
                  Modifier.fillMaxWidth().padding(vertical = 12.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                  Column(Modifier.weight(1f)) {
                    Text(
                      state.marketSymbols[twap.marketId] ?: shortAddress(twap.marketId),
                      style = MaterialTheme.typography.labelLarge,
                    )
                    Text(
                      "${if (twap.isBuy) "Buy" else "Sell"} · Status: ${twap.status}",
                      color = FlareColors.TextSecondary,
                      style = MaterialTheme.typography.labelSmall,
                    )
                  }
                }
                HorizontalDivider(color = FlareColors.BorderSubtle)
              }
            }
          }
          else ->
            EmptyState(
              title = "No TWAP orders",
              message = "TWAP orders execute automatically across regular time intervals.",
            )
        }
      OrdersSection.ORDERS -> {
        if (state.history.orders.isEmpty()) {
          HistoryEmpty(state.history.stale, state.readUnavailable, "No order history")
        } else {
          state.history.orders.forEach { entry ->
            val order = entry.order
            val isSpot = order.kind == MarketKind.SPOT || order.marketId in state.spotMarkets
            Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
              Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    Text(order.direction.ifBlank { if (order.isBuy) "Buy" else "Sell" })
                    if (isSpot) {
                      InstrumentBadge("SPOT")
                    }
                  }
                  Text(
                    "${(state.marketSymbols[order.marketId] ?: shortAddress(order.marketId))} · ${entry.status}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                  )
                  OrderConditions(order)
                  if (order.coversPosition) {
                    Text(
                      "Entire position",
                      style = MaterialTheme.typography.labelSmall,
                      color = FlareColors.TextSecondary,
                    )
                  } else
                    order.originalSize?.let { size ->
                      Text(
                        "${formatQuantity(size)} ordered · ${order.remainingSize?.let { formatQuantity(it) } ?: "—"} remaining",
                        style = MaterialTheme.typography.labelSmall,
                        color = FlareColors.TextSecondary,
                      )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                  Text(order.price?.let(::formatPrice) ?: "Market")
                  Text(
                    formatRelativeTime(order.timeMs),
                    color = FlareColors.TextSecondary,
                    style = MaterialTheme.typography.labelSmall,
                  )
                }
              }
            }
            HorizontalDivider(color = FlareColors.BorderSubtle)
          }
        }
      }
      OrdersSection.TRADES -> {
        if (state.history.trades.isEmpty()) {
          HistoryEmpty(state.history.stale, state.readUnavailable, "No trade history")
        } else {
          state.history.trades.forEach { trade ->
            val isSpot = trade.kind == MarketKind.SPOT || trade.marketId in state.spotMarkets
            Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
              Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    Text(fillLabel(trade.direction, trade.action))
                    if (isSpot) {
                      InstrumentBadge("SPOT")
                    }
                  }
                  Text(
                    "${(state.marketSymbols[trade.marketId] ?: shortAddress(trade.marketId))} · ${formatQuantity(trade.size)} @ ${formatPrice(trade.price)}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                  )
                }
                Column(horizontalAlignment = Alignment.End) {
                  if (trade.realizedPnl != 0.0)
                    Text(
                      signedAmount(trade.realizedPnl),
                      color =
                        if (trade.realizedPnl > 0) FlareColors.Positive else FlareColors.Negative,
                      style = MaterialTheme.typography.labelMedium,
                    )
                  Text(
                    formatRelativeTime(trade.timeMs),
                    color = FlareColors.TextSecondary,
                    style = MaterialTheme.typography.labelSmall,
                  )
                }
              }
            }
            HorizontalDivider(color = FlareColors.BorderSubtle)
          }
        }
      }
      OrdersSection.RECAPS -> {
        if (state.recaps.isEmpty()) {
          EmptyState(
            title = "No recaps yet",
            message = "Closed trades and live rooms will leave compact, shareable recaps here.",
          )
        } else {
          state.recaps.forEach { recap ->
            RecapRow(
              recap = recap,
              onShare = {
                val card = buildRecapSharePayload(recap)
                val png =
                  renderRecapSnapshotPng(
                    eyebrow = card.eyebrow,
                    symbol = recap.symbol,
                    badge = card.badge,
                    isPositive = card.isPositive,
                    headline = card.headline,
                    metrics = card.metrics,
                    footer = card.footer,
                  )
                sharer.shareImage(
                  subject = "${recap.symbol} recap",
                  text = "${recap.symbol} ${card.badge} · ${card.headline}",
                  pngBytes = png,
                  fileName = "flare-recap-${recap.symbol.lowercase()}.png",
                )
              },
            )
            HorizontalDivider(color = FlareColors.BorderSubtle)
          }
        }
      }
      OrdersSection.FUNDING -> {
        if (state.history.funding.isEmpty()) {
          HistoryEmpty(state.history.stale, state.readUnavailable, "No funding history")
        } else {
          state.history.funding.forEach { payment ->
            Row(
              Modifier.fillMaxWidth().padding(vertical = 14.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(Modifier.weight(1f)) {
                Text(fundingLabel(payment))
                Text(
                  "${state.marketSymbols[payment.marketId] ?: shortAddress(payment.marketId)} · ${formatQuantity(payment.size)}",
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  style = MaterialTheme.typography.labelSmall,
                )
              }
              Column(horizontalAlignment = Alignment.End) {
                Text(
                  signedAmount(payment.amount),
                  color = if (payment.amount >= 0) FlareColors.Positive else FlareColors.Negative,
                )
                Text(
                  formatRelativeTime(payment.timeMs),
                  color = FlareColors.TextSecondary,
                  style = MaterialTheme.typography.labelSmall,
                )
              }
            }
            HorizontalDivider(color = FlareColors.BorderSubtle)
          }
        }
      }
      OrdersSection.TRANSFERS -> {
        if (state.history.transfers.isEmpty()) {
          HistoryEmpty(state.history.stale, state.readUnavailable, "No transfer history")
        } else {
          state.history.transfers.forEach { transfer ->
            val incoming = transfer.kind.incoming
            Row(
              Modifier.fillMaxWidth().padding(vertical = 14.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(Modifier.weight(1f)) {
                Text(fundMovementLabel(transfer.kind))
                Text(
                  "${transfer.assetSymbol} · ${transfer.status.replaceFirstChar { it.uppercase() }}" +
                    (transfer.reference?.let { " · ${shortAddress(it)}" } ?: ""),
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  style = MaterialTheme.typography.labelSmall,
                )
              }
              Column(horizontalAlignment = Alignment.End) {
                Text(
                  (if (incoming) "+" else "-") + formatBalance(transfer.amount),
                  color = if (incoming) FlareColors.Positive else FlareColors.Negative,
                )
                if (transfer.timeMs > 0) {
                  Text(
                    formatRelativeTime(transfer.timeMs),
                    color = FlareColors.TextSecondary,
                    style = MaterialTheme.typography.labelSmall,
                  )
                }
              }
            }
            HorizontalDivider(color = FlareColors.BorderSubtle)
          }
        }
      }
      OrdersSection.PREDICTIONS -> {
        if (state.predictionHistory.isEmpty()) {
          HistoryEmpty(state.history.stale, state.readUnavailable, "No prediction activity")
        } else {
          state.predictionHistory.forEach { item ->
            Row(
              Modifier.fillMaxWidth().padding(vertical = 14.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(
                    "${item.kind.label} ${item.side.label}",
                    style = MaterialTheme.typography.labelLarge,
                    color = FlareColors.TextPrimary,
                  )
                  InstrumentBadge("PREDICTION")
                }
                Text(
                  item.eventTitle,
                  style = MaterialTheme.typography.bodySmall,
                  color = FlareColors.TextSecondary,
                  maxLines = 1,
                )
                Text(
                  "${formatQuantity(item.contracts)} shares @ ${formatPredictionCents(item.priceUsd)}",
                  style = MaterialTheme.typography.labelSmall,
                  color = FlareColors.TextTertiary,
                )
              }
              Column(horizontalAlignment = Alignment.End) {
                val pnl = item.realizedPnlUsd
                val displayValue =
                  when {
                    item.kind == PredictionActivityKind.CLAIM ||
                      item.kind == PredictionActivityKind.PAYOUT ->
                      "+${formatBalance(item.amountUsd)}"
                    pnl != null -> (if (pnl >= 0) "+" else "") + formatBalance(pnl)
                    else -> formatBalance(item.amountUsd)
                  }
                val color =
                  when {
                    item.kind == PredictionActivityKind.CLAIM ||
                      item.kind == PredictionActivityKind.PAYOUT -> FlareColors.Positive
                    pnl != null -> if (pnl >= 0) FlareColors.Positive else FlareColors.Negative
                    else -> FlareColors.TextPrimary
                  }
                Text(displayValue, color = color, style = MaterialTheme.typography.labelLarge)
                if (item.timestampMs > 0) {
                  Text(
                    formatRelativeTime(item.timestampMs),
                    color = FlareColors.TextSecondary,
                    style = MaterialTheme.typography.labelSmall,
                  )
                }
              }
            }
            HorizontalDivider(color = FlareColors.BorderSubtle)
          }
        }
      }
    }
    val canLoadMore =
      when (state.section) {
        OrdersSection.OPEN,
        OrdersSection.TWAP,
        OrdersSection.RECAPS,
        OrdersSection.PREDICTIONS -> false
        OrdersSection.ORDERS -> state.history.ordersHasMore
        OrdersSection.TRADES -> state.history.tradesHasMore
        OrdersSection.FUNDING -> state.history.fundingHasMore
        OrdersSection.TRANSFERS -> state.history.transfersHasMore
      }
    if (canLoadMore) {
      FlareButton(
        text = "Load more",
        working = state.history.loadingMore,
        onClick = { onIntent(OrdersIntent.LoadMore) },
        modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
        enabled = !state.busy && !state.history.loadingMore,
        style = FlareButtonStyle.OUTLINE,
      )
    }
  }
}

@Composable
private fun HistoryEmpty(stale: Boolean, unavailable: Boolean, title: String) {
  if (stale && !unavailable) ActivitySkeleton()
  else
    EmptyState(
      title = if (stale) "History unavailable" else title,
      message = if (stale) "" else "Completed account activity will appear here.",
    )
}

@Composable
private fun ActivitySkeleton() {
  Column(
    Modifier.fillMaxWidth().shimmer(rememberFlareShimmer()).semantics {
      contentDescription = "Loading activity"
    },
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    repeat(3) { FlareSkeletonBox(Modifier.fillMaxWidth().height(48.dp)) }
  }
}

/**
 * An open order's side, size and prices, as its row reads: `Sell 0.01 · at market · trigger
 * $35,000.00`.
 */
fun openOrderSummary(order: OpenOrder): String = buildList {
  add(
    "${if (order.isBuy) "Buy" else "Sell"} " +
      if (order.coversPosition) "entire position"
      else order.remainingSize?.let { formatQuantity(it) } ?: "—",
  )
  add(order.price?.let { "at ${formatPrice(it)}" } ?: "at market")
  order.triggerPrice?.let { add("trigger ${formatPrice(it)}") }
}
  .joinToString(" · ")

private fun signedAmount(value: Double): String =
  (if (value > 0) "+" else "") + formatBalance(value)

private fun fillLabel(direction: FillDirection, action: String): String =
  when (direction) {
    FillDirection.OPEN_LONG -> "Opened long"
    FillDirection.CLOSE_LONG -> "Closed long"
    FillDirection.OPEN_SHORT -> "Opened short"
    FillDirection.CLOSE_SHORT -> "Closed short"
    FillDirection.OTHER -> action.ifBlank { "Fill" }
  }

internal fun fundingLabel(payment: FundingPayment): String =
  if (payment.direction == FillDirection.OTHER) payment.action.ifBlank { "Funding payment" }
  else fillLabel(payment.direction, payment.action)

private fun fundMovementLabel(kind: FundMovementKind): String =
  when (kind) {
    FundMovementKind.DEPOSIT -> "Deposit"
    FundMovementKind.WITHDRAWAL -> "Withdrawal"
    FundMovementKind.TRANSFER_IN -> "Transfer in"
    FundMovementKind.TRANSFER_OUT -> "Transfer out"
    FundMovementKind.VAULT_DEPOSIT -> "Vault deposit"
    FundMovementKind.VAULT_WITHDRAWAL -> "Vault withdrawal"
    FundMovementKind.REWARD -> "Reward"
  }

@Composable
private fun OrderConditions(order: OpenOrder) {
  val conditions = openOrderConditions(order)
  if (conditions.isNotEmpty())
    Text(
      conditions,
      style = MaterialTheme.typography.labelSmall,
      color = FlareColors.TextSecondary,
    )
}

/** An order's kind, attached exits and flags, as its row reads: `stop market · Reduce only`. */
fun openOrderConditions(order: OpenOrder): String = buildList {
  order.orderType.takeIf { it.isNotBlank() }?.let { add(it.lowercase().replace('_', ' ')) }
  order.takeProfit?.let { add("TP ${formatPrice(it.triggerPrice)}") }
  order.stopLoss?.let { add("SL ${formatPrice(it.triggerPrice)}") }
  if (order.reduceOnly) add("Reduce only")
}
  .joinToString(" · ")

private data class RecapSharePayload(
  val eyebrow: String,
  val badge: String,
  val isPositive: Boolean,
  val headline: String,
  val metrics: List<Pair<String, String>>,
  val footer: String,
)

private fun buildRecapSharePayload(recap: SessionRecapEntity): RecapSharePayload {
  if (recap.kind == "ROOM") {
    val dur = recap.durationSeconds ?: 0L
    val mins = dur / 60L
    val secs = dur % 60L
    val durText = if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
    return RecapSharePayload(
      eyebrow = "FLARE ROOM RECAP",
      badge = "ROOM ${recap.roomCode.orEmpty()}".trim(),
      isPositive = true,
      headline = durText,
      metrics =
        listOf(
          "Participants" to "${recap.participantCount ?: 1}",
          "Drawings" to "${recap.drawingCount ?: 0}",
          "Market" to recap.symbol,
        ),
      footer = recap.roomCode?.let { "live.mcxross.xyz/r/$it" } ?: "live.mcxross.xyz",
    )
  }
  val side = recap.side ?: "LONG"
  val badge = buildString {
    append(side)
    recap.leverage?.takeIf { it > 1 }?.let { append(" ${it}×") }
  }
  val pnl = recap.pnlUsd
  val isPos = (pnl ?: 0.0) >= 0.0
  val headline =
    when {
      pnl != null -> formatSignedBalance(pnl)
      recap.entryPrice != null -> formatPrice(recap.entryPrice)
      else -> recap.symbol
    }
  val metrics = buildList {
    recap.entryPrice?.let { add("Entry" to formatPrice(it)) }
    recap.exitPrice?.let { add("Exit" to formatPrice(it)) }
    recap.roePercent?.let {
      add("ROE" to "${if (it >= 0.0) "+" else "−"}${formatPercent(it)}")
    }
    recap.sizeLabel?.takeIf { it.isNotBlank() }?.let { add("Size" to it) }
  }
  return RecapSharePayload(
    eyebrow = if (pnl != null) "FLARE TRADE RECAP" else "FLARE EXECUTION",
    badge = badge,
    isPositive = isPos,
    headline = headline,
    metrics = metrics,
    footer = recap.roomCode?.let { "live.mcxross.xyz/r/$it" } ?: "flare.mcxross.xyz",
  )
}

@Composable
private fun RecapRow(
  recap: SessionRecapEntity,
  onShare: () -> Unit,
) {
  val isRoom = recap.kind == "ROOM"
  val pnl = recap.pnlUsd
  Row(
    Modifier.fillMaxWidth().padding(vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(recap.symbol, style = MaterialTheme.typography.labelLarge)
        InstrumentBadge(
          if (isRoom) "ROOM ${recap.roomCode.orEmpty()}".trim()
          else
            buildString {
              append(recap.side ?: "TRADE")
              recap.leverage?.takeIf { it > 1 }?.let { append(" ${it}×") }
            },
        )
      }
      val subtitle =
        if (isRoom) {
          val dur = recap.durationSeconds ?: 0L
          val durText = if (dur >= 60L) "${dur / 60L}m ${dur % 60L}s" else "${dur}s"
          "${recap.participantCount ?: 1} members · ${recap.drawingCount ?: 0} drawings · $durText"
        } else {
          buildList {
              recap.sizeLabel?.takeIf { it.isNotBlank() }?.let(::add)
              recap.entryPrice?.let { add("entry ${formatPrice(it)}") }
              recap.exitPrice?.let { add("exit ${formatPrice(it)}") }
            }
            .joinToString(" · ")
        }
      if (subtitle.isNotBlank()) {
        Text(
          subtitle,
          style = MaterialTheme.typography.labelSmall,
          color = FlareColors.TextSecondary,
          maxLines = 1,
        )
      }
    }
    Column(horizontalAlignment = Alignment.End) {
      if (pnl != null) {
        Text(
          formatSignedBalance(pnl),
          color = if (pnl >= 0.0) FlareColors.Positive else FlareColors.Negative,
          style = MaterialTheme.typography.labelLarge,
        )
      }
      Text(
        formatRelativeTime(recap.createdAtMs),
        style = MaterialTheme.typography.labelSmall,
        color = FlareColors.TextTertiary,
      )
    }
    IconButton(onClick = onShare, modifier = Modifier.size(36.dp)) {
      Icon(
        FlareIcons.Share,
        contentDescription = "Share recap card",
        modifier = Modifier.size(16.dp),
        tint = FlareColors.TextSecondary,
      )
    }
  }
}
