package xyz.mcxross.flare.feature.predictions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import xyz.mcxross.flare.data.formatBalance
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.design.ActionNotice
import xyz.mcxross.flare.design.DetailRow
import xyz.mcxross.flare.design.FlareButton
import xyz.mcxross.flare.design.FlareButtonStyle
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareSegmentedControl
import xyz.mcxross.flare.design.FlareSheet
import xyz.mcxross.flare.design.FlareTextField
import xyz.mcxross.flare.design.NoticeTone
import xyz.mcxross.flare.venue.model.PredictionOutcomeSide
import xyz.mcxross.flare.venue.model.formatPredictionCents

@Composable
internal fun PredictionTradeSheet(
  state: PredictionDetailUiState,
  onIntent: (PredictionDetailIntent) -> Unit,
  onOpenSetup: () -> Unit,
) {
  val market = state.selectedMarket ?: return
  val title =
    if (state.receipt != null) "Order submitted" else (market.outcomeLabel ?: market.title)
  FlareSheet(
    title = title,
    onDismiss = { onIntent(PredictionDetailIntent.CloseTradeSheet) },
    dismissible = !state.submitting,
  ) {
    Column(
      Modifier.fillMaxWidth().padding(top = 8.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      val receipt = state.receipt
      if (receipt != null) {
        DetailRow("Outcome", receipt.side.label)
        DetailRow("Shares", formatQuantity(receipt.estimatedContracts))
        DetailRow("Cost", formatBalance(receipt.orderCostUsd))
        if (receipt.estimatedFeeUsd > 0.0) {
          DetailRow("Estimated fee", formatBalance(receipt.estimatedFeeUsd))
        }
        FlareButton(
          text = "Done",
          onClick = { onIntent(PredictionDetailIntent.DismissReceipt) },
          modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        return@FlareSheet
      }

      if (state.isBuy) {
        FlareSegmentedControl(
          options = listOf(PredictionOutcomeSide.YES, PredictionOutcomeSide.NO),
          selectedOption = state.selectedSide,
          onOptionSelected = { onIntent(PredictionDetailIntent.SelectSide(it)) },
          label = { side ->
            val p = if (side == PredictionOutcomeSide.YES) market.yesPriceUsd else market.noPriceUsd
            "${side.label} · ${formatPredictionCents(p)}"
          },
        )
      }

      FlareTextField(
        value = state.stakeInput,
        onValueChange = { onIntent(PredictionDetailIntent.ChangeStake(it)) },
        label = if (state.isBuy) "Amount (USD)" else "Target proceeds (USD)",
        placeholder = "5.00",
        isError = state.belowMinimumStake || state.exceedsBalance,
        enabled = !state.submitting,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(),
      )

      if (state.isBuy) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf(10.0, 25.0, 50.0, 100.0).forEach { preset ->
            val label = "$${preset.toInt()}"
            Text(
              text = label,
              style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
              color = FlareColors.TextPrimary,
              textAlign = TextAlign.Center,
              modifier =
                Modifier.weight(1f)
                  .clip(RoundedCornerShape(50))
                  .background(FlareColors.Elevated)
                  .clickable(enabled = !state.submitting) {
                    onIntent(PredictionDetailIntent.PresetStake(preset))
                  }
                  .padding(vertical = 10.dp, horizontal = 8.dp),
            )
          }
        }
      }

      Column(
        Modifier.fillMaxWidth()
          .clip(RoundedCornerShape(14.dp))
          .background(FlareColors.Elevated)
          .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        DetailRow("Share price", formatPredictionCents(state.sharePriceUsd))
        DetailRow("Estimated shares", formatQuantity(state.estimatedContracts))
        DetailRow(
          "Max payout if ${state.selectedSide.label}",
          formatBalance(state.estimatedMaxPayoutUsd),
        )
      }

      when {
        state.belowMinimumStake ->
          ActionNotice("Minimum buy order is $5.00.", tone = NoticeTone.ALERT)
        state.exceedsBalance ->
          ActionNotice(
            "Amount exceeds available USDC (${formatBalance(state.availableUsd)}).",
            tone = NoticeTone.ALERT,
          )
        state.tradeError != null ->
          state.tradeError?.let { ActionNotice(it, tone = NoticeTone.ALERT) }
      }

      if (state.setupNeed != null) {
        FlareButton(
          text = "Complete wallet setup",
          onClick = {
            onIntent(PredictionDetailIntent.CloseTradeSheet)
            onOpenSetup()
          },
          modifier = Modifier.fillMaxWidth(),
          style = FlareButtonStyle.OUTLINE,
        )
      } else {
        val actionLabel =
          if (state.submitting) "Submitting…"
          else "${if (state.isBuy) "Buy" else "Sell"} ${state.selectedSide.label}"
        val buttonStyle =
          when {
            !state.isBuy -> FlareButtonStyle.PRIMARY
            state.selectedSide == PredictionOutcomeSide.YES -> FlareButtonStyle.BUY
            else -> FlareButtonStyle.SELL
          }
        FlareButton(
          text = actionLabel,
          onClick = { onIntent(PredictionDetailIntent.SubmitOrder) },
          enabled = state.canSubmit,
          style = buttonStyle,
          modifier = Modifier.fillMaxWidth(),
        )
      }
      Spacer(Modifier.height(4.dp))
    }
  }
}
