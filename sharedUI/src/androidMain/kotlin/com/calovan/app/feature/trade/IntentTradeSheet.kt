package com.calovan.app.feature.trade

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.AccountRepository
import com.calovan.app.data.AccountSnapshot
import com.calovan.app.data.AssetCatalogRepository
import com.calovan.app.data.CredentialParser
import com.calovan.app.data.MarketQuote
import com.calovan.app.data.MarketsRepository
import com.calovan.app.data.SetupNeed
import com.calovan.app.data.assetKey
import com.calovan.app.data.formatPrice
import com.calovan.app.data.formatPriceLike
import com.calovan.app.design.AssetIcon
import com.calovan.app.design.FlareButton
import com.calovan.app.design.FlareButtonStyle
import com.calovan.app.design.FlareColors
import com.calovan.app.design.FlareIcons
import com.calovan.app.design.FlareSheet
import com.calovan.app.design.LocalFinishSetup
import com.calovan.app.design.LocalTransactionExplorer
import com.calovan.app.design.LocalVenue
import com.calovan.app.design.Outcome
import com.calovan.app.design.OutcomeIcon
import com.calovan.app.design.SlideToConfirm
import com.calovan.app.design.TradeVenuePickerSheet
import com.calovan.app.design.TransactionExplorer
import com.calovan.app.design.resolveMarketIdentity
import com.calovan.app.di.FlareAppHost
import com.calovan.app.di.VenueSummary
import com.calovan.app.feature.onboarding.LocalCredentialParser
import com.calovan.app.store.DEFAULT_ENABLED_VENUE_IDS
import com.calovan.app.venue.Venue
import com.calovan.app.venue.model.ActionKind
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.OrderSide
import com.calovan.app.venue.model.OrderType
import java.util.Locale
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.truncate
import kotlinx.coroutines.delay
import org.koin.compose.KoinIsolatedContext
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/** The market selected by long-pressing a row in Markets. */
data class IntentTradeTarget(
  val canonicalId: String,
  val spot: Boolean = false,
)

private const val PREFS_NAME = "flare_intent_trade"
private const val KEY_AMOUNT_USD = "intentTradeAmountUsd"
private const val DEFAULT_AMOUNT_USD = 100.0

/**
 * Hosts the quick-trade sentence sheet directly over Markets with isolated per-venue Koin and
 * [ViewModelStoreOwner] scoping, live orderbook streaming, multi-venue switching, and bottom-bar
 * confirmation callbacks.
 */
@Composable
fun IntentTradeSheetHost(
  target: IntentTradeTarget,
  host: FlareAppHost,
  rootVenueId: String,
  venues: List<Venue>,
  venueSummaries: List<VenueSummary>,
  venueSnapshots: Map<String, AccountSnapshot>,
  defaultVenueId: String,
  enabledVenueIds: Set<String>,
  finishSetupForVenue: (String) -> (SetupNeed) -> Unit,
  onOpenMarket: (canonicalId: String, venueId: String) -> Unit,
  onOpenSetup: (venueId: String) -> Unit,
  onDismiss: () -> Unit,
  onPlaced: (Double) -> Unit = {},
) {
  val unifiedCatalog by host.unifiedMarketsRepository.catalog.collectAsStateWithLifecycle()
  val initialResolved =
    remember(target.canonicalId) {
      val market =
        unifiedCatalog.marketByCanonicalId(target.canonicalId)
          ?: unifiedCatalog.markets.firstOrNull { m ->
            m.listings.any { it.marketId.equals(target.canonicalId, ignoreCase = true) }
          }
      if (market == null) {
        defaultVenueId to target.canonicalId
      } else {
        val enabled = enabledVenueIds.ifEmpty { DEFAULT_ENABLED_VENUE_IDS }
        val resolved =
          TradeVenueResolver.resolveInitialTarget(
            market = market,
            defaultVenueId = defaultVenueId,
            enabledVenueIds = enabled,
            summaries = venueSummaries,
            snapshots = venueSnapshots,
          )
        resolved.venueId to resolved.marketId
      }
    }

  var activeVenueId by remember(target.canonicalId) { mutableStateOf(initialResolved.first) }
  var activeMarketId by remember(target.canonicalId) { mutableStateOf(initialResolved.second) }
  var showVenuePicker by remember { mutableStateOf(false) }
  var sheetBusy by remember { mutableStateOf(false) }
  var placedAmount by remember { mutableStateOf<Double?>(null) }

  val targetVenue = host.venueById(activeVenueId) ?: venues.first()
  val targetContainer = remember(host, targetVenue.descriptor.id) { host.containerFor(targetVenue) }
  val isNonRootVenue = !targetVenue.descriptor.id.equals(rootVenueId, ignoreCase = true)

  val venueStores = remember(target.canonicalId) { mutableMapOf<String, ViewModelStore>() }
  DisposableEffect(target.canonicalId) {
    onDispose {
      venueStores.values.forEach(ViewModelStore::clear)
      venueStores.clear()
    }
  }
  val storeOwner =
    remember(activeVenueId) {
      val store = venueStores.getOrPut(activeVenueId.lowercase()) { ViewModelStore() }
      object : ViewModelStoreOwner {
        override val viewModelStore: ViewModelStore = store
      }
    }

  DisposableEffect(targetContainer, isNonRootVenue) {
    val tradeAccounts =
      if (isNonRootVenue) {
        targetContainer.koinApplication.koin.getOrNull<AccountRepository>()
      } else null
    tradeAccounts?.setForeground(true)
    onDispose { tradeAccounts?.setForeground(false) }
  }

  LaunchedEffect(targetContainer, targetVenue.descriptor.id) {
    val repo = targetContainer.koinApplication.koin.getOrNull<MarketsRepository>()
    if (repo != null) {
      if (repo.catalog.value.quotes.isEmpty()) {
        runSuspendCatching { repo.refresh() }
      }
      if (isNonRootVenue) {
        runSuspendCatching { repo.connectLive() }
      }
    }
  }

  val canonical =
    remember(target.canonicalId, activeVenueId, activeMarketId, unifiedCatalog) {
      unifiedCatalog.marketByCanonicalId(target.canonicalId)
        ?: unifiedCatalog.marketForVenueListing(activeVenueId, activeMarketId)
    }
  val venueOptions =
    remember(canonical, activeVenueId, venueSummaries, venueSnapshots, venues, enabledVenueIds) {
      if (canonical == null) {
        emptyList()
      } else {
        val enabled = enabledVenueIds.ifEmpty { DEFAULT_ENABLED_VENUE_IDS }
        val filtered =
          canonical.copy(
            listings =
              canonical.listings
                .filter { it.venueId.lowercase() in enabled }
                .ifEmpty { canonical.listings },
          )
        TradeVenueResolver.buildOptions(
          market = filtered,
          selectedVenueId = activeVenueId,
          venues = venues.map { it.descriptor },
          summaries = venueSummaries,
          snapshots = venueSnapshots,
        )
      }
    }

  fun closeSheet() {
    val amount = placedAmount
    onDismiss()
    if (amount != null) {
      onPlaced(amount)
    }
  }

  FlareSheet(
    title = null,
    onDismiss = ::closeSheet,
    dismissible = !sheetBusy,
  ) {
    key(activeVenueId, activeMarketId) {
      val finishSetup = remember(activeVenueId) { finishSetupForVenue(activeVenueId) }
      KoinIsolatedContext(context = targetContainer.koinApplication) {
        CompositionLocalProvider(
          LocalViewModelStoreOwner provides storeOwner,
          LocalTransactionExplorer provides
            remember(targetVenue) { TransactionExplorer(targetVenue.descriptor.explorer) },
          LocalVenue provides targetVenue.descriptor,
          LocalCredentialParser provides koinInject<CredentialParser>(),
          LocalFinishSetup provides finishSetup,
        ) {
          IntentTradeSheetBody(
            marketAddress = activeMarketId,
            venueOptions = venueOptions,
            onOpenVenuePicker = { showVenuePicker = true },
            onOpenMarket = {
              onDismiss()
              onOpenMarket(target.canonicalId, activeVenueId)
            },
            onOpenSetup = {
              onDismiss()
              onOpenSetup(activeVenueId)
            },
            onFinishSetup = { need ->
              onDismiss()
              finishSetup(need)
            },
            onBusyChange = { sheetBusy = it },
            onRecordPlaced = { amount -> placedAmount = amount },
            onDone = ::closeSheet,
          )
        }
      }
    }
  }

  if (showVenuePicker && venueOptions.size > 1) {
    TradeVenuePickerSheet(
      symbol = canonical?.symbol ?: "Market",
      options = venueOptions,
      onSelect = { option ->
        showVenuePicker = false
        if (
          !option.venueId.equals(activeVenueId, ignoreCase = true) ||
            option.marketId != activeMarketId
        ) {
          activeVenueId = option.venueId
          activeMarketId = option.marketId
        }
      },
      onDismiss = { showVenuePicker = false },
    )
  }
}

@Composable
private fun IntentTradeSheetBody(
  marketAddress: String,
  venueOptions: List<TradeVenueOption>,
  onOpenVenuePicker: () -> Unit,
  onOpenMarket: () -> Unit,
  onOpenSetup: () -> Unit,
  onFinishSetup: (SetupNeed) -> Unit,
  onBusyChange: (Boolean) -> Unit,
  onRecordPlaced: (Double) -> Unit,
  onDone: () -> Unit,
  viewModel: TradeViewModel = koinViewModel(),
) {
  val context = LocalContext.current
  val prefs = remember(context) { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
  val initialAmountUsd =
    remember(prefs) {
      val stored =
        java.lang.Double.longBitsToDouble(
          prefs.getLong(KEY_AMOUNT_USD, java.lang.Double.doubleToRawLongBits(DEFAULT_AMOUNT_USD)),
        )
      if (stored.isFinite() && stored > 0.0) stored else DEFAULT_AMOUNT_USD
    }

  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val assetCatalog: AssetCatalogRepository = koinInject()
  val assets by assetCatalog.assets.collectAsStateWithLifecycle()

  var side by remember { mutableStateOf(OrderSide.BUY) }
  var amountUsd by remember { mutableDoubleStateOf(initialAmountUsd) }
  var amountField by remember {
    val initial = formatAmountString(initialAmountUsd)
    mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
  }
  var amountFocused by remember { mutableStateOf(false) }
  var submitPending by remember { mutableStateOf(false) }
  var reportedPlacement by remember { mutableStateOf(false) }

  LaunchedEffect(viewModel, marketAddress) {
    viewModel.onIntent(TradeIntent.SelectMarket(marketAddress))
    viewModel.onIntent(TradeIntent.SetOrderType(OrderType.MARKET))
    viewModel.followMarketDetails()
  }

  DisposableEffect(viewModel) {
    onDispose {
      if (viewModel.uiState.value.orderSent) {
        viewModel.onIntent(TradeIntent.DismissOrderReceipt)
      }
    }
  }

  val quote = state.quote
  val entryPrice =
    remember(state, side) {
      state.entryPrice(side)?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
        ?: quote?.markPrice?.takeIf { it.isFinite() && it > 0.0 }
    }

  // Translate the USD margin amount in the sentence into base-asset size for TradeViewModel.
  LaunchedEffect(
    amountField.text,
    amountUsd,
    side,
    state.leverage,
    quote?.market?.id,
    entryPrice,
  ) {
    val activeQuote = quote ?: return@LaunchedEffect
    val parsed = amountField.text.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
    if (parsed == null) {
      if (state.sizeInput.isNotEmpty()) {
        viewModel.onIntent(TradeIntent.SetSize(""))
      }
      return@LaunchedEffect
    }
    val entry = entryPrice ?: return@LaunchedEffect
    val isSpot = activeQuote.market.kind == MarketKind.SPOT
    val effLeverage = if (isSpot) 1.0 else state.leverage.coerceAtLeast(1).toDouble()
    val raw = parsed * effLeverage / entry
    val decimals = activeQuote.market.sizeDecimals.coerceIn(0, 8)
    val factor = 10.0.pow(decimals)
    val floored = floor(raw * factor + 1e-9) / factor
    val sizeText =
      if (floored > 0.0) {
        trimTrailingZeros(String.format(Locale.US, "%.${decimals}f", floored))
      } else {
        ""
      }
    if (sizeText != state.sizeInput) {
      viewModel.onIntent(TradeIntent.SetSize(sizeText))
    }
  }

  LaunchedEffect(state.orderBusy, submitPending) { onBusyChange(state.orderBusy || submitPending) }

  LaunchedEffect(state.orderSent, state.transaction) {
    if (state.orderSent && state.transaction is ActionState.Committed && !reportedPlacement) {
      reportedPlacement = true
      onRecordPlaced(amountUsd)
    }
  }

  LaunchedEffect(submitPending, state.feeReviewPrepared, state.feeReviewLoading) {
    if (submitPending && state.feeReviewPrepared && !state.feeReviewLoading) {
      submitPending = false
      if (!state.orderFeePaymentBlocked && state.feeReviewError == null) {
        viewModel.onIntent(TradeIntent.Submit(side))
      }
    }
  }

  if (quote == null) {
    Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
      CircularProgressIndicator(color = FlareColors.TextSecondary, modifier = Modifier.size(28.dp))
    }
    return
  }

  if (state.orderSent) {
    IntentTradeResultContent(
      state = state,
      side = side,
      quote = quote,
      onRetry = { viewModel.onIntent(TradeIntent.DismissOrderReceipt) },
      onDone = onDone,
    )
    return
  }

  fun updateAmount(newAmount: Double) {
    if (!newAmount.isFinite() || newAmount <= 0.0) return
    amountUsd = newAmount
    prefs.edit().putLong(KEY_AMOUNT_USD, java.lang.Double.doubleToRawLongBits(newAmount)).apply()
    val formatted = formatAmountString(newAmount)
    amountField = TextFieldValue(formatted, TextRange(formatted.length))
  }

  IntentTradeComposerContent(
    state = state,
    quote = quote,
    asset = assets[assetKey(quote.market.symbol)],
    side = side,
    venueOptions = venueOptions,
    amountField = amountField,
    amountFocused = amountFocused,
    submitPending = submitPending,
    onToggleSide = { side = if (side == OrderSide.BUY) OrderSide.SELL else OrderSide.BUY },
    onAmountFieldChange = { incoming ->
      val cleaned = sanitizeAmountInput(incoming.text)
      val adjustedSelection =
        TextRange(
          incoming.selection.start.coerceAtMost(cleaned.length),
          incoming.selection.end.coerceAtMost(cleaned.length),
        )
      amountField = incoming.copy(text = cleaned, selection = adjustedSelection)
      val parsed = cleaned.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
      if (parsed != null) {
        amountUsd = parsed
        prefs.edit().putLong(KEY_AMOUNT_USD, java.lang.Double.doubleToRawLongBits(parsed)).apply()
      }
    },
    onAmountFocusChange = { focused ->
      amountFocused = focused
      if (focused) {
        amountField = amountField.copy(selection = TextRange(0, amountField.text.length))
      }
    },
    onApplyAmountShortcut = ::updateAmount,
    onSetLeverage = { value ->
      val clamped = value.coerceIn(1, quote.market.maxLeverage.coerceIn(1, 100))
      if (clamped != state.leverage) {
        viewModel.onIntent(TradeIntent.SetLeverage(clamped))
      }
    },
    onPrefetchFees = { viewModel.onIntent(TradeIntent.PrefetchOrderFees(side)) },
    onOpenVenuePicker = onOpenVenuePicker,
    onOpenMarket = onOpenMarket,
    onOpenSetup = onOpenSetup,
    onFinishSetup = onFinishSetup,
    onPlace = {
      if (state.feeReviewPrepared && !state.orderFeesNeedRetry) {
        viewModel.onIntent(TradeIntent.Submit(side))
      } else {
        submitPending = true
        viewModel.onIntent(TradeIntent.PrepareOrderFees(side))
      }
    },
  )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IntentTradeComposerContent(
  state: TradeUiState,
  quote: MarketQuote,
  asset: com.calovan.app.data.AssetMetadata?,
  side: OrderSide,
  venueOptions: List<TradeVenueOption>,
  amountField: TextFieldValue,
  amountFocused: Boolean,
  submitPending: Boolean,
  onToggleSide: () -> Unit,
  onAmountFieldChange: (TextFieldValue) -> Unit,
  onAmountFocusChange: (Boolean) -> Unit,
  onApplyAmountShortcut: (Double) -> Unit,
  onSetLeverage: (Int) -> Unit,
  onPrefetchFees: () -> Unit,
  onOpenVenuePicker: () -> Unit,
  onOpenMarket: () -> Unit,
  onOpenSetup: () -> Unit,
  onFinishSetup: (SetupNeed) -> Unit,
  onPlace: () -> Unit,
) {
  val venue = LocalVenue.current
  val focusManager = LocalFocusManager.current
  val haptics = LocalHapticFeedback.current
  val amountFocusRequester = remember { FocusRequester() }

  val isSpot = quote.market.kind == MarketKind.SPOT
  val isBuy = side == OrderSide.BUY
  val unavailable = state.capabilities.unavailableReason(ActionKind.TRADING)
  val setupNeed =
    if (unavailable != null && unavailable == state.setupNeed?.reason) state.setupNeed else null
  val inputError = if (state.sizeInput.isEmpty()) null else state.orderInputError(side)
  val balanceKnown = if (isSpot && !isBuy) state.baseBalance != null else state.quoteBalance != null
  val canPlace =
    state.tradingEnabled &&
      unavailable == null &&
      inputError == null &&
      state.sizeInput.isNotEmpty() &&
      !state.orderBusy &&
      balanceKnown
  val needsAccountSetup = setupNeed != null || state.tradingKeyAddress == null
  val canSlide = if (needsAccountSetup) !state.orderBusy else canPlace

  LaunchedEffect(canPlace, side, state.sizeInput, state.leverage) {
    if (!canPlace) return@LaunchedEffect
    delay(400L)
    onPrefetchFees()
  }

  val sentenceStyle =
    MaterialTheme.typography.headlineMedium.copy(
      fontSize = 27.sp,
      lineHeight = 36.sp,
      fontWeight = FontWeight.Medium,
      fontFeatureSettings = "tnum",
    )

  Column(
    modifier =
      Modifier.fillMaxWidth().padding(top = 6.dp).clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
      ) {
        focusManager.clearFocus()
      },
  ) {
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
      itemVerticalAlignment = Alignment.CenterVertically,
    ) {
      if (isSpot) {
        SideToken(
          isSpot = true,
          isBuy = isBuy,
          style = sentenceStyle,
          onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onToggleSide()
          },
        )
        AmountToken(
          value = amountField,
          focused = amountFocused,
          enabled = !state.orderBusy && !submitPending,
          style = sentenceStyle,
          focusRequester = amountFocusRequester,
          onValueChange = onAmountFieldChange,
          onFocusChange = onAmountFocusChange,
        )
        Text("of", style = sentenceStyle, color = FlareColors.TextPrimary)
        MarketToken(quote = quote, asset = asset, style = sentenceStyle, onClick = onOpenMarket)
        if (venueOptions.size > 1) {
          Text("on", style = sentenceStyle, color = FlareColors.TextPrimary)
          VenueToken(
            venueName = venue.displayName,
            style = sentenceStyle,
            onClick = {
              haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              focusManager.clearFocus()
              onOpenVenuePicker()
            },
          )
        }
      } else {
        Text("Open", style = sentenceStyle, color = FlareColors.TextPrimary)
        Text("a", style = sentenceStyle, color = FlareColors.TextPrimary)
        SideToken(
          isSpot = false,
          isBuy = isBuy,
          style = sentenceStyle,
          onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onToggleSide()
          },
        )
        Text("on", style = sentenceStyle, color = FlareColors.TextPrimary)
        MarketToken(quote = quote, asset = asset, style = sentenceStyle, onClick = onOpenMarket)
        if (venueOptions.size > 1) {
          Text("via", style = sentenceStyle, color = FlareColors.TextPrimary)
          VenueToken(
            venueName = venue.displayName,
            style = sentenceStyle,
            onClick = {
              haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              focusManager.clearFocus()
              onOpenVenuePicker()
            },
          )
        }
        Text("with", style = sentenceStyle, color = FlareColors.TextPrimary)
        AmountToken(
          value = amountField,
          focused = amountFocused,
          enabled = !state.orderBusy && !submitPending,
          style = sentenceStyle,
          focusRequester = amountFocusRequester,
          onValueChange = onAmountFieldChange,
          onFocusChange = onAmountFocusChange,
        )
        Text("at", style = sentenceStyle, color = FlareColors.TextPrimary)
        LeverageToken(
          leverage = state.leverage,
          maxLeverage = quote.market.maxLeverage.coerceIn(1, 100),
          fixed = state.positionLeverage != null,
          style = sentenceStyle,
          onSelect = { next ->
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onSetLeverage(next)
          },
        )
        Text("leverage", style = sentenceStyle, color = FlareColors.TextPrimary)
      }
    }

    Spacer(Modifier.height(26.dp))

    if (amountFocused) {
      AmountShortcutRow(
        availableQuote = state.quoteBalance,
        onSelectAmount = { amount ->
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onApplyAmountShortcut(amount)
        },
        onDone = { focusManager.clearFocus() },
      )
      Spacer(Modifier.height(12.dp))
    } else if (!needsAccountSetup) {
      val notice =
        inputError
          ?: unavailable
          ?: state.feeReviewError
          ?: state.orderError
          ?: (if (balanceKnown) null else "Checking your balance…")
      if (notice != null) {
        Text(
          text = notice,
          style = MaterialTheme.typography.bodySmall,
          color = if (inputError != null) FlareColors.Negative else FlareColors.TextSecondary,
          textAlign = TextAlign.Center,
          modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        )
      }
    }

    val slideLabel =
      if (isSpot) {
        if (isBuy) "Slide to buy" else "Slide to sell"
      } else {
        if (isBuy) "Slide to long" else "Slide to short"
      }
    SlideToConfirm(
      label = slideLabel,
      tint = if (isBuy) FlareColors.Positive else FlareColors.Negative,
      onTint = if (isBuy) Color.Black else Color.White,
      enabled = canSlide,
      working = submitPending || state.orderBusy,
      onConfirm = {
        focusManager.clearFocus()
        when {
          setupNeed != null -> onFinishSetup(setupNeed)
          state.tradingKeyAddress == null -> onOpenSetup()
          else -> onPlace()
        }
      },
    )

    IntentTradeFooter(
      state = state,
      quote = quote,
      side = side,
      isSpot = isSpot,
      modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    )
  }
}

@Composable
private fun SideToken(
  isSpot: Boolean,
  isBuy: Boolean,
  style: androidx.compose.ui.text.TextStyle,
  onClick: () -> Unit,
) {
  val label = if (isSpot) (if (isBuy) "Buy" else "Sell") else (if (isBuy) "long" else "short")
  Box(
    modifier =
      Modifier.clip(RoundedCornerShape(12.dp))
        .background(FlareColors.Elevated)
        .semantics {
          contentDescription =
            if (isSpot) "$label. Tap to switch between buy and sell"
            else "$label position. Tap to switch between long and short"
        }
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 2.dp),
  ) {
    Text(
      text = label,
      style = style,
      color = if (isBuy) FlareColors.Positive else FlareColors.Negative,
    )
  }
}

@Composable
private fun MarketToken(
  quote: MarketQuote,
  asset: com.calovan.app.data.AssetMetadata?,
  style: androidx.compose.ui.text.TextStyle,
  onClick: () -> Unit,
) {
  val identity = remember(quote.market, asset) { resolveMarketIdentity(quote.market, asset) }
  Row(
    modifier =
      Modifier.clip(RoundedCornerShape(12.dp))
        .background(FlareColors.Elevated)
        .semantics { contentDescription = "Open full ${quote.market.symbol} trade screen" }
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    AssetIcon(asset = identity, size = 24.dp)
    Text(text = quote.market.symbol, style = style, color = FlareColors.TextPrimary)
  }
}

@Composable
private fun VenueToken(
  venueName: String,
  style: androidx.compose.ui.text.TextStyle,
  onClick: () -> Unit,
) {
  Row(
    modifier =
      Modifier.clip(RoundedCornerShape(12.dp))
        .background(FlareColors.Elevated)
        .semantics { contentDescription = "Exchange $venueName. Tap to switch exchange" }
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(text = venueName, style = style, color = FlareColors.TextPrimary)
    Icon(
      imageVector = FlareIcons.ChevronDown,
      contentDescription = null,
      tint = FlareColors.TextSecondary,
      modifier = Modifier.size(14.dp),
    )
  }
}

@Composable
private fun AmountToken(
  value: TextFieldValue,
  focused: Boolean,
  enabled: Boolean,
  style: androidx.compose.ui.text.TextStyle,
  focusRequester: FocusRequester,
  onValueChange: (TextFieldValue) -> Unit,
  onFocusChange: (Boolean) -> Unit,
) {
  Row(
    modifier =
      Modifier.clip(RoundedCornerShape(12.dp))
        .background(if (focused) FlareColors.BorderDefault else FlareColors.Elevated)
        .clickable(enabled = enabled) { focusRequester.requestFocus() }
        .padding(horizontal = 10.dp, vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text("$", style = style, color = FlareColors.TextTertiary)
    Spacer(Modifier.width(2.dp))
    BasicTextField(
      value = value,
      onValueChange = onValueChange,
      enabled = enabled,
      singleLine = true,
      textStyle = style.copy(color = FlareColors.TextPrimary),
      cursorBrush = SolidColor(FlareColors.Positive),
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
      modifier =
        Modifier.focusRequester(focusRequester)
          .onFocusChanged { onFocusChange(it.isFocused) }
          .width(IntrinsicSize.Min)
          .widthIn(min = 24.dp, max = 140.dp)
          .semantics { contentDescription = "Amount, ${value.text} dollars" },
      decorationBox = { inner ->
        if (value.text.isEmpty()) {
          Text("0", style = style, color = FlareColors.TextTertiary)
        }
        inner()
      },
    )
  }
}

@Composable
private fun LeverageToken(
  leverage: Int,
  maxLeverage: Int,
  fixed: Boolean,
  style: androidx.compose.ui.text.TextStyle,
  onSelect: (Int) -> Unit,
) {
  val stops = remember(maxLeverage) { intentLeverageStops(maxLeverage) }
  var menuExpanded by remember { mutableStateOf(false) }
  val density = LocalDensity.current
  val stepPx = with(density) { 18.dp.toPx() }
  val latestLeverage by rememberUpdatedState(leverage)
  val latestOnSelect by rememberUpdatedState(onSelect)

  Box {
    var dragAccum by remember { mutableFloatStateOf(0f) }
    var scrubStartIndex by remember { mutableStateOf<Int?>(null) }
    Row(
      modifier =
        Modifier.clip(RoundedCornerShape(12.dp))
          .background(FlareColors.Elevated)
          .semantics {
            contentDescription =
              if (fixed) "Leverage ${leverage}x, locked to open position"
              else "Leverage ${leverage}x. Tap or drag vertically to adjust"
          }
          .then(
            if (fixed) {
              Modifier
            } else {
              Modifier.clickable(role = Role.Button) { menuExpanded = true }
                .pointerInput(stops) {
                  detectVerticalDragGestures(
                    onDragStart = {
                      dragAccum = 0f
                      scrubStartIndex = stops.indexOfLast { it <= latestLeverage }.coerceAtLeast(0)
                    },
                    onVerticalDrag = { change, dragAmount ->
                      change.consume()
                      dragAccum += dragAmount
                      val startIdx = scrubStartIndex ?: return@detectVerticalDragGestures
                      val steps = truncate(-dragAccum / stepPx).toInt()
                      val targetIdx = (startIdx + steps).coerceIn(0, stops.lastIndex)
                      val next = stops[targetIdx]
                      if (next != latestLeverage) {
                        latestOnSelect(next)
                      }
                    },
                    onDragEnd = { scrubStartIndex = null },
                    onDragCancel = { scrubStartIndex = null },
                  )
                }
            },
          )
          .padding(horizontal = 10.dp, vertical = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text(text = "${leverage}×", style = style, color = FlareColors.TextPrimary)
      if (!fixed) {
        Icon(
          imageVector = FlareIcons.ChevronUpDown,
          contentDescription = null,
          tint = FlareColors.TextTertiary,
          modifier = Modifier.size(14.dp),
        )
      }
    }

    if (!fixed) {
      DropdownMenu(
        expanded = menuExpanded,
        onDismissRequest = { menuExpanded = false },
        containerColor = FlareColors.Surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, FlareColors.BorderSubtle),
      ) {
        stops.asReversed().forEach { stop ->
          val selected = stop == leverage
          DropdownMenuItem(
            text = {
              Text(
                text = "${stop}×",
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = if (selected) FlareColors.TextPrimary else FlareColors.TextSecondary,
              )
            },
            trailingIcon =
              if (selected) {
                {
                  Icon(
                    imageVector = FlareIcons.Check,
                    contentDescription = null,
                    tint = FlareColors.Positive,
                    modifier = Modifier.size(16.dp),
                  )
                }
              } else {
                null
              },
            onClick = {
              menuExpanded = false
              onSelect(stop)
            },
          )
        }
      }
    }
  }
}

@Composable
private fun AmountShortcutRow(
  availableQuote: Double?,
  onSelectAmount: (Double) -> Unit,
  onDone: () -> Unit,
) {
  val shortcuts =
    remember(availableQuote) {
      val avail =
        availableQuote?.takeIf { it.isFinite() && it > 0.0 } ?: return@remember emptyList()
      listOf("25%" to avail * 0.25, "50%" to avail * 0.50, "Max" to avail * 0.98)
    }
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    shortcuts.forEach { (label, value) ->
      Box(
        modifier =
          Modifier.height(32.dp)
            .clip(CircleShape)
            .background(FlareColors.Elevated)
            .clickable(role = Role.Button) { onSelectAmount(value) }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = label,
          style = MaterialTheme.typography.labelMedium,
          color = FlareColors.TextPrimary,
        )
      }
    }
    Spacer(Modifier.weight(1f))
    Text(
      text = "Done",
      style = MaterialTheme.typography.labelLarge,
      color = FlareColors.TextPrimary,
      modifier =
        Modifier.clip(CircleShape)
          .clickable(role = Role.Button, onClick = onDone)
          .padding(horizontal = 10.dp, vertical = 6.dp),
    )
  }
}

@Composable
private fun IntentTradeFooter(
  state: TradeUiState,
  quote: MarketQuote,
  side: OrderSide,
  isSpot: Boolean,
  modifier: Modifier = Modifier,
) {
  val venue = LocalVenue.current
  val estimate = remember(state, side) { state.orderEstimate(side) }
  val text =
    remember(quote.markPrice, isSpot, estimate?.estLiquidationPrice, state.feeReview, venue.chain) {
      buildList {
          add("Mark ${formatPrice(quote.markPrice)}")
          if (!isSpot) {
            estimate?.estLiquidationPrice?.let { liq ->
              add("Liq. ${formatPriceLike(liq, quote.markPrice)}")
            }
          }
          if (state.feeReview != null) {
            add("Fee ${state.orderNetworkFeeText(venue.chain)}")
          }
        }
        .joinToString("  ·  ")
    }
  Text(
    text = text,
    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
    color = FlareColors.TextTertiary,
    textAlign = TextAlign.Center,
    modifier = modifier,
  )
}

@Composable
private fun IntentTradeResultContent(
  state: TradeUiState,
  side: OrderSide,
  quote: MarketQuote,
  onRetry: () -> Unit,
  onDone: () -> Unit,
) {
  val failed = state.transaction is ActionState.Failed || state.orderError != null
  val pending = state.transaction is ActionState.Pending || state.orderBusy
  val isSpot = quote.market.kind == MarketKind.SPOT
  val symbol = quote.market.symbol
  val title =
    when {
      failed -> "Order not placed"
      pending -> "Placing your order…"
      isSpot -> if (side == OrderSide.BUY) "Bought $symbol" else "Sold $symbol"
      else -> if (side == OrderSide.BUY) "Long on $symbol is open" else "Short on $symbol is open"
    }

  Column(
    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    if (pending && !failed) {
      Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
          color = FlareColors.TextSecondary,
          strokeWidth = 2.5.dp,
          modifier = Modifier.size(32.dp),
        )
      }
    } else {
      OutcomeIcon(if (failed) Outcome.FAILURE else Outcome.SUCCESS)
    }

    Text(
      text = title,
      style = MaterialTheme.typography.headlineSmall,
      color = FlareColors.TextPrimary,
      textAlign = TextAlign.Center,
    )

    if (failed) {
      Text(
        text = state.orderError ?: "Your order wasn’t placed.",
        style = MaterialTheme.typography.bodyMedium,
        color = FlareColors.TextSecondary,
        textAlign = TextAlign.Center,
      )
    }

    Spacer(Modifier.height(10.dp))

    if (failed) {
      FlareButton(text = "Try again", onClick = onRetry, modifier = Modifier.fillMaxWidth())
    } else {
      FlareButton(
        text = "Done",
        onClick = onDone,
        style = FlareButtonStyle.OUTLINE,
        enabled = !pending,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

private fun intentLeverageStops(max: Int): List<Int> =
  listOf(1, 2, 3, 5, 10, 15, 20, 25, 30, 40, 50, 75, 100).filter { it < max } + max

private fun formatAmountString(value: Double): String =
  if (value >= 100.0) {
    floor(value).toLong().toString()
  } else {
    trimTrailingZeros(String.format(Locale.US, "%.2f", value))
  }

private fun trimTrailingZeros(number: String): String {
  if (!number.contains('.')) return number
  return number.trimEnd('0').trimEnd('.')
}

private fun sanitizeAmountInput(raw: String): String {
  var dotSeen = false
  return buildString(raw.length) {
    for (ch in raw) {
      when {
        ch.isDigit() -> append(ch)
        ch == '.' && !dotSeen -> {
          dotSeen = true
          append(ch)
        }
      }
    }
  }
}
