package com.calovan.app.feature.trade

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calovan.app.data.formatBalance
import com.calovan.app.data.formatPrice
import com.calovan.app.data.formatSignedBalance
import com.calovan.app.design.ActionNotice
import com.calovan.app.design.CalovanChip
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanRadius
import com.calovan.app.design.CalovanSkeletonBox
import com.calovan.app.design.ExitPriceFields
import com.calovan.app.design.NoticeTone
import com.calovan.app.design.rememberCalovanShimmer
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.OrderSide
import com.calovan.app.venue.model.OrderType
import com.valentinilk.shimmer.shimmer

@Composable
internal fun OrderEditor(
  state: TradeUiState,
  side: OrderSide,
  onSideChange: (OrderSide) -> Unit,
  onIntent: (TradeIntent) -> Unit,
  exitsOpen: Boolean,
  onExitsOpenChange: (Boolean) -> Unit,
  minHeight: Dp,
) {
  val quote = state.quote ?: return
  val isSpot = quote.market.kind == MarketKind.SPOT
  val estimate = state.orderEstimate(side)
  val inputError = state.orderInputError(side)
  val hasExits = state.takeProfitInput.isNotBlank() || state.stopLossInput.isNotBlank()
  val showNotices =
    (state.sizeInput.isNotBlank() && inputError != null) ||
      state.orderError != null ||
      !state.tradingEnabled
  SpacedGroups(minHeight) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OrderSide.entries.forEach { value ->
          CalovanChip(
            if (isSpot) {
              if (value == OrderSide.BUY) "Buy" else "Sell"
            } else {
              if (value == OrderSide.BUY) "Buy / Long" else "Sell / Short"
            },
            side == value,
            { onSideChange(value) },
            Modifier.weight(1f),
            semanticColor =
              if (value == OrderSide.BUY) CalovanColors.Positive else CalovanColors.Negative,
            enabled = !state.orderBusy,
          )
        }
      }
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val orderTypes =
          if (isSpot) listOf(OrderType.MARKET, OrderType.LIMIT)
          else listOf(OrderType.MARKET, OrderType.LIMIT, OrderType.TWAP)
        orderTypes.forEach { type ->
          CalovanChip(
            text =
              if (type == OrderType.TWAP) "TWAP"
              else type.name.lowercase().replaceFirstChar(Char::uppercase),
            selected = state.orderType == type,
            onClick = { onIntent(TradeIntent.SetOrderType(type)) },
            modifier = Modifier.weight(1f),
            enabled = !state.orderBusy,
          )
        }
      }
    }
    Column {
      OrderAmountField(
        "Size",
        quote.market.symbol,
        state.sizeInput,
        { onIntent(TradeIntent.SetSize(it)) },
        Modifier.fillMaxWidth(),
        enabled = !state.orderBusy,
        valueHint =
          "≈ " +
            when {
              state.sizeInput.isBlank() -> formatBalance(0.0)
              else -> estimate?.value?.let(::formatBalance) ?: "—"
            },
      )
      Row(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          quote.market.rules.minimumSize?.let { "Min $it ${quote.market.symbol}" }.orEmpty(),
          Modifier.weight(1f, fill = false).padding(end = 12.dp),
          style = MaterialTheme.typography.labelSmall,
          color = CalovanColors.TextSecondary,
          maxLines = 1,
        )
        state.availableDisplay(side)?.let { available ->
          Text(
            buildAnnotatedString {
              append("Available ")
              withStyle(SpanStyle(color = CalovanColors.TextPrimary)) { append(available) }
            },
            style = MaterialTheme.typography.labelSmall,
            color = CalovanColors.TextSecondary,
            maxLines = 1,
          )
        }
      }
      if (!isSpot) {
        val entryPriceVal = state.entryPrice(side)?.toDoubleOrNull()
        val stopPriceVal = state.stopLossInput.toDoubleOrNull()
        val validRiskStop =
          entryPriceVal != null &&
            stopPriceVal != null &&
            computeRiskBasedSize(
              entryPrice = entryPriceVal,
              stopPrice = stopPriceVal,
              side = side,
              riskUsd = 10.0,
              sizeDecimals = quote.market.sizeDecimals,
            ) != null
        if (validRiskStop) {
          RiskSizingRow(
            hasAccountBalance = (state.quoteBalance ?: 0.0) > 0.0,
            enabled = !state.orderBusy,
            onApplyPercent = { pct -> onIntent(TradeIntent.ApplyRiskPercent(side, pct)) },
            onApplyUsd = { usd -> onIntent(TradeIntent.ApplyRiskUsd(side, usd)) },
          )
        }
      }
      if (state.orderType == OrderType.LIMIT) {
        OrderAmountField(
          "Limit price",
          "USDC",
          state.limitPriceInput,
          { onIntent(TradeIntent.SetLimitPrice(it)) },
          Modifier.fillMaxWidth().padding(top = 12.dp),
          enabled = !state.orderBusy,
        )
        state.appliedSetupBasisNote?.let { note ->
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .padding(top = 8.dp)
                .clip(RoundedCornerShape(CalovanRadius.Sm))
                .background(CalovanColors.Surface)
                .border(1.dp, CalovanColors.BorderDefault, RoundedCornerShape(CalovanRadius.Sm))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              note,
              modifier = Modifier.weight(1f),
              style = MaterialTheme.typography.labelSmall,
              color = CalovanColors.TextSecondary,
              maxLines = 2,
            )
            Box(
              modifier =
                Modifier.clip(CircleShape)
                  .background(CalovanColors.IndicatorCyan.copy(alpha = 0.14f))
                  .border(1.dp, CalovanColors.IndicatorCyan.copy(alpha = 0.45f), CircleShape)
                  .clickable(enabled = !state.orderBusy) {
                    onIntent(TradeIntent.MatchSetupToMark)
                  }
                  .padding(horizontal = 9.dp, vertical = 4.dp),
            ) {
              Text(
                "Match mark",
                color = CalovanColors.IndicatorCyan,
                style = MaterialTheme.typography.labelSmall,
              )
            }
          }
        }
      }
      if (state.orderType == OrderType.TWAP) {
        Row(
          Modifier.fillMaxWidth().padding(top = 12.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          OrderAmountField(
            "Duration",
            "min",
            state.twapDurationMinutesInput,
            { onIntent(TradeIntent.SetTwapDurationMinutes(it)) },
            Modifier.weight(1f),
            enabled = !state.orderBusy,
          )
          if (state.capabilities.twapInterval)
            OrderAmountField(
              "Interval",
              "min",
              state.twapFrequencyMinutesInput,
              { onIntent(TradeIntent.SetTwapFrequencyMinutes(it)) },
              Modifier.weight(1f),
              enabled = !state.orderBusy,
            )
        }
        Text(
          "TWAP divides the order into regular slices across the duration.",
          style = MaterialTheme.typography.bodySmall,
          color = CalovanColors.TextSecondary,
          modifier = Modifier.padding(top = 6.dp),
        )
      }
    }
    if (!isSpot) {
      LeverageControl(state, estimate?.margin) { onIntent(TradeIntent.SetLeverage(it)) }
    }
    if (!isSpot && state.orderType != OrderType.TWAP) {
      Column {
        ExitsDisclosure(exitsOpen, hasExits, !state.orderBusy) { onExitsOpenChange(!exitsOpen) }
        AnimatedVisibility(
          exitsOpen,
          enter = expandVertically() + fadeIn(),
          exit = shrinkVertically() + fadeOut(),
        ) {
          Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            ExitPriceFields(
              state.takeProfitInput,
              state.stopLossInput,
              { onIntent(TradeIntent.SetTakeProfit(it)) },
              { onIntent(TradeIntent.SetStopLoss(it)) },
              Modifier.fillMaxWidth(),
              enabled = !state.orderBusy,
            )
            if (
              estimate != null &&
                (estimate.loss != null ||
                  estimate.profit != null ||
                  estimate.estLiquidationPrice != null)
            ) {
              OrderRiskSummaryLine(
                loss = estimate.loss,
                profit = estimate.profit,
                estLiquidation = estimate.estLiquidationPrice,
                modifier = Modifier.padding(top = 8.dp),
              )
            }
          }
        }
      }
    }
    if (showNotices) {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.sizeInput.isNotBlank() && inputError != null) {
          ActionNotice(inputError, tone = NoticeTone.ALERT)
        }
        state.orderError?.let { ActionNotice(it, tone = NoticeTone.ALERT) }
        if (marketDataUnavailable(state)) {
          OrderConnectionNotice()
        }
      }
    }
  }
}

private val MinGroupGap = 16.dp
private val MaxGroupGap = 28.dp

/**
 * Receives the height the groups need at their comfortable spacing, so the surface above can give
 * the chart everything else.
 */
internal val LocalGroupsNaturalHeight = staticCompositionLocalOf<MutableIntState?> { null }

/**
 * Stacks the form's groups with gaps that open up to [MaxGroupGap] when the viewport has room and
 * close to [MinGroupGap] as the form grows. A gap also leads the first group. Any height left over
 * sits above the groups, so they stay close to the action button below.
 */
@Composable
internal fun SpacedGroups(minHeight: Dp, content: @Composable () -> Unit) {
  val natural = LocalGroupsNaturalHeight.current
  Layout(content, Modifier.fillMaxWidth()) { measurables, constraints ->
    val placeables = measurables.map {
      it.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    }
    val gaps = placeables.size
    val used = placeables.sumOf { it.height }
    val comfortable = used + MaxGroupGap.roundToPx() * gaps
    if (natural != null && natural.intValue != comfortable) natural.intValue = comfortable
    val viewport = minHeight.roundToPx().coerceAtLeast(0)
    val gap =
      if (gaps == 0) 0
      else ((viewport - used) / gaps).coerceIn(MinGroupGap.roundToPx(), MaxGroupGap.roundToPx())
    val total = used + gap * gaps
    val height = maxOf(total, viewport)
    layout(constraints.maxWidth, height) {
      var y = height - total + gap
      placeables.forEach {
        it.placeRelative(0, y)
        y += it.height + gap
      }
    }
  }
}

@Composable
internal fun OrderReviewStatus(
  state: TradeUiState,
  side: OrderSide,
  minHeight: Dp,
) {
  val inputError = state.orderInputError(side)
  SpacedGroups(minHeight) {
    inputError?.let { ActionNotice(it, tone = NoticeTone.ALERT) }
    (state.feeReviewError ?: state.orderFeePaymentError)?.let {
      ActionNotice(it, tone = NoticeTone.ALERT)
    }
    ReviewHeading(state, side)
    ReviewDetails(state, side)
    ReviewExits(state, side)
    ReviewFootnote(state, side)
    if (marketDataUnavailable(state)) OrderConnectionNotice()
  }
}

/** Optional exits stay one quiet row until the trader asks for them. */
@Composable
private fun ExitsDisclosure(
  expanded: Boolean,
  added: Boolean,
  enabled: Boolean,
  onToggle: () -> Unit,
) {
  val rotation by animateFloatAsState(if (expanded) 45f else 0f, label = "exitsDisclosure")
  Column(Modifier.fillMaxWidth()) {
    HorizontalDivider(color = CalovanColors.BorderSubtle)
    Row(
      Modifier.fillMaxWidth()
        .heightIn(min = 56.dp)
        .clickable(
          enabled = enabled,
          role = Role.Button,
          onClickLabel =
            if (expanded) "Hide take profit and stop loss" else "Show take profit and stop loss",
          onClick = onToggle,
        )
        .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(
        Modifier.size(28.dp).background(CalovanColors.Elevated, CircleShape),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          CalovanIcons.Add,
          contentDescription = null,
          modifier = Modifier.size(16.dp).rotate(rotation),
          tint = if (enabled) CalovanColors.Positive else CalovanColors.TextDisabled,
        )
      }
      Text(
        "Take profit and stop loss",
        Modifier.weight(1f),
        style = MaterialTheme.typography.bodyMedium,
        color = if (enabled) CalovanColors.TextPrimary else CalovanColors.TextDisabled,
      )
      Text(
        if (added && !expanded) "Added" else "Optional",
        style = MaterialTheme.typography.labelSmall,
        color = if (added && !expanded) CalovanColors.TextPrimary else CalovanColors.TextTertiary,
      )
    }
    HorizontalDivider(color = CalovanColors.BorderSubtle)
  }
}

@Composable
private fun OrderConnectionNotice() {
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    CalovanSkeletonBox(Modifier.width(40.dp).height(3.dp).shimmer(rememberCalovanShimmer()))
    Text(
      "Live prices unavailable",
      color = CalovanColors.TextSecondary,
      style = MaterialTheme.typography.bodySmall,
    )
  }
}

private fun marketDataUnavailable(state: TradeUiState): Boolean =
  state.tradingKeyAddress != null &&
    (state.marketDetails.stale ||
      (state.orderType == OrderType.MARKET &&
        (state.marketDetails.orderBook?.bestBid == null ||
          state.marketDetails.orderBook?.bestAsk == null)))

@Composable
private fun RiskSizingRow(
  hasAccountBalance: Boolean,
  enabled: Boolean,
  onApplyPercent: (Double) -> Unit,
  onApplyUsd: (Double) -> Unit,
) {
  Row(
    Modifier.fillMaxWidth().padding(top = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      "Risk",
      style = MaterialTheme.typography.labelSmall,
      color = CalovanColors.TextSecondary,
      modifier = Modifier.padding(end = 2.dp),
    )
    if (hasAccountBalance) {
      listOf(1.0 to "1%", 2.0 to "2%").forEach { (pct, label) ->
        RiskPresetPill(label = label, enabled = enabled, onClick = { onApplyPercent(pct) })
      }
    }
    listOf(25.0 to "$25", 50.0 to "$50", 100.0 to "$100").forEach { (usd, label) ->
      RiskPresetPill(label = label, enabled = enabled, onClick = { onApplyUsd(usd) })
    }
  }
}

@Composable
private fun RiskPresetPill(
  label: String,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  Box(
    modifier =
      Modifier.clip(CircleShape)
        .background(CalovanColors.Surface)
        .border(1.dp, CalovanColors.BorderDefault, CircleShape)
        .clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 9.dp, vertical = 4.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = if (enabled) CalovanColors.TextPrimary else CalovanColors.TextDisabled,
      maxLines = 1,
    )
  }
}

@Composable
private fun OrderRiskSummaryLine(
  loss: Double?,
  profit: Double?,
  estLiquidation: Double?,
  modifier: Modifier = Modifier,
) {
  Text(
    buildAnnotatedString {
      var needSep = false
      if (loss != null) {
        append("Stop ")
        withStyle(SpanStyle(color = CalovanColors.Negative)) { append(formatSignedBalance(loss)) }
        needSep = true
      }
      if (profit != null) {
        if (needSep) append(" · ")
        append("Target ")
        withStyle(SpanStyle(color = CalovanColors.Positive)) { append(formatSignedBalance(profit)) }
        needSep = true
      }
      if (estLiquidation != null) {
        if (needSep) append(" · ")
        append("Est. liq ")
        withStyle(SpanStyle(color = CalovanColors.TextPrimary)) {
          append(formatPrice(estLiquidation))
        }
      }
    },
    modifier = modifier,
    style = MaterialTheme.typography.labelSmall,
    color = CalovanColors.TextSecondary,
    maxLines = 1,
  )
}
