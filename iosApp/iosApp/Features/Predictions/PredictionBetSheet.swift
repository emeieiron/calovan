import SharedLogic
import SwiftUI
import UIKit

/// A bet as one sentence: "Put $10 on Yes to win $16.13". The stake and the side are the words you
/// change; what it would pay is worked out as you type. A slide places it. Built on the prediction
/// view model, so limits, balance checks, and the order itself are the event page's own.
struct PredictionBetSheet: View {
  let runtime: IosCalovanRuntime
  let target: PredictionBetTarget
  let onOpenSetup: () -> Void
  let onFinishSetup: (SetupNeed) -> Void
  let onClose: () -> Void
  var onPlaced: ((Double) -> Void)? = nil

  @AppStorage("predictionStakeUsd") private var stakeUsd: Double = 10
  @State private var holder: ScopedViewModelHolder<PredictionDetailViewModel>? = nil
  @State private var state: PredictionDetailUiState? = nil
  @State private var stakeText = ""
  @FocusState private var stakeFocused: Bool

  private var vm: PredictionDetailViewModel? { holder?.viewModel }
  private static let presets: [Double] = [5, 10, 25, 50]
  private static let minimumStake = PredictionDetailUiState.companion.MIN_BUY_STAKE_USD

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      if let state, let market = state.selectedMarket {
        if let receipt = state.receipt {
          result(receipt, market: market)
        } else {
          composer(state: state, market: market)
        }
      } else {
        ProgressView().tint(CalovanColors.textSecondary)
          .frame(maxWidth: .infinity, maxHeight: .infinity)
      }
    }
    .padding(.horizontal, CalovanSpacing.xxl)
    .padding(.top, 28)
    .padding(.bottom, 12)
    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
    .contentShape(Rectangle())
    .onTapGesture { stakeFocused = false }
    .calovanSheetDismissDisabled(state?.submitting == true)
    .onAppear(perform: prepare)
    .task {
      prepare()
      guard let vm else { return }
      await collectStateFlow(vm.uiState) { newState in
        if let receipt = newState.receipt, state?.receipt == nil {
          onPlaced?(receipt.orderCostUsd)
        }
        state = newState
      }
    }
    .onDisappear { holder = nil }
  }

  /// Runs before the first frame, so the sheet opens on the right outcome and side.
  private func prepare() {
    guard holder == nil else { return }
    let scoped = ScopedViewModelHolder(runtime: runtime) { owner in
      owner.predictionDetailViewModel(eventId: target.event.eventId, marketId: target.marketId)
    }
    holder = scoped
    let vm = scoped.viewModel
    vm.onIntent(intent: PredictionDetailIntentSelectMarket(marketId: target.marketId))
    vm.onIntent(intent: PredictionDetailIntentOpenTradeSheet(side: target.side, isBuy: true))
    stakeText = Self.amountString(max(Self.minimumStake, stakeUsd))
    vm.onIntent(intent: PredictionDetailIntentChangeStake(value: stakeText))
    state = vm.uiState.value
  }

  // MARK: - Composer

  @ViewBuilder
  private func composer(state: PredictionDetailUiState, market: PredictionMarketOption) -> some View
  {
    let isYes = state.selectedSide == .yes
    let tint = isYes ? CalovanColors.positive : CalovanColors.negative

    header(market: market)

    FlowLayout(spacing: 8, lineSpacing: 6) {
      word("Put")
      stakeToken
      word("on")
      sideToken(isYes: isYes, tint: tint)
      word("to win")
      Text(MarketsRepositoryKt.formatBalance(value: state.estimatedMaxPayoutUsd))
        .font(Self.sentenceFont)
        .monospacedDigit()
        .foregroundStyle(tint)
        .contentTransition(.numericText(value: state.estimatedMaxPayoutUsd))
        .animation(CalovanMotion.settle, value: state.estimatedMaxPayoutUsd)
    }
    .padding(.top, 22)
    .animation(CalovanMotion.move, value: isYes)

    presetRow(state: state)
      .padding(.top, 16)

    Spacer(minLength: 14)

    if !state.needsSetup, let notice = notice(state: state, market: market) {
      Text(notice.text)
        .font(CalovanTypography.bodySmall)
        .foregroundStyle(notice.alert ? CalovanColors.negative : CalovanColors.textSecondary)
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.bottom, 10)
    }

    SlideToConfirm(
      label: "Slide to buy \(isYes ? "Yes" : "No")",
      tint: tint,
      onTint: isYes ? Color.black : Color.white,
      enabled: state.needsSetup ? (!state.submitting && state.canTradeSelectedMarket) : state.canSubmit,
      working: state.submitting,
      onConfirm: {
        stakeFocused = false
        if let need = state.setupNeed {
          onFinishSetup(need)
        } else if !state.hasWallet {
          onOpenSetup()
        } else {
          vm?.onIntent(intent: PredictionDetailIntentSubmitOrder.shared)
        }
      }
    )

    Text(
      "\(PredictionModelsKt.formatPredictionCents(priceUsd: state.sharePriceUsd)) a share · each pays $1 if \(isYes ? "Yes" : "No")"
    )
    .font(CalovanTypography.labelSmall)
    .foregroundStyle(CalovanColors.textTertiary)
    .frame(maxWidth: .infinity)
    .padding(.top, 12)
  }

  private func header(market: PredictionMarketOption) -> some View {
    HStack(spacing: 12) {
      PredictionImage(url: market.imageUrl ?? target.event.imageUrl, maxPixel: 132) {
        RoundedRectangle(cornerRadius: CalovanRadius.sm, style: .continuous).fill(CalovanColors.elevated)
      }
      .frame(width: 44, height: 44)
      .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.sm, style: .continuous))
      VStack(alignment: .leading, spacing: 2) {
        Text(target.event.title)
          .font(CalovanTypography.titleSmall)
          .foregroundStyle(CalovanColors.textPrimary)
          .lineLimit(2)
        if target.event.markets.count > 1 {
          Text(market.outcomeLabel ?? market.title)
            .font(CalovanTypography.labelMedium)
            .foregroundStyle(CalovanColors.textSecondary)
            .lineLimit(1)
        }
      }
    }
  }

  private func word(_ text: String) -> some View {
    Text(text)
      .font(Self.sentenceFont)
      .foregroundStyle(CalovanColors.textPrimary)
  }

  private var stakeToken: some View {
    HStack(spacing: 2) {
      Text("$")
        .font(Self.sentenceFont)
        .foregroundStyle(CalovanColors.textTertiary)
      TextField("0", text: $stakeText)
        .font(Self.sentenceFont)
        .foregroundStyle(CalovanColors.textPrimary)
        .keyboardType(.decimalPad)
        .focused($stakeFocused)
        .fixedSize()
        .onChange(of: stakeText) { _, text in
          vm?.onIntent(intent: PredictionDetailIntentChangeStake(value: text))
          // Only a stake that can be placed is remembered for next time.
          if let value = Double(text), value >= Self.minimumStake, value.isFinite {
            stakeUsd = value
          }
        }
        .onChange(of: stakeFocused) { _, focused in
          guard focused else { return }
          // Typing replaces the stake rather than appending to it.
          DispatchQueue.main.async {
            UIApplication.shared.sendAction(
              #selector(UIResponder.selectAll(_:)), to: nil, from: nil, for: nil)
          }
        }
    }
    .padding(.horizontal, 10)
    .padding(.vertical, 2)
    .background(
      RoundedRectangle(cornerRadius: CalovanRadius.sm, style: .continuous)
        .fill(stakeFocused ? CalovanColors.borderDefault : CalovanColors.elevated)
    )
    .contentShape(Rectangle())
    .onTapGesture { stakeFocused = true }
    .accessibilityElement(children: .combine)
    .accessibilityLabel("Stake, \(stakeText) dollars")
  }

  private func sideToken(isYes: Bool, tint: Color) -> some View {
    Button {
      CalovanHaptics.selection()
      vm?.onIntent(intent: PredictionDetailIntentSelectSide(side: isYes ? .no : .yes))
    } label: {
      Text(isYes ? "Yes" : "No")
        .font(Self.sentenceFont)
        .foregroundStyle(tint)
        .contentTransition(.opacity)
        .padding(.horizontal, 10)
        .padding(.vertical, 2)
        .background(
          RoundedRectangle(cornerRadius: CalovanRadius.sm, style: .continuous).fill(CalovanColors.elevated))
    }
    .buttonStyle(.calovanPress)
    .accessibilityHint("Switches between Yes and No")
  }

  /// Common stakes one tap away; while typing, the row also closes the keyboard.
  private func presetRow(state: PredictionDetailUiState) -> some View {
    HStack(spacing: 8) {
      ForEach(Self.presets, id: \.self) { preset in
        let selected = state.parsedStakeUsd == preset
        Button {
          CalovanHaptics.selection()
          stakeText = Self.amountString(preset)
        } label: {
          Text("$\(Int(preset))")
            .font(CalovanTypography.labelMedium)
            .monospacedDigit()
            .foregroundStyle(selected ? Color.black : CalovanColors.textPrimary)
            .padding(.horizontal, 14)
            .frame(height: 32)
            .background(Capsule().fill(selected ? CalovanColors.textPrimary : CalovanColors.elevated))
        }
        .buttonStyle(.calovanPress)
      }
      Spacer(minLength: 0)
      if stakeFocused {
        Button("Done") { stakeFocused = false }
          .font(CalovanTypography.labelLarge)
          .foregroundStyle(CalovanColors.textPrimary)
          .frame(height: 32)
          .buttonStyle(.calovanPress)
          .transition(.opacity)
      }
    }
    .animation(CalovanMotion.settle, value: stakeFocused)
  }

  private func notice(state: PredictionDetailUiState, market: PredictionMarketOption) -> (
    text: String, alert: Bool
  )? {
    if !state.canTradeSelectedMarket { return ("This market is closed.", false) }
    if state.belowMinimumStake { return ("The smallest bet is $5.", true) }
    if state.exceedsBalance {
      return (
        "Not enough USDC. You have \(MarketsRepositoryKt.formatBalance(value: state.availableUsd)).",
        true
      )
    }
    if let unavailable = state.actionsUnavailable, state.setupNeed == nil {
      return (unavailable, false)
    }
    if let error = state.tradeError { return (error, true) }
    if !state.balanceKnown && state.setupNeed == nil { return ("Checking your balance…", false) }
    return nil
  }

  // MARK: - Result

  private func result(_ receipt: PredictionOrderReceipt, market: PredictionMarketOption)
    -> some View
  {
    let side = receipt.side == .yes ? "Yes" : "No"
    let shares = MarketsRepositoryKt.formatQuantity(value: receipt.estimatedContracts, decimals: 2)
    return VStack(spacing: 12) {
      Spacer(minLength: 0)
      CalovanOutcomeIconView(outcome: .success)
        .frame(width: 56, height: 56)
      Text("You bought \(shares) \(side) shares")
        .font(CalovanTypography.headlineSmall)
        .foregroundStyle(CalovanColors.textPrimary)
        .multilineTextAlignment(.center)
      Text(
        "Pays \(MarketsRepositoryKt.formatBalance(value: receipt.estimatedContracts)) if \(market.outcomeLabel ?? side)"
      )
      .font(CalovanTypography.bodyMedium)
      .foregroundStyle(CalovanColors.textSecondary)
      .multilineTextAlignment(.center)
      Spacer(minLength: 0)
      CalovanButton(text: "Done", action: onClose, style: .outline)
    }
    .frame(maxWidth: .infinity)
    .sensoryFeedback(.success, trigger: receipt.orderId)
  }

  private static let sentenceFont = CalovanTypography.interFont(size: 30, weight: .medium)

  private static func amountString(_ value: Double) -> String {
    value.rounded() == value ? String(Int(value)) : String(format: "%.2f", value)
  }
}
