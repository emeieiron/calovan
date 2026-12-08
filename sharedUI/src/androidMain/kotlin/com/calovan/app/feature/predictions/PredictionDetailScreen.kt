package com.calovan.app.feature.predictions

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calovan.app.data.formatBalance
import com.calovan.app.data.formatQuantity
import com.calovan.app.design.BackBar
import com.calovan.app.design.CalovanButton
import com.calovan.app.design.CalovanButtonStyle
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanRadius
import com.calovan.app.design.CalovanSkeletonBox
import com.calovan.app.design.DetailRow
import com.calovan.app.design.EmptyState
import com.calovan.app.design.InstrumentBadge
import com.calovan.app.design.UnavailableNotice
import com.calovan.app.venue.model.PredictionMarketOption
import com.calovan.app.venue.model.PredictionMarketStatus
import com.calovan.app.venue.model.PredictionOrderbook
import com.calovan.app.venue.model.PredictionOutcomeSide
import com.calovan.app.venue.model.formatCompactUsd
import com.calovan.app.venue.model.formatPredictionCents
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun PredictionDetailRoute(
  eventId: String,
  marketId: String?,
  onBack: () -> Unit,
  onOpenSetup: () -> Unit,
  modifier: Modifier = Modifier,
  viewModel: PredictionDetailViewModel =
    koinViewModel(key = eventId) {
      parametersOf(eventId, marketId)
    },
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  PredictionDetailScreen(
    state = state,
    onIntent = viewModel::onIntent,
    onBack = onBack,
    onOpenSetup = onOpenSetup,
    modifier = modifier,
  )
}

@Composable
fun PredictionDetailScreen(
  state: PredictionDetailUiState,
  onIntent: (PredictionDetailIntent) -> Unit,
  onBack: () -> Unit,
  onOpenSetup: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var rulesExpanded by rememberSaveable { mutableStateOf(false) }
  var showAllOutcomes by rememberSaveable(state.event?.eventId) { mutableStateOf(false) }

  Column(modifier.fillMaxSize().background(CalovanColors.Canvas)) {
    BackBar(state.event?.category?.label ?: "Prediction", onBack)

    val errorMessage = state.error
    val event = state.event
    when {
      state.loading && event == null -> {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
          CalovanSkeletonBox(Modifier.fillMaxWidth(0.75f).height(28.dp))
          Spacer(Modifier.height(12.dp))
          CalovanSkeletonBox(Modifier.fillMaxWidth().height(96.dp))
          Spacer(Modifier.height(16.dp))
          CalovanSkeletonBox(Modifier.fillMaxWidth().height(64.dp))
        }
      }
      errorMessage != null && event == null -> {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
          EmptyState(
            title = "Market unavailable",
            message = errorMessage,
            actionLabel = "Retry",
            onAction = { onIntent(PredictionDetailIntent.Retry) },
          )
        }
      }
      event != null -> {
        val selectedMarket = state.selectedMarket
        LazyColumn(
          modifier = Modifier.weight(1f).fillMaxWidth(),
          contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          item(key = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                InstrumentBadge("PREDICTION")
                if (event.isLive) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier =
                      Modifier.clip(RoundedCornerShape(50))
                        .background(CalovanColors.Elevated)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                  ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(CalovanColors.Positive))
                    Text(
                      "LIVE",
                      style = MaterialTheme.typography.labelSmall,
                      color = CalovanColors.Positive,
                    )
                  }
                }
              }
              Text(
                event.title,
                style = MaterialTheme.typography.headlineSmall,
                color = CalovanColors.TextPrimary,
              )
              event.subtitle
                ?.takeIf { it.isNotBlank() }
                ?.let { subtitle ->
                  Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = CalovanColors.TextSecondary,
                  )
                }
              Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                  "Volume ${formatCompactUsd(event.volumeUsd)}",
                  style = MaterialTheme.typography.labelMedium,
                  color = CalovanColors.TextSecondary,
                )
                if (event.tvlUsd > 0.0) {
                  Text(
                    "Liquidity ${formatCompactUsd(event.tvlUsd)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = CalovanColors.TextSecondary,
                  )
                }
              }
            }
          }

          state.setupNeed?.let {
            item(key = "setup-notice") {
              UnavailableNotice(
                state.actionsUnavailable ?: "Connect wallet to place prediction orders.",
                state.setupNeed,
              )
            }
          }

          selectedMarket?.let { market ->
            item(key = "binary-cta-panel") {
              Column(
                Modifier.fillMaxWidth()
                  .clip(RoundedCornerShape(CalovanRadius.Md))
                  .background(CalovanColors.Surface)
                  .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                Row(
                  Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text(
                    market.outcomeLabel ?: market.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = CalovanColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                  )
                  Text(
                    "${market.yesPercent}% chance",
                    style = MaterialTheme.typography.labelLarge,
                    color = CalovanColors.Positive,
                  )
                }

                // Probability gauge bar
                Box(
                  Modifier.fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(CalovanColors.Negative.copy(alpha = 0.28f)),
                ) {
                  val yesFraction = market.yesPriceUsd.toFloat().coerceIn(0.02f, 0.98f)
                  Box(
                    Modifier.fillMaxWidth(yesFraction)
                      .height(6.dp)
                      .clip(RoundedCornerShape(50))
                      .background(CalovanColors.Positive),
                  )
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                  OutcomePriceButton(
                    label = "Buy YES",
                    priceCents = formatPredictionCents(market.yesPriceUsd),
                    positive = true,
                    selected = state.selectedSide == PredictionOutcomeSide.YES,
                    enabled = market.status == PredictionMarketStatus.OPEN,
                    modifier = Modifier.weight(1f),
                    onClick = {
                      onIntent(
                        PredictionDetailIntent.OpenTradeSheet(
                          side = PredictionOutcomeSide.YES,
                          isBuy = true,
                        ),
                      )
                    },
                  )
                  OutcomePriceButton(
                    label = "Buy NO",
                    priceCents = formatPredictionCents(market.noPriceUsd),
                    positive = false,
                    selected = state.selectedSide == PredictionOutcomeSide.NO,
                    enabled = market.status == PredictionMarketStatus.OPEN,
                    modifier = Modifier.weight(1f),
                    onClick = {
                      onIntent(
                        PredictionDetailIntent.OpenTradeSheet(
                          side = PredictionOutcomeSide.NO,
                          isBuy = true,
                        ),
                      )
                    },
                  )
                }
              }
            }

            state.activePosition?.let { position ->
              item(key = "active-position") {
                Column(
                  Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(CalovanRadius.Md))
                    .background(CalovanColors.Surface)
                    .padding(16.dp),
                  verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Text(
                    "Your position",
                    style = MaterialTheme.typography.titleSmall,
                    color = CalovanColors.TextPrimary,
                  )
                  DetailRow("Side", position.side.label)
                  DetailRow("Shares", formatQuantity(position.contracts))
                  DetailRow("Value", formatBalance(position.valueUsd))
                  CalovanButton(
                    text = "Sell position",
                    onClick = {
                      onIntent(
                        PredictionDetailIntent.OpenTradeSheet(side = position.side, isBuy = false),
                      )
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    style = CalovanButtonStyle.OUTLINE,
                  )
                }
              }
            }
          }

          if (event.markets.size > 1) {
            val collapsedLimit = 6
            val visibleMarkets =
              if (showAllOutcomes || event.markets.size <= collapsedLimit) {
                event.markets
              } else {
                val top = event.markets.take(collapsedLimit)
                if (selectedMarket != null && top.none { it.marketId == selectedMarket.marketId }) {
                  top.dropLast(1) + selectedMarket
                } else {
                  top
                }
              }
            item(key = "outcomes-label") {
              Text(
                "Outcomes",
                style = MaterialTheme.typography.titleMedium,
                color = CalovanColors.TextPrimary,
              )
            }
            items(visibleMarkets, key = { it.marketId }) { option ->
              PredictionOutcomeOptionCard(
                option = option,
                selected = option.marketId == selectedMarket?.marketId,
                onSelect = { onIntent(PredictionDetailIntent.SelectMarket(option.marketId)) },
              )
            }
            if (event.markets.size > collapsedLimit) {
              item(key = "outcomes-toggle") {
                Row(
                  Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(CalovanRadius.Md))
                    .background(CalovanColors.Surface)
                    .clickable { showAllOutcomes = !showAllOutcomes }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text(
                    if (showAllOutcomes) "Show fewer outcomes"
                    else "Show all ${event.markets.size} outcomes",
                    style = MaterialTheme.typography.labelLarge,
                    color = CalovanColors.TextPrimary,
                  )
                  Text(
                    if (showAllOutcomes) "Less" else "+${event.markets.size - visibleMarkets.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = CalovanColors.Positive,
                  )
                }
              }
            }
          }

          selectedMarket?.let { market ->
            state.orderbook?.let { book ->
              item(key = "orderbook") { PredictionOrderbookSnapshot(book) }
            }

            val rules = market.rulesPrimary ?: market.rulesSecondary
            if (!rules.isNullOrBlank()) {
              item(key = "rules") {
                Column(
                  Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(CalovanRadius.Md))
                    .background(CalovanColors.Surface)
                    .clickable { rulesExpanded = !rulesExpanded }
                    .padding(16.dp),
                  verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Text(
                      "Resolution rules",
                      style = MaterialTheme.typography.titleSmall,
                      color = CalovanColors.TextPrimary,
                    )
                    Text(
                      if (rulesExpanded) "Hide" else "Show",
                      style = MaterialTheme.typography.labelMedium,
                      color = CalovanColors.TextSecondary,
                    )
                  }
                  if (rulesExpanded) {
                    Text(
                      rules,
                      style = MaterialTheme.typography.bodySmall,
                      color = CalovanColors.TextSecondary,
                    )
                    market.rulesSecondary
                      ?.takeIf { it.isNotBlank() && it != rules }
                      ?.let { secondary ->
                        Text(
                          secondary,
                          style = MaterialTheme.typography.bodySmall,
                          color = CalovanColors.TextTertiary,
                        )
                      }
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  if (state.sheetOpen) {
    PredictionTradeSheet(
      state = state,
      onIntent = onIntent,
      onOpenSetup = onOpenSetup,
    )
  }
}

@Composable
private fun PredictionOutcomeOptionCard(
  option: PredictionMarketOption,
  selected: Boolean,
  onSelect: () -> Unit,
) {
  Row(
    Modifier.fillMaxWidth()
      .clip(RoundedCornerShape(CalovanRadius.Md))
      .background(if (selected) CalovanColors.Elevated else CalovanColors.Surface)
      .border(
        width = 1.dp,
        color = if (selected) CalovanColors.Positive else CalovanColors.BorderSubtle,
        shape = RoundedCornerShape(CalovanRadius.Md),
      )
      .clickable(onClick = onSelect)
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        option.outcomeLabel ?: option.title,
        style = MaterialTheme.typography.titleSmall,
        color = CalovanColors.TextPrimary,
      )
      Text(
        "Vol ${formatCompactUsd(option.volumeUsd)}",
        style = MaterialTheme.typography.labelSmall,
        color = CalovanColors.TextSecondary,
      )
    }
    Text(
      "${option.yesPercent}%",
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.SemiBold,
      color = CalovanColors.Positive,
    )
  }
}

@Composable
private fun OutcomePriceButton(
  label: String,
  priceCents: String,
  positive: Boolean,
  selected: Boolean,
  enabled: Boolean,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  val accent = if (positive) CalovanColors.Positive else CalovanColors.Negative
  Column(
    modifier
      .clip(RoundedCornerShape(50))
      .background(if (selected) accent.copy(alpha = 0.18f) else CalovanColors.Elevated)
      .border(
        width = 1.dp,
        color = if (selected) accent else accent.copy(alpha = 0.45f),
        shape = RoundedCornerShape(50),
      )
      .clickable(enabled = enabled, onClick = onClick)
      .padding(vertical = 14.dp, horizontal = 12.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
      "$label · $priceCents",
      style = MaterialTheme.typography.labelLarge,
      fontWeight = FontWeight.SemiBold,
      color = if (enabled) accent else CalovanColors.TextTertiary,
    )
  }
}

@Composable
private fun PredictionOrderbookSnapshot(book: PredictionOrderbook) {
  if (book.yesLevels.isEmpty() && book.noLevels.isEmpty()) return
  Column(
    Modifier.fillMaxWidth()
      .clip(RoundedCornerShape(CalovanRadius.Md))
      .background(CalovanColors.Surface)
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      "Orderbook depth",
      style = MaterialTheme.typography.titleSmall,
      color = CalovanColors.TextPrimary,
    )
    HorizontalDivider(color = CalovanColors.BorderSubtle)
    val rows = minOf(4, maxOf(book.yesLevels.size, book.noLevels.size))
    for (i in 0 until rows) {
      val yes = book.yesLevels.getOrNull(i)
      val no = book.noLevels.getOrNull(i)
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
          yes?.let { "YES ${formatPredictionCents(it.priceUsd)} × ${it.contracts}" } ?: "—",
          style = MaterialTheme.typography.labelMedium,
          color = CalovanColors.Positive,
        )
        Text(
          no?.let { "NO ${formatPredictionCents(it.priceUsd)} × ${it.contracts}" } ?: "—",
          style = MaterialTheme.typography.labelMedium,
          color = CalovanColors.Negative,
        )
      }
    }
  }
}
