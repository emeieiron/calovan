package com.calovan.app.feature.orders

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calovan.app.data.formatBalance
import com.calovan.app.data.formatPrice
import com.calovan.app.data.formatQuantity
import com.calovan.app.data.formatSignedBalance
import com.calovan.app.design.ActionNotice
import com.calovan.app.design.BackBar
import com.calovan.app.design.EmptyState
import com.calovan.app.design.CalovanChip
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.InstrumentBadge
import com.calovan.app.design.NoticeTone

@Composable
fun UnifiedOrdersScreen(
  viewModel: UnifiedOrdersViewModel,
  onOpenTrade: (canonicalId: String?, venueId: String, marketId: String) -> Unit,
  modifier: Modifier = Modifier,
  onBack: (() -> Unit)? = null,
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val sections =
    listOf(
      OrdersSection.OPEN to "Open",
      OrdersSection.ORDERS to "Orders",
      OrdersSection.TRADES to "Trades",
      OrdersSection.FUNDING to "Funding",
      OrdersSection.TRANSFERS to "Transfers",
    )

  Column(modifier = modifier.fillMaxSize().background(CalovanColors.Canvas)) {
    if (onBack != null) {
      BackBar(title = "Activity", onBack = onBack)
    }
    Column(
      modifier =
        Modifier.weight(1f)
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 24.dp, vertical = if (onBack != null) 8.dp else 16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      if (onBack == null) {
        Text("Activity", style = MaterialTheme.typography.headlineLarge)
      }

      if (state.availableVenues.size > 1) {
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          CalovanChip(
            text = "All venues",
            selected = state.selectedVenueFilter == null,
            onClick = { viewModel.selectVenueFilter(null) },
          )
          state.availableVenues.forEach { venue ->
            CalovanChip(
              text = venue.descriptor.displayName,
              selected = state.selectedVenueFilter == venue.venueId,
              onClick = { viewModel.selectVenueFilter(venue.venueId) },
            )
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        sections.forEach { (section, label) ->
          CalovanChip(
            text = label,
            selected = state.selectedSection == section,
            onClick = { viewModel.selectSection(section) },
          )
        }
      }

      state.error?.let { ActionNotice(it, tone = NoticeTone.ALERT) }

      when (state.selectedSection) {
        OrdersSection.OPEN -> {
          if (state.openOrders.isEmpty()) {
            EmptyState(
              title = "No open orders",
              message =
                "Active limit and trigger orders across your configured venues appear here.",
            )
          } else {
            state.openOrders.forEach { item ->
              val cancelling = item.cancelKey in state.cancellingKeys
              Row(
                modifier =
                  Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CalovanColors.Surface)
                    .border(BorderStroke(1.dp, CalovanColors.BorderSubtle), RoundedCornerShape(16.dp))
                    .clickable { onOpenTrade(item.canonicalId, item.venueId, item.order.marketId) }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    Text(item.symbol, style = MaterialTheme.typography.titleMedium)
                    Text(
                      if (item.order.isBuy) "Buy" else "Sell",
                      style = MaterialTheme.typography.labelSmall,
                      color = if (item.order.isBuy) CalovanColors.Positive else CalovanColors.Negative,
                    )
                    InstrumentBadge(item.venueDisplayName)
                  }
                  val priceText =
                    item.order.price?.let(::formatPrice)
                      ?: item.order.triggerPrice?.let { "Trigger ${formatPrice(it)}" }
                      ?: "Market"
                  val sizeText =
                    item.order.remainingSize?.let { " · ${formatQuantity(it, 4)}" }.orEmpty()
                  Text(
                    "$priceText$sizeText",
                    style = MaterialTheme.typography.bodySmall,
                    color = CalovanColors.TextSecondary,
                  )
                }
                Box(
                  modifier =
                    Modifier.clip(RoundedCornerShape(999.dp))
                      .background(CalovanColors.Negative.copy(alpha = 0.14f))
                      .clickable(enabled = !cancelling) { viewModel.cancelOrder(item) }
                      .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                  Text(
                    if (cancelling) "…" else "Cancel",
                    style = MaterialTheme.typography.labelMedium,
                    color = CalovanColors.Negative,
                  )
                }
              }
            }
          }
        }
        OrdersSection.ORDERS -> {
          if (state.orderHistory.isEmpty()) {
            EmptyState("No order history", "Recent orders across venues appear here.")
          } else {
            state.orderHistory.forEach { item ->
              Row(
                modifier =
                  Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CalovanColors.Surface)
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    Text(item.symbol, style = MaterialTheme.typography.titleMedium)
                    InstrumentBadge(item.venueDisplayName)
                  }
                  Text(
                    "${if (item.entry.order.isBuy) "Buy" else "Sell"} · ${item.entry.status}",
                    style = MaterialTheme.typography.bodySmall,
                    color = CalovanColors.TextSecondary,
                  )
                }
                item.entry.order.price?.let {
                  Text(formatPrice(it), style = MaterialTheme.typography.bodyMedium)
                }
              }
            }
          }
        }
        OrdersSection.TRADES -> {
          if (state.trades.isEmpty()) {
            EmptyState("No trades yet", "Executed fills across your venues appear here.")
          } else {
            state.trades.forEach { item ->
              Row(
                modifier =
                  Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CalovanColors.Surface)
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    Text(item.symbol, style = MaterialTheme.typography.titleMedium)
                    InstrumentBadge(item.venueDisplayName)
                  }
                  Text(
                    "${item.fill.action.ifBlank { "Fill" }} · ${formatQuantity(item.fill.size, 4)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = CalovanColors.TextSecondary,
                  )
                }
                Text(formatPrice(item.fill.price), style = MaterialTheme.typography.bodyMedium)
              }
            }
          }
        }
        OrdersSection.FUNDING -> {
          if (state.funding.isEmpty()) {
            EmptyState("No funding history", "Funding payments across venues appear here.")
          } else {
            state.funding.forEach { item ->
              Row(
                modifier =
                  Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CalovanColors.Surface)
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Row(
                  Modifier.weight(1f),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(item.symbol, style = MaterialTheme.typography.titleMedium)
                  InstrumentBadge(item.venueDisplayName)
                }
                Text(
                  formatSignedBalance(item.payment.amount),
                  style = MaterialTheme.typography.bodyMedium,
                  color =
                    if (item.payment.amount >= 0.0) CalovanColors.Positive else CalovanColors.Negative,
                )
              }
            }
          }
        }
        OrdersSection.TRANSFERS,
        OrdersSection.TWAP,
        OrdersSection.RECAPS,
        OrdersSection.PREDICTIONS -> {
          if (state.transfers.isEmpty()) {
            EmptyState("No transfers yet", "Deposits and withdrawals across venues appear here.")
          } else {
            state.transfers.forEach { item ->
              Row(
                modifier =
                  Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CalovanColors.Surface)
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    val kindLabel =
                      item.movement.kind.name.replace('_', ' ').lowercase().replaceFirstChar {
                        if (it.isLowerCase()) it.titlecase() else it.toString()
                      }
                    Text(
                      kindLabel,
                      style = MaterialTheme.typography.titleMedium,
                    )
                    InstrumentBadge(item.venueDisplayName)
                  }
                  Text(
                    item.movement.status,
                    style = MaterialTheme.typography.bodySmall,
                    color = CalovanColors.TextSecondary,
                  )
                }
                Text(
                  formatBalance(item.movement.amount),
                  style = MaterialTheme.typography.bodyMedium,
                )
              }
            }
          }
        }
      }

      Spacer(Modifier.height(16.dp))
    }
  }
}
