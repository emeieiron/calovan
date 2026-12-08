import SharedLogic
import SwiftUI
import UIKit

/// Which market the intent sheet trades.
struct IntentTradeTarget: Identifiable {
  let id: String
  var spot = false
}

/// An order as one sentence: "Open a long on BTC with $150 at 20× leverage". Each part is a word
/// you change in place, and a slide places it. Built on the trade view model, so validation, fees,
/// and the liquidation estimate are the trade page's own.
struct IntentTradeSheet: View {
  let sessionHost: IosCalovanSessionHost
  let canonicalId: String
  /// Opens the full trade page, for anything the sentence doesn't cover.
  let onOpenMarket: () -> Void
  let onOpenSetup: (_ venueId: String) -> Void
  let onFinishSetup: (_ venueId: String, _ need: SetupNeed) -> Void
  let onClose: () -> Void
  var onPlaced: ((Double) -> Void)? = nil

  @AppStorage("intentTradeAmountUsd") private var amountUsd: Double = 100
  @State private var activeVenueId: String
  @State private var activeMarketAddress: String
  @State private var showVenuePicker = false
  @State private var holder: ScopedViewModelHolder<TradeViewModel>? = nil
  @State private var preparedKey: String? = nil
  @State private var state: TradeUiState? = nil
  @State private var asset: AssetMetadata? = nil
  @State private var side: OrderSide = .buy
  @State private var amountText = ""
  @State private var submitPending = false
  @State private var reportedPlacement = false
  @State private var scrubStart: Int? = nil
  @FocusState private var amountFocused: Bool

  init(
    sessionHost: IosCalovanSessionHost,
    canonicalId: String,
    onOpenMarket: @escaping () -> Void,
    onOpenSetup: @escaping (_ venueId: String) -> Void,
    onFinishSetup: @escaping (_ venueId: String, _ need: SetupNeed) -> Void,
    onClose: @escaping () -> Void,
    onPlaced: ((Double) -> Void)? = nil
  ) {
    self.sessionHost = sessionHost
    self.canonicalId = canonicalId
    self.onOpenMarket = onOpenMarket
    self.onOpenSetup = onOpenSetup
    self.onFinishSetup = onFinishSetup
    self.onClose = onClose
    self.onPlaced = onPlaced
    let resolved = sessionHost.resolveTradeTarget(
      canonicalIdOrMarketId: canonicalId,
      preferredVenueId: nil
    )
    _activeVenueId = State(initialValue: resolved?.venueId ?? sessionHost.defaultVenueId.value)
    _activeMarketAddress = State(initialValue: resolved?.marketId ?? canonicalId)
  }

  private var runtime: IosCalovanRuntime {
    sessionHost.runtimeFor(venueId: activeVenueId)
  }

  private var venueOptions: [TradeVenueOption] {
    sessionHost.tradeVenueOptions(canonicalId: canonicalId, selectedVenueId: activeVenueId)
  }

  private var sessionKey: String { "\(activeVenueId)|\(activeMarketAddress)" }

  private var vm: TradeViewModel? { holder?.viewModel }

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      if let state, let quote = state.quote {
        if state.orderSent {
          IntentTradeResultView(
            state: state,
            side: side,
            quote: quote,
            onRetry: { vm?.onIntent(intent: TradeIntentDismissOrderReceipt.shared) },
            onDone: onClose
          )
        } else {
          composer(state: state, quote: quote)
        }
      } else {
        ProgressView()
          .tint(CalovanColors.textSecondary)
          .frame(maxWidth: .infinity, maxHeight: .infinity)
      }
    }
    .padding(.horizontal, CalovanSpacing.xxl)
    .padding(.top, 32)
    .padding(.bottom, 12)
    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
    .contentShape(Rectangle())
    .onTapGesture { amountFocused = false }
    .animation(CalovanMotion.settle, value: amountFocused)
    .onAppear(perform: prepare)
    .task(id: sessionKey) {
      prepare()
      guard let vm else { return }
      await withTaskGroup(of: Void.self) { group in
        group.addTask { @MainActor in
          await collectStateFlow(vm.uiState) { newState in
            apply(newState)
          }
        }
        // The order book prices a market order; without it there's no entry to size against.
        group.addTask {
          try? await vm.followMarketDetails()
        }
      }
    }
    .onDisappear {
      if state?.orderSent == true {
        vm?.onIntent(intent: TradeIntentDismissOrderReceipt.shared)
      }
      holder = nil
      preparedKey = nil
    }
    .sheet(isPresented: $showVenuePicker) {
      TradeVenuePickerSheet(
        symbol: state?.quote?.market.symbol ?? "Market",
        options: venueOptions,
        onSelect: { option in
          guard option.venueId != activeVenueId || option.marketId != activeMarketAddress else {
            return
          }
          holder = nil
          preparedKey = nil
          state = nil
          activeVenueId = option.venueId
          activeMarketAddress = option.marketId
        },
        onDismiss: { showVenuePicker = false }
      )
      .presentationDetents([.medium])
      .calovanSheetChrome()
    }
  }

  // MARK: - Setup

  /// Runs before the first frame, so the sentence opens already filled in.
  private func prepare() {
    guard preparedKey != sessionKey else { return }
    let activeRuntime = sessionHost.focusRuntime(venueId: activeVenueId)
    let scoped = ScopedViewModelHolder(runtime: activeRuntime) { $0.tradeViewModel() }
    holder = scoped
    preparedKey = sessionKey
    let vm = scoped.viewModel
    vm.onIntent(intent: TradeIntentSelectMarket(marketAddress: activeMarketAddress))
    vm.onIntent(intent: TradeIntentSetOrderType(type: .market))
    amountText = Self.amountString(amountUsd)
    let initial = vm.uiState.value
    state = initial
    asset = initial.quote.flatMap { activeRuntime.assetMetadata(symbol: $0.market.symbol) }
    syncSize()
  }

  private func apply(_ newState: TradeUiState) {
    let hadEntry = state.flatMap { entryPrice(in: $0) } != nil
    let prevSymbol = state?.quote?.market.symbol
    state = newState
    if let sym = newState.quote?.market.symbol, sym != prevSymbol || asset == nil {
      asset = runtime.assetMetadata(symbol: sym)
    }
    if newState.orderSent, newState.transaction is ActionStateCommitted, !reportedPlacement {
      reportedPlacement = true
      onPlaced?(amountUsd)
    }
    if !hadEntry, entryPrice(in: newState) != nil {
      syncSize()
    }
    // The slide asked for an order before its fees were known; place it once they are.
    guard submitPending, newState.feeReviewPrepared, !newState.feeReviewLoading else { return }
    submitPending = false
    if !newState.orderFeePaymentBlocked && newState.feeReviewError == nil {
      vm?.onIntent(intent: TradeIntentSubmit(side: side))
    }
  }

  // MARK: - Composer

  @ViewBuilder
  private func composer(state: TradeUiState, quote: MarketQuote) -> some View {
    let isSpot = quote.market.kind == .spot
    let unavailable = state.capabilities.unavailableReason(kind: .trading)
    let setupNeed =
      unavailable != nil && unavailable == state.setupNeed?.reason ? state.setupNeed : nil
    let inputError = state.sizeInput.isEmpty ? nil : state.orderInputError(side: side)
    // The margin check passes while the balance is unknown; a one-gesture order waits for it.
    let balanceKnown =
      isSpot && side == .sell ? state.baseBalance != nil : state.quoteBalance != nil
    let canPlace =
      state.tradingEnabled && unavailable == nil && inputError == nil && !state.sizeInput.isEmpty
      && !state.orderBusy && balanceKnown

    FlowLayout(spacing: 8, lineSpacing: 6) {
      if isSpot {
        sideToken(isSpot: true)
        amountToken(state: state)
        word("of")
        marketToken(quote: quote)
        if venueOptions.count > 1 {
          word("on")
          venueToken()
        }
      } else {
        word("Open")
        word("a")
        sideToken(isSpot: false)
        word("on")
        marketToken(quote: quote)
        if venueOptions.count > 1 {
          word("via")
          venueToken()
        }
        word("with")
        amountToken(state: state)
        word("at")
        leverageToken(state: state, quote: quote)
        word("leverage")
      }
    }
    .animation(CalovanMotion.move, value: side)

    Spacer(minLength: 20)

    let needsAccountSetup = setupNeed != nil || state.tradingKeyAddress == nil
    let canSlide = needsAccountSetup ? !state.orderBusy : canPlace

    if amountFocused {
      amountShortcutRow(state: state)
        .padding(.bottom, 10)
        .transition(.opacity)
    } else if !needsAccountSetup,
      let notice = inputError ?? (setupNeed == nil ? unavailable : nil)
        ?? state.feeReviewError ?? state.orderError
        ?? (balanceKnown || state.tradingKeyAddress == nil ? nil : "Checking your balance…")
    {
      Text(notice)
        .font(CalovanTypography.bodySmall)
        .foregroundStyle(inputError != nil ? CalovanColors.negative : CalovanColors.textSecondary)
        .frame(maxWidth: .infinity, alignment: .center)
        .multilineTextAlignment(.center)
        .padding(.bottom, 10)
    }

    SlideToConfirm(
      label: slideLabel(isSpot: isSpot),
      tint: side == .buy ? CalovanColors.positive : CalovanColors.negative,
      onTint: side == .buy ? Color.black : Color.white,
      enabled: canSlide,
      working: submitPending || state.orderBusy,
      onConfirm: {
        amountFocused = false
        if let setupNeed {
          onFinishSetup(activeVenueId, setupNeed)
        } else if state.tradingKeyAddress == nil {
          onOpenSetup(activeVenueId)
        } else {
          place()
        }
      }
    )

    footer(state: state, quote: quote, isSpot: isSpot)
      .padding(.top, 12)
      .task(id: prefetchKey(state: state, canPlace: canPlace)) {
        // Fees are fetched while the sentence settles, so a slide rarely waits on them.
        guard canPlace else { return }
        try? await Task.sleep(for: .milliseconds(400))
        guard !Task.isCancelled else { return }
        vm?.onIntent(intent: TradeIntentPrefetchOrderFees(side: side))
      }
  }

  private func word(_ text: String) -> some View {
    Text(text)
      .font(Self.sentenceFont)
      .foregroundStyle(CalovanColors.textPrimary)
  }

  private func sideToken(isSpot: Bool) -> some View {
    let isBuy = side == .buy
    let label = isSpot ? (isBuy ? "Buy" : "Sell") : (isBuy ? "long" : "short")
    return Button {
      CalovanHaptics.selection()
      side = isBuy ? .sell : .buy
    } label: {
      Text(label)
        .font(Self.sentenceFont)
        .foregroundStyle(isBuy ? CalovanColors.positive : CalovanColors.negative)
        .contentTransition(.opacity)
        .modifier(IntentToken())
    }
    .buttonStyle(.calovanPress)
    .accessibilityLabel(isSpot ? label : "\(label) position")
    .accessibilityHint("Switches between \(isSpot ? "buy and sell" : "long and short")")
  }

  private func venueToken() -> some View {
    Button {
      CalovanHaptics.selection()
      showVenuePicker = true
    } label: {
      HStack(spacing: 5) {
        Text(runtime.venue.descriptor.displayName)
          .font(Self.sentenceFont)
          .foregroundStyle(CalovanColors.textPrimary)
        Image(systemName: "chevron.down")
          .font(.system(size: 11, weight: .semibold))
          .foregroundStyle(CalovanColors.textSecondary)
      }
      .modifier(IntentToken())
    }
    .buttonStyle(.calovanPress)
    .accessibilityLabel("Exchange \(runtime.venue.descriptor.displayName)")
    .accessibilityHint("Switches which exchange executes this order")
  }

  private func marketToken(quote: MarketQuote) -> some View {
    let identity = AssetIdentityKt.resolveMarketIdentity(market: quote.market, metadata: asset)
    return Button(action: onOpenMarket) {
      HStack(spacing: 8) {
        CalovanAssetIconView(
          symbol: identity.symbol,
          iconUrl: identity.iconUrl,
          iconSha256: identity.iconSha256,
          size: 26
        )
        Text(quote.market.symbol)
          .font(Self.sentenceFont)
          .foregroundStyle(CalovanColors.textPrimary)
      }
      .modifier(IntentToken())
    }
    .buttonStyle(.calovanPress)
    .accessibilityHint("Opens the full \(quote.market.symbol) trade page")
  }

  private func amountToken(state: TradeUiState) -> some View {
    HStack(spacing: 2) {
      Text("$")
        .font(Self.sentenceFont)
        .foregroundStyle(CalovanColors.textTertiary)
      TextField("0", text: $amountText)
        .font(Self.sentenceFont)
        .foregroundStyle(CalovanColors.textPrimary)
        .keyboardType(.decimalPad)
        .focused($amountFocused)
        .fixedSize()
        .onChange(of: amountText) { _, text in
          if let value = Double(text), value > 0, value.isFinite {
            amountUsd = value
            syncSize()
          } else if vm?.uiState.value.sizeInput.isEmpty == false {
            // No amount, no order: the slide waits until there is one.
            vm?.onIntent(intent: TradeIntentSetSize(value: ""))
          }
        }
        .onChange(of: amountFocused) { _, focused in
          guard focused else { return }
          // Typing replaces the amount rather than appending to it.
          DispatchQueue.main.async {
            UIApplication.shared.sendAction(
              #selector(UIResponder.selectAll(_:)), to: nil, from: nil, for: nil)
          }
        }
    }
    .modifier(IntentToken(highlighted: amountFocused))
    .contentShape(Rectangle())
    .onTapGesture { amountFocused = true }
    .accessibilityElement(children: .combine)
    .accessibilityLabel("Amount, \(amountText) dollars")
  }

  /// Stands in for a keyboard toolbar, which a sheet without navigation doesn't show.
  private func amountShortcutRow(state: TradeUiState) -> some View {
    HStack(spacing: 8) {
      ForEach(amountShortcuts(state: state), id: \.label) { shortcut in
        Button {
          CalovanHaptics.selection()
          amountText = Self.amountString(shortcut.value)
        } label: {
          Text(shortcut.label)
            .font(CalovanTypography.labelMedium)
            .foregroundStyle(CalovanColors.textPrimary)
            .padding(.horizontal, 14)
            .frame(height: 32)
            .background(Capsule().fill(CalovanColors.elevated))
        }
        .buttonStyle(.calovanPress)
      }
      Spacer(minLength: 0)
      Button("Done") { amountFocused = false }
        .font(CalovanTypography.labelLarge)
        .foregroundStyle(CalovanColors.textPrimary)
        .frame(height: 32)
        .buttonStyle(.calovanPress)
    }
  }

  private func leverageToken(state: TradeUiState, quote: MarketQuote) -> some View {
    // A position's leverage is set when it opens; adding to it keeps that leverage.
    let fixed = state.positionLeverage != nil
    let stops = Self.leverageStops(upTo: Int(max(1, min(quote.market.maxLeverage, 100))))
    let label = HStack(spacing: 4) {
      Text("\(state.leverage)×")
        .font(Self.sentenceFont)
        .foregroundStyle(CalovanColors.textPrimary)
        .monospacedDigit()
        .contentTransition(.numericText(value: Double(state.leverage)))
      if !fixed {
        Image(systemName: "chevron.up.chevron.down")
          .font(.system(size: 13, weight: .semibold))
          .foregroundStyle(CalovanColors.textTertiary)
      }
    }
    .modifier(IntentToken())

    return Group {
      if fixed {
        label
      } else {
        Menu {
          Picker(
            "Leverage",
            selection: Binding(
              get: { Int(state.leverage) },
              set: { setLeverage($0) }
            )
          ) {
            ForEach(stops.reversed(), id: \.self) { Text("\($0)×").tag($0) }
          }
        } label: {
          label
        }
        .menuOrder(.fixed)
        // Dragging up or down steps through the stops, like turning a dial, without opening the menu.
        .simultaneousGesture(
          DragGesture(minimumDistance: 6)
            .onChanged { value in
              let start = scrubStart ?? Int(state.leverage)
              if scrubStart == nil { scrubStart = start }
              let from = stops.lastIndex(where: { $0 <= start }) ?? 0
              let steps = Int((-value.translation.height / 18).rounded(.towardZero))
              setLeverage(stops[min(max(0, from + steps), stops.count - 1)])
            }
            .onEnded { _ in scrubStart = nil }
        )
      }
    }
    .accessibilityElement(children: .combine)
    .accessibilityLabel("Leverage, \(state.leverage) times")
    .accessibilityHint(fixed ? "Set by your open position" : "Swipe up or down to adjust")
    .accessibilityAdjustableAction { direction in
      guard !fixed else { return }
      let current = Int(state.leverage)
      switch direction {
      case .increment: setLeverage(stops.first(where: { $0 > current }) ?? current)
      case .decrement: setLeverage(stops.last(where: { $0 < current }) ?? current)
      @unknown default: break
      }
    }
  }

  private func footer(state: TradeUiState, quote: MarketQuote, isSpot: Bool) -> some View {
    let estimate = state.orderEstimate(side: side)
    var parts = ["Mark \(MarketsRepositoryKt.formatPrice(value: quote.markPrice))"]
    if !isSpot, let liq = estimate?.estLiquidationPrice?.doubleValue {
      parts.append(
        "Liq. \(MarketsRepositoryKt.formatPriceLike(value: liq, reference: quote.markPrice))")
    }
    if state.feeReview != nil {
      parts.append("Fee \(state.orderNetworkFeeText(chain: runtime.venue.descriptor.chain))")
    }
    return Text(parts.joined(separator: "  ·  "))
      .font(CalovanTypography.labelSmall)
      .monospacedDigit()
      .foregroundStyle(CalovanColors.textTertiary)
      .frame(maxWidth: .infinity)
      .contentTransition(.numericText())
  }

  // MARK: - Actions

  private func setLeverage(_ value: Int) {
    guard let state, let quote = state.quote else { return }
    let clamped = min(max(1, value), Int(max(1, min(quote.market.maxLeverage, 100))))
    guard clamped != Int(state.leverage) else { return }
    CalovanHaptics.selection()
    vm?.onIntent(intent: TradeIntentSetLeverage(value: Int32(clamped)))
    DispatchQueue.main.async { syncSize() }
  }

  private func place() {
    guard let vm, let state else { return }
    amountFocused = false
    if state.feeReviewPrepared && !state.orderFeesNeedRetry {
      vm.onIntent(intent: TradeIntentSubmit(side: side))
    } else {
      submitPending = true
      vm.onIntent(intent: TradeIntentPrepareOrderFees(side: side))
    }
  }

  /// The order is sized in the market's asset; the sentence speaks in dollars of margin. This
  /// turns one into the other at the price the order would fill at.
  private func syncSize() {
    guard let vm, let state, let quote = state.quote,
      let entry = entryPrice(in: state) ?? (quote.markPrice > 0 ? quote.markPrice : nil)
    else { return }
    let isSpot = quote.market.kind == .spot
    let leverage = isSpot ? 1.0 : Double(max(1, vm.uiState.value.leverage))
    let raw = amountUsd * leverage / entry
    let decimals = Int(max(0, min(quote.market.sizeDecimals, 8)))
    let factor = pow(10.0, Double(decimals))
    let floored = (raw * factor + 1e-9).rounded(.down) / factor
    let size = floored > 0 ? Self.trimmed(String(format: "%.\(decimals)f", floored)) : ""
    if size != vm.uiState.value.sizeInput {
      vm.onIntent(intent: TradeIntentSetSize(value: size))
    }
  }

  private func entryPrice(in state: TradeUiState) -> Double? {
    state.entryPrice(side: side).flatMap(Double.init).flatMap { $0 > 0 ? $0 : nil }
  }

  private func amountShortcuts(state: TradeUiState) -> [(label: String, value: Double)] {
    guard let available = state.quoteBalance?.doubleValue, available > 0 else { return [] }
    return [("25%", available * 0.25), ("50%", available * 0.5), ("Max", available * 0.98)]
  }

  private func slideLabel(isSpot: Bool) -> String {
    if isSpot { return side == .buy ? "Slide to buy" : "Slide to sell" }
    return side == .buy ? "Slide to long" : "Slide to short"
  }

  private func prefetchKey(state: TradeUiState, canPlace: Bool) -> String {
    "\(canPlace)|\(side)|\(state.sizeInput)|\(state.leverage)"
  }

  private static let sentenceFont = CalovanTypography.interFont(size: 30, weight: .medium)

  /// Round numbers people pick, capped at what the market allows.
  private static func leverageStops(upTo max: Int) -> [Int] {
    [1, 2, 3, 5, 10, 15, 20, 25, 30, 40, 50, 75, 100].filter { $0 < max } + [max]
  }

  private static func amountString(_ value: Double) -> String {
    value >= 100
      ? String(format: "%.0f", value.rounded(.down)) : trimmed(String(format: "%.2f", value))
  }

  private static func trimmed(_ number: String) -> String {
    guard number.contains(".") else { return number }
    var trimmed = number
    while trimmed.hasSuffix("0") { trimmed.removeLast() }
    if trimmed.hasSuffix(".") { trimmed.removeLast() }
    return trimmed
  }
}

/// The quiet rounded backing that marks a word as changeable.
private struct IntentToken: ViewModifier {
  var highlighted = false

  func body(content: Content) -> some View {
    content
      .padding(.horizontal, 10)
      .padding(.vertical, 2)
      .background(
        RoundedRectangle(cornerRadius: CalovanRadius.sm, style: .continuous)
          .fill(highlighted ? CalovanColors.borderDefault : CalovanColors.elevated)
      )
      .animation(.easeOut(duration: 0.12), value: highlighted)
  }
}

/// What the sheet shows once the order is sent.
private struct IntentTradeResultView: View {
  let state: TradeUiState
  let side: OrderSide
  let quote: MarketQuote
  let onRetry: () -> Void
  let onDone: () -> Void

  var body: some View {
    let failed = state.transaction is ActionStateFailed || state.orderError != nil
    let pending = state.transaction is ActionStatePending || state.orderBusy
    VStack(spacing: 14) {
      Spacer(minLength: 0)
      if pending && !failed {
        ProgressView()
          .tint(CalovanColors.textSecondary)
          .frame(width: 56, height: 56)
      } else {
        CalovanOutcomeIconView(outcome: failed ? .failure : .success)
          .frame(width: 56, height: 56)
      }
      Text(title(failed: failed, pending: pending))
        .font(CalovanTypography.headlineSmall)
        .foregroundStyle(CalovanColors.textPrimary)
        .multilineTextAlignment(.center)
      if failed {
        Text(state.orderError ?? "Your order wasn’t placed.")
          .font(CalovanTypography.bodyMedium)
          .foregroundStyle(CalovanColors.textSecondary)
          .multilineTextAlignment(.center)
      }
      Spacer(minLength: 0)
      if failed {
        CalovanButton(text: "Try again", action: onRetry)
      } else {
        CalovanButton(text: "Done", action: onDone, style: .outline, enabled: !pending)
      }
    }
    .frame(maxWidth: .infinity)
    .sensoryFeedback(.success, trigger: !pending && !failed)
  }

  private func title(failed: Bool, pending: Bool) -> String {
    let symbol = quote.market.symbol
    let isSpot = quote.market.kind == .spot
    if failed { return "Order not placed" }
    if pending { return "Placing your order…" }
    if isSpot { return side == .buy ? "Bought \(symbol)" : "Sold \(symbol)" }
    return side == .buy ? "Long on \(symbol) is open" : "Short on \(symbol) is open"
  }
}
