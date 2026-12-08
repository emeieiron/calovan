import SharedLogic
import SwiftUI

struct PositionDetailsView: View {
  let runtime: IosCalovanRuntime
  let market: String
  let onBack: () -> Void
  let onFinishSetup: (SetupNeed) -> Void

  @StateObject private var holder: ScopedViewModelHolder<PortfolioViewModel>
  @State private var state: PortfolioUiState? = nil
  @State private var confirmClose = false

  init(
    runtime: IosCalovanRuntime,
    market: String,
    onBack: @escaping () -> Void,
    onFinishSetup: @escaping (SetupNeed) -> Void
  ) {
    self.runtime = runtime
    self.market = market
    self.onBack = onBack
    self.onFinishSetup = onFinishSetup
    _holder = StateObject(
      wrappedValue: ScopedViewModelHolder(runtime: runtime) { $0.portfolioViewModel() })
  }

  var body: some View {
    let symbol = state?.marketSymbols[market] ?? AddressFormatKt.shortAddress(address: market)
    let position = state?.account.positions.first(where: { $0.marketId == market })

    VStack(spacing: 0) {
      BackBar(title: symbol) {
        if state?.busy != true { onBack() }
      }

      if let state {
        ScrollView(showsIndicators: false) {
          VStack(alignment: .leading, spacing: 0) {
            if let position {
              detailsContent(state: state, position: position)

              CalovanButton(
                text: "Close position",
                action: { confirmClose = true },
                style: .sell,
                enabled: !state.busy && !state.closingPositions.contains(position.marketId)
                  && state.capabilities.unavailableReason(kind: .trading) == nil
              )
              .padding(.top, 32)
            } else {
              Text("This position is no longer open")
                .font(CalovanTypography.bodyMedium)
                .foregroundStyle(CalovanColors.textSecondary)
                .padding(.top, 12)
            }
          }
          .padding(.horizontal, 24)
          .padding(.top, 8)
          .padding(.bottom, 24)
        }
      } else {
        Spacer()
        ProgressView().tint(CalovanColors.positive)
        Spacer()
      }
    }
    .background(CalovanColors.canvas)
    .sheet(isPresented: $confirmClose) {
      if let state, let position {
        ClosePositionSheetView(
          state: state,
          position: position,
          chain: runtime.venue.descriptor.chain,
          onIntent: holder.viewModel.onIntent,
          onDismiss: { confirmClose = false },
          onClosed: {
            confirmClose = false
            onBack()
          }
        )
        .presentationDetents([.medium])
        .calovanSheetChrome()
      }
    }
    .task {
      holder.viewModel.onIntent(intent: PortfolioIntentManagePosition(market: market))
      await withTaskGroup(of: Void.self) { group in
        group.addTask { @MainActor in
          await collectStateFlow(holder.viewModel.uiState) { newState in
            state = newState
          }
        }
        group.addTask {
          try? await holder.viewModel.refreshWhileVisible()
        }
        group.addTask {
          try? await holder.viewModel.followPositionBook(market: market)
        }
      }
    }
    .onDisappear {
      holder.viewModel.onIntent(intent: PortfolioIntentDismissPositionManagement.shared)
    }
  }

  @ViewBuilder
  private func detailsContent(state: PortfolioUiState, position: Position) -> some View {
    let mark = state.markPrices[position.marketId]?.doubleValue
    let size = Double(position.size)
    let pnl = mark.flatMap { price in size.map { (price - position.entryPrice) * $0 } }
    let savingExits = state.busy && state.closingMarket == nil
    let exitsChanged = PortfolioContractKt.exitChanges(
      takeProfitInput: state.takeProfitInput,
      stopLossInput: state.stopLossInput,
      position: position
    ).any

    Text(
      "\(position.isLong ? "Long" : "Short") \(MarketsRepositoryKt.formatQuantity(value: abs(size ?? 0), decimals: 8)) · \(position.leverage)× · \(position.isolated ? "isolated" : "cross")"
    )
    .font(CalovanTypography.bodyMedium)
    .foregroundStyle(CalovanColors.textSecondary)

    DetailRow(
      label: "Unrealized P&L",
      value: pnl.map { MarketsRepositoryKt.formatSignedBalance(value: $0) } ?? "—"
    )
    DetailRow(
      label: "Entry price", value: MarketsRepositoryKt.formatPrice(value: position.entryPrice))
    DetailRow(
      label: "Mark price",
      value: mark.map { MarketsRepositoryKt.formatPrice(value: $0) } ?? "—"
    )
    if position.unrealizedFunding != 0 {
      DetailRow(
        label: "Unrealized funding",
        value: (position.unrealizedFunding >= 0 ? "+" : "")
          + MarketsRepositoryKt.formatBalance(value: position.unrealizedFunding)
      )
    }
    DetailRow(
      label: "Liquidation price",
      value: position.liquidationPrice.map {
        MarketsRepositoryKt.formatPrice(value: $0.doubleValue)
      } ?? "—"
    )
    if let tp = position.takeProfitTriggerPrice {
      DetailRow(label: "Take profit", value: MarketsRepositoryKt.formatPrice(value: tp.doubleValue))
    }
    if let sl = position.stopLossTriggerPrice {
      DetailRow(label: "Stop loss", value: MarketsRepositoryKt.formatPrice(value: sl.doubleValue))
    }

    if let reason = state.capabilities.unavailableReason(kind: .trading) {
      UnavailableNoticeView(reason: reason, need: state.setupNeed, onFinishSetup: onFinishSetup)
        .padding(.top, 24)
    } else {
      Text("Set an exit")
        .font(CalovanTypography.titleMedium)
        .foregroundStyle(CalovanColors.textPrimary)
        .padding(.top, 24)

      ExitPriceFieldsView(
        takeProfit: Binding(
          get: { state.takeProfitInput },
          set: { holder.viewModel.onIntent(intent: PortfolioIntentChangeTakeProfit(value: $0)) }
        ),
        stopLoss: Binding(
          get: { state.stopLossInput },
          set: { holder.viewModel.onIntent(intent: PortfolioIntentChangeStopLoss(value: $0)) }
        ),
        enabled: !state.busy
      )
      .padding(.top, 12)

      CalovanButton(
        text: "Save exits",
        action: { holder.viewModel.onIntent(intent: PortfolioIntentSubmitTpSl.shared) },
        enabled: exitsChanged && !state.busy && !state.exitsSettling,
        working: savingExits
      )
      .padding(.top, 16)

      Text("Leverage and margin mode can only change once this position is closed.")
        .font(CalovanTypography.bodySmall)
        .foregroundStyle(CalovanColors.textSecondary)
        .padding(.top, 12)

      if state.closingMarket == nil, let actionError = state.actionError {
        ActionNoticeView(message: actionError, tone: .alert)
          .padding(.top, 12)
      }
    }
  }
}

struct ClosePositionSheetView: View {
  let state: PortfolioUiState
  let position: Position
  let chain: VenueChain
  let onIntent: (PortfolioIntent) -> Void
  let onDismiss: () -> Void
  let onClosed: () -> Void

  var body: some View {
    let symbol =
      state.marketSymbols[position.marketId]
      ?? AddressFormatKt.shortAddress(address: position.marketId)
    let closing = state.closingMarket == position.marketId
    let size = abs(Double(position.size) ?? 0)
    let mark = state.markPrices[position.marketId]?.doubleValue
    let pnl = mark.flatMap { m in (Double(position.size)).map { (m - position.entryPrice) * $0 } }
    let review = state.closeReview
    let errorMessage =
      (closing ? state.actionError : nil) ?? review?.paymentError(feeToken: chain.feeToken)
    let markText = mark.map { ", about \(MarketsRepositoryKt.formatPrice(value: $0)) each" } ?? ""

    CalovanConfirmSheetView(
      title: "Close this position?",
      message:
        "Calovan \(position.isLong ? "sells" : "buys back") \(MarketsRepositoryKt.formatQuantity(value: size, decimals: 8)) \(symbol) at the market price\(markText).",
      confirmLabel: "Close position",
      working: state.busy && closing,
      error: errorMessage,
      onConfirm: { onIntent(PortfolioIntentClosePosition(market: position.marketId)) },
      onDismiss: {
        onIntent(PortfolioIntentCancelClose.shared)
        onDismiss()
      }
    ) {
      VStack(spacing: 0) {
        if let pnl {
          DetailRow(
            label: "Estimated P&L", value: MarketsRepositoryKt.formatSignedBalance(value: pnl))
        }
        if state.showsNetworkFees || review != nil {
          DetailRow(
            label: "Fees",
            value: review?.feeText(chain: chain) ?? "—",
            loading: review == nil && state.closeReviewLoading
          )
        }
      }
      .padding(.top, 8)
    }
    .task(id: position.marketId) {
      onIntent(PortfolioIntentPrepareClose(market: position.marketId))
    }
    .onChange(of: state.closedMarket) { _, closed in
      if closed == position.marketId {
        onIntent(PortfolioIntentCloseHandled.shared)
        onClosed()
      }
    }
  }
}
