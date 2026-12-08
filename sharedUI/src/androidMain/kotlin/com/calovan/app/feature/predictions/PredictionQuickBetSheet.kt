package com.calovan.app.feature.predictions

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import com.calovan.app.data.SetupNeed
import com.calovan.app.data.formatBalance
import com.calovan.app.data.formatQuantity
import com.calovan.app.design.CalovanButton
import com.calovan.app.design.CalovanButtonStyle
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanSheet
import com.calovan.app.design.Outcome
import com.calovan.app.design.OutcomeIcon
import com.calovan.app.venue.model.PredictionMarketOption
import com.calovan.app.venue.model.PredictionOrderReceipt
import com.calovan.app.venue.model.PredictionOutcomeSide
import com.calovan.app.venue.model.formatPredictionCents
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

private val QuickBetPresets = listOf(5.0, 10.0, 25.0, 50.0)
private const val DefaultQuickBetStake = "10"

/**
 * Compact inline quick-bet sheet opened directly from the Predictions feed: "Put $10 on Yes to win
 * $16.13" with $5/$10/$25/$50 presets, live payout calculation, and one-tap confirmation backed by
 * [PredictionDetailViewModel] inside an isolated [ViewModelStoreOwner].
 */
@Composable
fun PredictionQuickBetSheet(
  target: PredictionBetTarget,
  onOpenSetup: () -> Unit,
  onFinishSetup: (SetupNeed) -> Unit,
  onDismiss: () -> Unit,
  onPlaced: (Double) -> Unit = {},
) {
  val sheetKey = "${target.event.eventId}|${target.marketId}|${target.side.name}"
  key(sheetKey) {
    val storeOwner =
      remember(sheetKey) {
        object : ViewModelStoreOwner {
          override val viewModelStore = ViewModelStore()
        }
      }
    DisposableEffect(storeOwner) { onDispose { storeOwner.viewModelStore.clear() } }
    CompositionLocalProvider(LocalViewModelStoreOwner provides storeOwner) {
      val viewModel: PredictionDetailViewModel =
        koinViewModel(key = sheetKey) { parametersOf(target.event.eventId, target.marketId) }
      PredictionQuickBetSheetContent(
        target = target,
        viewModel = viewModel,
        onOpenSetup = onOpenSetup,
        onFinishSetup = onFinishSetup,
        onDismiss = onDismiss,
        onPlaced = onPlaced,
      )
    }
  }
}

@Composable
private fun PredictionQuickBetSheetContent(
  target: PredictionBetTarget,
  viewModel: PredictionDetailViewModel,
  onOpenSetup: () -> Unit,
  onFinishSetup: (SetupNeed) -> Unit,
  onDismiss: () -> Unit,
  onPlaced: (Double) -> Unit,
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  var placedAmount by remember { mutableStateOf<Double?>(null) }

  LaunchedEffect(viewModel, target) {
    viewModel.onIntent(PredictionDetailIntent.SelectMarket(target.marketId))
    viewModel.onIntent(PredictionDetailIntent.OpenTradeSheet(side = target.side, isBuy = true))
    if (viewModel.uiState.value.stakeInput.isBlank()) {
      viewModel.onIntent(PredictionDetailIntent.ChangeStake(DefaultQuickBetStake))
    }
  }

  LaunchedEffect(state.receipt) {
    val receipt = state.receipt
    if (receipt != null && placedAmount == null) {
      placedAmount = receipt.orderCostUsd
    }
  }

  fun closeSheet() {
    val amount = placedAmount
    onDismiss()
    if (amount != null) {
      onPlaced(amount)
    }
  }

  CalovanSheet(
    title = null,
    onDismiss = ::closeSheet,
    dismissible = !state.submitting,
  ) {
    val market =
      state.selectedMarket
        ?: target.event.markets.firstOrNull { it.marketId == target.marketId }
        ?: target.event.primaryMarket
    if (market == null) {
      Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
          color = CalovanColors.TextSecondary,
          modifier = Modifier.size(28.dp),
        )
      }
      return@CalovanSheet
    }

    val receipt = state.receipt
    if (receipt != null) {
      QuickBetReceiptContent(receipt = receipt, market = market, onDone = ::closeSheet)
    } else {
      QuickBetComposerContent(
        target = target,
        state = state,
        market = market,
        onIntent = viewModel::onIntent,
        onOpenSetup = {
          onDismiss()
          onOpenSetup()
        },
        onFinishSetup = { need ->
          onDismiss()
          onFinishSetup(need)
        },
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickBetComposerContent(
  target: PredictionBetTarget,
  state: PredictionDetailUiState,
  market: PredictionMarketOption,
  onIntent: (PredictionDetailIntent) -> Unit,
  onOpenSetup: () -> Unit,
  onFinishSetup: (SetupNeed) -> Unit,
) {
  val focusManager = LocalFocusManager.current
  val haptics = LocalHapticFeedback.current
  val isYes = state.selectedSide == PredictionOutcomeSide.YES
  val tint = if (isYes) CalovanColors.Positive else CalovanColors.Negative
  val sideWord = if (isYes) "Yes" else "No"
  val sentenceStyle =
    MaterialTheme.typography.headlineSmall.copy(
      fontSize = 24.sp,
      lineHeight = 32.sp,
      fontWeight = FontWeight.Medium,
      fontFeatureSettings = "tnum",
    )

  Column(modifier = Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      val thumbUrl = (market.imageUrl ?: target.event.imageUrl)?.takeIf { it.isNotBlank() }
      if (thumbUrl != null) {
        val context = LocalPlatformContext.current
        val request =
          remember(thumbUrl, context) {
            ImageRequest.Builder(context).data(thumbUrl).size(132).build()
          }
        val painter = rememberAsyncImagePainter(model = request, contentScale = ContentScale.Crop)
        Box(
          modifier =
            Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(CalovanColors.Elevated),
        ) {
          Image(
            painter = painter,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
          )
        }
      }
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = target.event.title,
          style = MaterialTheme.typography.titleSmall,
          color = CalovanColors.TextPrimary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        if (target.event.markets.size > 1) {
          Text(
            text = market.outcomeLabel ?: market.title,
            style = MaterialTheme.typography.labelMedium,
            color = CalovanColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }

    FlowRow(
      modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
      itemVerticalAlignment = Alignment.CenterVertically,
    ) {
      Text("Put", style = sentenceStyle, color = CalovanColors.TextPrimary)

      Row(
        modifier =
          Modifier.clip(RoundedCornerShape(12.dp))
            .background(CalovanColors.Elevated)
            .padding(horizontal = 10.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("$", style = sentenceStyle, color = CalovanColors.TextTertiary)
        Spacer(Modifier.width(2.dp))
        BasicTextField(
          value = state.stakeInput,
          onValueChange = { onIntent(PredictionDetailIntent.ChangeStake(it)) },
          enabled = !state.submitting,
          singleLine = true,
          textStyle = sentenceStyle.copy(color = CalovanColors.TextPrimary),
          cursorBrush = SolidColor(CalovanColors.Positive),
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          modifier =
            Modifier.width(IntrinsicSize.Min).widthIn(min = 24.dp, max = 110.dp).semantics {
              contentDescription = "Stake in dollars"
            },
          decorationBox = { inner ->
            if (state.stakeInput.isEmpty()) {
              Text("0", style = sentenceStyle, color = CalovanColors.TextTertiary)
            }
            inner()
          },
        )
      }

      Text("on", style = sentenceStyle, color = CalovanColors.TextPrimary)

      Box(
        modifier =
          Modifier.clip(RoundedCornerShape(12.dp))
            .background(CalovanColors.Elevated)
            .semantics { contentDescription = "Selected $sideWord. Tap to switch side" }
            .clickable(enabled = !state.submitting, role = Role.Button) {
              haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              val nextSide = if (isYes) PredictionOutcomeSide.NO else PredictionOutcomeSide.YES
              onIntent(PredictionDetailIntent.SelectSide(nextSide))
            }
            .padding(horizontal = 10.dp, vertical = 2.dp),
      ) {
        Text(text = sideWord, style = sentenceStyle, color = tint)
      }

      Text("to win", style = sentenceStyle, color = CalovanColors.TextPrimary)

      Text(
        text = formatBalance(state.estimatedMaxPayoutUsd),
        style = sentenceStyle,
        color = tint,
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      QuickBetPresets.forEach { preset ->
        val selected = state.parsedStakeUsd == preset
        Box(
          modifier =
            Modifier.height(34.dp)
              .clip(CircleShape)
              .background(if (selected) CalovanColors.TextPrimary else CalovanColors.Elevated)
              .clickable(enabled = !state.submitting, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onIntent(PredictionDetailIntent.PresetStake(preset))
              }
              .padding(horizontal = 16.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = "$${preset.toInt()}",
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = if (selected) CalovanColors.Canvas else CalovanColors.TextPrimary,
          )
        }
      }
    }

    Spacer(Modifier.height(22.dp))

    val notice = if (!state.needsSetup) quickBetNotice(state) else null
    if (notice != null) {
      Text(
        text = notice.first,
        style = MaterialTheme.typography.bodySmall,
        color = if (notice.second) CalovanColors.Negative else CalovanColors.TextSecondary,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
      )
    }

    val buttonText =
      when {
        state.submitting -> "Placing bet…"
        !state.hasWallet -> "Set up wallet to bet"
        state.setupNeed != null -> "Finish setup to bet"
        else -> "Buy $sideWord · ${formatBalance(state.parsedStakeUsd)}"
      }
    val buttonStyle =
      when {
        state.needsSetup -> CalovanButtonStyle.PRIMARY
        isYes -> CalovanButtonStyle.PRIMARY
        else -> CalovanButtonStyle.DESTRUCTIVE
      }
    CalovanButton(
      text = buttonText,
      onClick = {
        focusManager.clearFocus()
        val need = state.setupNeed
        when {
          need != null -> onFinishSetup(need)
          !state.hasWallet -> onOpenSetup()
          else -> onIntent(PredictionDetailIntent.SubmitOrder)
        }
      },
      enabled =
        if (state.needsSetup) !state.submitting && state.canTradeSelectedMarket
        else state.canSubmit,
      style = buttonStyle,
      working = state.submitting,
      modifier = Modifier.fillMaxWidth(),
    )

    Text(
      text = "${formatPredictionCents(state.sharePriceUsd)} a share · each pays $1 if $sideWord",
      style = MaterialTheme.typography.labelSmall,
      color = CalovanColors.TextTertiary,
      textAlign = TextAlign.Center,
      modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    )
  }
}

private fun quickBetNotice(state: PredictionDetailUiState): Pair<String, Boolean>? =
  when {
    !state.canTradeSelectedMarket -> "This market is closed." to false
    state.belowMinimumStake -> "The smallest bet is $5." to true
    state.exceedsBalance ->
      "Not enough USDC. You have ${formatBalance(state.availableUsd)}." to true
    state.actionsUnavailable != null && state.setupNeed == null ->
      state.actionsUnavailable!! to false
    state.tradeError != null -> state.tradeError!! to true
    !state.balanceKnown && state.setupNeed == null -> "Checking your balance…" to false
    else -> null
  }

@Composable
private fun QuickBetReceiptContent(
  receipt: PredictionOrderReceipt,
  market: PredictionMarketOption,
  onDone: () -> Unit,
) {
  val sideWord = if (receipt.side == PredictionOutcomeSide.YES) "Yes" else "No"
  val shares = formatQuantity(receipt.estimatedContracts, decimals = 2)
  Column(
    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    OutcomeIcon(Outcome.SUCCESS)
    Text(
      text = "You bought $shares $sideWord shares",
      style = MaterialTheme.typography.headlineSmall,
      color = CalovanColors.TextPrimary,
      textAlign = TextAlign.Center,
    )
    Text(
      text =
        "Pays ${formatBalance(receipt.estimatedContracts)} if ${market.outcomeLabel ?: sideWord}",
      style = MaterialTheme.typography.bodyMedium,
      color = CalovanColors.TextSecondary,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(12.dp))
    CalovanButton(
      text = "Done",
      onClick = onDone,
      style = CalovanButtonStyle.OUTLINE,
      modifier = Modifier.fillMaxWidth(),
    )
  }
}
