package com.calovan.app.feature.trade

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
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
import com.calovan.app.design.CalovanButton
import com.calovan.app.design.CalovanButtonStyle
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanSheet
import com.calovan.app.design.LocalFinishSetup
import com.calovan.app.design.LocalTransactionExplorer
import com.calovan.app.design.LocalVenue
import com.calovan.app.design.Outcome
import com.calovan.app.design.OutcomeIcon
import com.calovan.app.design.SlideToConfirm
import com.calovan.app.design.TradeVenuePickerSheet
import com.calovan.app.design.TransactionExplorer
import com.calovan.app.di.CalovanAppHost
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
  host: CalovanAppHost,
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

  CalovanSheet(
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
      CircularProgressIndicator(color = CalovanColors.TextSecondary, modifier = Modifier.size(28.dp))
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
        Text("of", style = sentenceStyle, color = CalovanColors.TextPrimary)
        MarketToken(quote = quote, asset = asset, style = sentenceStyle, onClick = onOpenMarket)
        if (venueOptions.size > 1) {
          Text("on", style = sentenceStyle, color = CalovanColors.TextPrimary)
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
        Text("Open", style = sentenceStyle, color = CalovanColors.TextPrimary)
        Text("a", style = sentenceStyle, color = CalovanColors.TextPrimary)
        SideToken(
          isSpot = false,
          isBuy = isBuy,
          style = sentenceStyle,
          onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onToggleSide()
          },
        )
        Text("on", style = sentenceStyle, color = CalovanColors.TextPrimary)
        MarketToken(quote = quote, asset = asset, style = sentenceStyle, onClick = onOpenMarket)
        if (venueOptions.size > 1) {
          Text("via", style = sentenceStyle, color = CalovanColors.TextPrimary)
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
        Text("with", style = sentenceStyle, color = CalovanColors.TextPrimary)
        AmountToken(
          value = amountField,
          focused = amountFocused,
          enabled = !state.orderBusy && !submitPending,
          style = sentenceStyle,
          focusRequester = amountFocusRequester,
          onValueChange = onAmountFieldChange,
          onFocusChange = onAmountFocusChange,
        )
        Text("at", style = sentenceStyle, color = CalovanColors.TextPrimary)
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
        Text("leverage", style = sentenceStyle, color = CalovanColors.TextPrimary)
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
          color = if (inputError != null) CalovanColors.Negative else CalovanColors.TextSecondary,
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
      tint = if (isBuy) CalovanColors.Positive else CalovanColors.Negative,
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
    color = CalovanColors.TextTertiary,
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
          color = CalovanColors.TextSecondary,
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
      color = CalovanColors.TextPrimary,
      textAlign = TextAlign.Center,
    )

    if (failed) {
      Text(
        text = state.orderError ?: "Your order wasn’t placed.",
        style = MaterialTheme.typography.bodyMedium,
        color = CalovanColors.TextSecondary,
        textAlign = TextAlign.Center,
      )
    }

    Spacer(Modifier.height(10.dp))

    if (failed) {
      CalovanButton(text = "Try again", onClick = onRetry, modifier = Modifier.fillMaxWidth())
    } else {
      CalovanButton(
        text = "Done",
        onClick = onDone,
        style = CalovanButtonStyle.OUTLINE,
        enabled = !pending,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

internal fun intentLeverageStops(max: Int): List<Int> =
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
