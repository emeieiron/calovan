package xyz.mcxross.flare.feature.orders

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
import xyz.mcxross.flare.data.formatBalance
import xyz.mcxross.flare.data.formatPrice
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.data.formatSignedBalance
import xyz.mcxross.flare.design.ActionNotice
import xyz.mcxross.flare.design.BackBar
import xyz.mcxross.flare.design.EmptyState
import xyz.mcxross.flare.design.FlareChip
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.InstrumentBadge
import xyz.mcxross.flare.design.NoticeTone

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

  Column(modifier = modifier.fillMaxSize().background(FlareColors.Canvas)) {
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
          FlareChip(
            text = "All venues",
            selected = state.selectedVenueFilter == null,
            onClick = { viewModel.selectVenueFilter(null) },
          )
          state.availableVenues.forEach { venue ->
            FlareChip(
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
          FlareChip(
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
                    .background(FlareColors.Surface)
                    .border(BorderStroke(1.dp, FlareColors.BorderSubtle), RoundedCornerShape(16.dp))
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
                      color = if (item.order.isBuy) FlareColors.Positive else FlareColors.Negative,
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
                    color = FlareColors.TextSecondary,
                  )
                }
                Box(
                  modifier =
                    Modifier.clip(RoundedCornerShape(999.dp))
                      .background(FlareColors.Negative.copy(alpha = 0.14f))
                      .clickable(enabled = !cancelling) { viewModel.cancelOrder(item) }
                      .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                  Text(
                    if (cancelling) "…" else "Cancel",
                    style = MaterialTheme.typography.labelMedium,
                    color = FlareColors.Negative,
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
                    .background(FlareColors.Surface)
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
                    color = FlareColors.TextSecondary,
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
                    .background(FlareColors.Surface)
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
                    color = FlareColors.TextSecondary,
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
                    .background(FlareColors.Surface)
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
                    if (item.payment.amount >= 0.0) FlareColors.Positive else FlareColors.Negative,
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
                    .background(FlareColors.Surface)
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
                    color = FlareColors.TextSecondary,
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
