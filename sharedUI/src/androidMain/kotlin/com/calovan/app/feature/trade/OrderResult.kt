package com.calovan.app.feature.trade

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calovan.app.data.formatBalance
import com.calovan.app.design.ActionRow
import com.calovan.app.design.DetailRow
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.LocalVenue
import com.calovan.app.design.Outcome
import com.calovan.app.design.OutcomeIcon
import com.calovan.app.design.rememberOutcomeReveal
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.OrderSide

@Composable
internal fun OrderResult(
  state: TradeUiState,
  side: OrderSide,
  minHeight: Dp,
  onShareRecap: (() -> Unit)? = null,
  onOpenActivity: (() -> Unit)?,
  onViewTransaction: (() -> Unit)?,
) {
  OrderOutcome(
    state,
    side,
    minHeight,
    Outcome.SUCCESS,
    title = "Order submitted",
    message =
      when (val transaction = state.transaction) {
        is ActionState.Committed ->
          transaction.detail?.let { "$it Follow it in Activity." }
            ?: "Your order is confirmed on-chain. Follow its status and fills in Activity."
        // Sent and still settling: nothing is claimed until the network confirms it.
        else -> "Follow its status and fills in Activity."
      },
  ) {
    onShareRecap?.let { ActionRow("Share outcome card", onClick = it) }
    onOpenActivity?.let { ActionRow("View Activity", onClick = it) }
    onViewTransaction?.let { ActionRow("View transaction", onClick = it) }
  }
}

@Composable
internal fun OrderFailure(state: TradeUiState, side: OrderSide, minHeight: Dp, onEdit: () -> Unit) {
  OrderOutcome(
    state,
    side,
    minHeight,
    Outcome.FAILURE,
    title = "Order not placed",
    message = state.orderError ?: "Your order wasn’t placed.",
  ) {
    ActionRow("Edit order", onClick = onEdit)
  }
}

/** The outcome, what was placed, and where to go next. */
@Composable
private fun OrderOutcome(
  state: TradeUiState,
  side: OrderSide,
  minHeight: Dp,
  outcome: Outcome,
  title: String,
  message: String,
  links: @Composable ColumnScope.() -> Unit,
) {
  val (order, type) = state.orderSummary(side)
  val revealed = rememberOutcomeReveal()
  SpacedGroups(minHeight) {
    Column {
      OutcomeIcon(outcome)
      Column(revealed) {
        Text(title, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.headlineSmall)
        Text(
          message,
          Modifier.padding(top = 6.dp),
          style = MaterialTheme.typography.bodyMedium,
          color = CalovanColors.TextSecondary,
        )
      }
    }
    Column(revealed) {
      DetailRow("Order", order)
      DetailRow("Type", type)
      state.orderEstimate(side)?.let { DetailRow("Order value", formatBalance(it.value)) }
      if (outcome == Outcome.SUCCESS)
        DetailRow(
          "Fees",
          state.orderReceiptFeeText(LocalVenue.current.chain),
          loading = state.transaction is ActionState.Pending,
        )
    }
    Column(revealed, content = links)
  }
}
