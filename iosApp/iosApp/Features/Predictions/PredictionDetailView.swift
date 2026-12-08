import SharedLogic
import SwiftUI

struct PredictionDetailView: View {
  let runtime: IosCalovanRuntime
  let eventId: String
  let marketId: String?
  let onBack: () -> Void
  let onOpenSetup: () -> Void
  let onFinishSetup: (SetupNeed) -> Void

  @StateObject private var holder: ScopedViewModelHolder<PredictionDetailViewModel>
  @State private var state: PredictionDetailUiState
  @State private var rulesExpanded = false
  @State private var showAllOutcomes = false
  @State private var pendingAfterSheet: (() -> Void)? = nil

  init(
    runtime: IosCalovanRuntime,
    eventId: String,
    marketId: String?,
    onBack: @escaping () -> Void,
    onOpenSetup: @escaping () -> Void,
    onFinishSetup: @escaping (SetupNeed) -> Void
  ) {
    self.runtime = runtime
    self.eventId = eventId
    self.marketId = marketId
    self.onBack = onBack
    self.onOpenSetup = onOpenSetup
    self.onFinishSetup = onFinishSetup
    _holder = StateObject(
      wrappedValue: ScopedViewModelHolder(runtime: runtime) { owner in
        owner.predictionDetailViewModel(eventId: eventId, marketId: marketId)
      }
    )
    _state = State(
      initialValue: PredictionDetailUiState(
        eventId: eventId,
        event: nil,
        selectedMarketId: marketId,
        selectedSide: .yes,
        orderbook: nil,
        positions: [],
        loading: true,
        error: nil,
        capabilities: VenueCapabilities.companion.All,
        setupNeed: nil,
        hasWallet: true,
        availableUsd: 0,
        balanceKnown: false,
        sheetOpen: false,
        isBuy: true,
        stakeInput: "",
        submitting: false,
        tradeError: nil,
        receipt: nil
      )
    )
  }

  var body: some View {
    VStack(spacing: 0) {
      BackBar(title: state.event?.category.label ?? "Prediction", onBack: onBack)

      if state.loading && state.event == nil {
        VStack(alignment: .leading, spacing: 14) {
          CalovanSkeletonBox(width: 240, height: 28)
          CalovanSkeletonBox(height: 96, cornerRadius: CalovanRadius.md)
          CalovanSkeletonBox(height: 64, cornerRadius: CalovanRadius.md)
          Spacer()
        }
        .padding(.horizontal, 24)
      } else if let error = state.error, state.event == nil {
        EmptyStateView(
          title: "Market unavailable",
          message: error,
          actionLabel: "Retry",
          onAction: { holder.viewModel.onIntent(intent: PredictionDetailIntentRetry.shared) }
        )
      } else if let event = state.event {
        ScrollView(showsIndicators: false) {
          LazyVStack(alignment: .leading, spacing: 16) {
            eventHeader(event)

            if state.setupNeed != nil {
              UnavailableNoticeView(
                reason: state.actionsUnavailable ?? "Connect wallet to place prediction orders.",
                need: state.setupNeed,
                onFinishSetup: onFinishSetup
              )
            }

            if let market = state.selectedMarket {
              binaryCtaPanel(market)
            }

            if let position = state.activePosition {
              activePositionCard(position)
            }

            if event.markets.count > 1 {
              outcomesSection(event)
            }

            if let book = state.orderbook, !book.yesLevels.isEmpty || !book.noLevels.isEmpty {
              orderbookSnapshotCard(book)
            }

            if let market = state.selectedMarket {
              let rules = market.rulesPrimary ?? market.rulesSecondary
              if let rules, !rules.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                rulesCard(primary: rules, secondary: market.rulesSecondary)
              }
            }
          }
          .padding(.horizontal, 24)
          .padding(.vertical, 8)
        }
      }
    }
    .background(CalovanColors.canvas)
    .sheet(
      isPresented: Binding(
        get: { state.sheetOpen },
        set: { open in
          if !open {
            holder.viewModel.onIntent(intent: PredictionDetailIntentCloseTradeSheet.shared)
          }
        }
      ),
      onDismiss: {
        if let action = pendingAfterSheet {
          pendingAfterSheet = nil
          action()
        }
      }
    ) {
      PredictionTradeSheetView(
        state: state,
        onIntent: holder.viewModel.onIntent,
        onOpenSetup: { pendingAfterSheet = onOpenSetup },
        onFinishSetup: { need in pendingAfterSheet = { onFinishSetup(need) } }
      )
      .presentationDetents([.medium, .large])
      .calovanSheetChrome()
    }
    .task {
      await collectStateFlow(holder.viewModel.uiState) { newState in
        state = newState
      }
    }
  }

  private func eventHeader(_ event: PredictionEvent) -> some View {
    VStack(alignment: .leading, spacing: 8) {
      HStack(spacing: 8) {
        InstrumentBadge(text: "PREDICTION")
        if event.isLive {
          HStack(spacing: 4) {
            Circle().fill(CalovanColors.positive).frame(width: 6, height: 6)
            Text("LIVE")
              .font(CalovanTypography.labelSmall)
              .foregroundStyle(CalovanColors.positive)
          }
          .padding(.horizontal, 8)
          .padding(.vertical, 3)
          .background(CalovanColors.elevated)
          .clipShape(Capsule())
        }
      }

      Text(event.title)
        .font(CalovanTypography.headlineSmall)
        .foregroundStyle(CalovanColors.textPrimary)

      if let subtitle = event.subtitle,
        !subtitle.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
      {
        Text(subtitle)
          .font(CalovanTypography.bodyMedium)
          .foregroundStyle(CalovanColors.textSecondary)
      }

      HStack(spacing: 16) {
        Text("Volume \(PredictionModelsKt.formatCompactUsd(amount: event.volumeUsd))")
          .font(CalovanTypography.labelMedium)
          .foregroundStyle(CalovanColors.textSecondary)
        if event.tvlUsd > 0 {
          Text("Liquidity \(PredictionModelsKt.formatCompactUsd(amount: event.tvlUsd))")
            .font(CalovanTypography.labelMedium)
            .foregroundStyle(CalovanColors.textSecondary)
        }
      }
    }
  }

  private func binaryCtaPanel(_ market: PredictionMarketOption) -> some View {
    let yesFraction = max(0.02, min(0.98, market.yesPriceUsd))
    return VStack(alignment: .leading, spacing: 12) {
      HStack {
        Text(market.outcomeLabel ?? market.title)
          .font(CalovanTypography.titleMedium)
          .foregroundStyle(CalovanColors.textPrimary)
        Spacer()
        Text("\(market.yesPercent)% chance")
          .font(CalovanTypography.labelLarge)
          .foregroundStyle(CalovanColors.positive)
      }

      GeometryReader { geo in
        ZStack(alignment: .leading) {
          Capsule().fill(CalovanColors.negative.opacity(0.28))
          Capsule()
            .fill(CalovanColors.positive)
            .frame(width: geo.size.width * yesFraction)
        }
      }
      .frame(height: 6)

      HStack(spacing: 12) {
        OutcomePriceButtonView(
          label: "Buy YES",
          priceCents: PredictionModelsKt.formatPredictionCents(priceUsd: market.yesPriceUsd),
          positive: true,
          selected: state.selectedSide == .yes,
          enabled: market.status == .open
        ) {
          holder.viewModel.onIntent(
            intent: PredictionDetailIntentOpenTradeSheet(side: .yes, isBuy: true)
          )
        }

        OutcomePriceButtonView(
          label: "Buy NO",
          priceCents: PredictionModelsKt.formatPredictionCents(priceUsd: market.noPriceUsd),
          positive: false,
          selected: state.selectedSide == .no,
          enabled: market.status == .open
        ) {
          holder.viewModel.onIntent(
            intent: PredictionDetailIntentOpenTradeSheet(side: .no, isBuy: true)
          )
        }
      }
    }
    .padding(16)
    .background(CalovanColors.surface)
    .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
  }

  private func activePositionCard(_ position: PredictionPosition) -> some View {
    VStack(alignment: .leading, spacing: 8) {
      Text("Your position")
        .font(CalovanTypography.titleSmall)
        .foregroundStyle(CalovanColors.textPrimary)
      DetailRow(label: "Side", value: position.side.label)
      DetailRow(
        label: "Shares",
        value: MarketsRepositoryKt.formatQuantity(value: position.contracts, decimals: 8))
      DetailRow(label: "Value", value: MarketsRepositoryKt.formatBalance(value: position.valueUsd))
      CalovanButton(
        text: "Sell position",
        action: {
          holder.viewModel.onIntent(
            intent: PredictionDetailIntentOpenTradeSheet(side: position.side, isBuy: false)
          )
        },
        style: .outline
      )
      .padding(.top, 4)
    }
    .padding(16)
    .background(CalovanColors.surface)
    .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
  }

  @ViewBuilder
  private func outcomesSection(_ event: PredictionEvent) -> some View {
    let collapsedLimit = 6
    let visibleMarkets: [PredictionMarketOption] = {
      if showAllOutcomes || event.markets.count <= collapsedLimit {
        return event.markets
      }
      var top = Array(event.markets.prefix(collapsedLimit))
      if let selected = state.selectedMarket,
        !top.contains(where: { $0.marketId == selected.marketId })
      {
        top[top.count - 1] = selected
      }
      return top
    }()

    VStack(alignment: .leading, spacing: 10) {
      Text("Outcomes")
        .font(CalovanTypography.titleMedium)
        .foregroundStyle(CalovanColors.textPrimary)

      ForEach(visibleMarkets, id: \.marketId) { option in
        let isSelected = option.marketId == state.selectedMarket?.marketId
        Button {
          holder.viewModel.onIntent(
            intent: PredictionDetailIntentSelectMarket(marketId: option.marketId))
        } label: {
          HStack {
            VStack(alignment: .leading, spacing: 2) {
              Text(option.outcomeLabel ?? option.title)
                .font(CalovanTypography.titleSmall)
                .foregroundStyle(CalovanColors.textPrimary)
              Text("Vol \(PredictionModelsKt.formatCompactUsd(amount: option.volumeUsd))")
                .font(CalovanTypography.labelSmall)
                .foregroundStyle(CalovanColors.textSecondary)
            }
            Spacer()
            Text("\(option.yesPercent)%")
              .font(CalovanTypography.titleMedium)
              .foregroundStyle(CalovanColors.positive)
          }
          .padding(.horizontal, 16)
          .padding(.vertical, 14)
          .background(isSelected ? CalovanColors.elevated : CalovanColors.surface)
          .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
          .overlay(
            RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
              .stroke(isSelected ? CalovanColors.positive : CalovanColors.borderSubtle, lineWidth: 1)
          )
        }
        .buttonStyle(.calovanPress)
      }

      if event.markets.count > collapsedLimit {
        Button {
          showAllOutcomes.toggle()
        } label: {
          HStack {
            Text(
              showAllOutcomes ? "Show fewer outcomes" : "Show all \(event.markets.count) outcomes"
            )
            .font(CalovanTypography.labelLarge)
            .foregroundStyle(CalovanColors.textPrimary)
            Spacer()
            Text(showAllOutcomes ? "Less" : "+\(event.markets.count - visibleMarkets.count)")
              .font(CalovanTypography.labelMedium)
              .foregroundStyle(CalovanColors.positive)
          }
          .padding(.horizontal, 16)
          .padding(.vertical, 14)
          .background(CalovanColors.surface)
          .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
        }
        .buttonStyle(.calovanPress)
      }
    }
  }

  private func orderbookSnapshotCard(_ book: PredictionOrderbook) -> some View {
    let rows = min(4, max(book.yesLevels.count, book.noLevels.count))
    return VStack(alignment: .leading, spacing: 8) {
      Text("Orderbook depth")
        .font(CalovanTypography.titleSmall)
        .foregroundStyle(CalovanColors.textPrimary)
      Divider().overlay(CalovanColors.borderSubtle)
      ForEach(0..<rows, id: \.self) { index in
        let yes = index < book.yesLevels.count ? book.yesLevels[index] : nil
        let no = index < book.noLevels.count ? book.noLevels[index] : nil
        HStack {
          Text(
            yes.map {
              "YES \(PredictionModelsKt.formatPredictionCents(priceUsd: $0.priceUsd)) × \($0.contracts)"
            } ?? "—"
          )
          .font(CalovanTypography.labelMedium)
          .monospacedDigit()
          .foregroundStyle(CalovanColors.positive)
          Spacer()
          Text(
            no.map {
              "NO \(PredictionModelsKt.formatPredictionCents(priceUsd: $0.priceUsd)) × \($0.contracts)"
            } ?? "—"
          )
          .font(CalovanTypography.labelMedium)
          .monospacedDigit()
          .foregroundStyle(CalovanColors.negative)
        }
      }
    }
    .padding(16)
    .background(CalovanColors.surface)
    .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
  }

  private func rulesCard(primary: String, secondary: String?) -> some View {
    Button {
      rulesExpanded.toggle()
    } label: {
      VStack(alignment: .leading, spacing: 6) {
        HStack {
          Text("Resolution rules")
            .font(CalovanTypography.titleSmall)
            .foregroundStyle(CalovanColors.textPrimary)
          Spacer()
          Text(rulesExpanded ? "Hide" : "Show")
            .font(CalovanTypography.labelMedium)
            .foregroundStyle(CalovanColors.textSecondary)
        }
        if rulesExpanded {
          Text(primary)
            .font(CalovanTypography.bodySmall)
            .foregroundStyle(CalovanColors.textSecondary)
          if let secondary, !secondary.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
            secondary != primary
          {
            Text(secondary)
              .font(CalovanTypography.bodySmall)
              .foregroundStyle(CalovanColors.textTertiary)
          }
        }
      }
      .padding(16)
      .background(CalovanColors.surface)
      .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
    }
    .buttonStyle(.calovanPress)
  }
}

private struct OutcomePriceButtonView: View {
  let label: String
  let priceCents: String
  let positive: Bool
  let selected: Bool
  let enabled: Bool
  let action: () -> Void

  var body: some View {
    let accent = positive ? CalovanColors.positive : CalovanColors.negative
    Button(action: action) {
      Text("\(label) · \(priceCents)")
        .font(CalovanTypography.labelLarge)
        .monospacedDigit()
        .foregroundStyle(enabled ? accent : CalovanColors.textTertiary)
        .frame(maxWidth: .infinity)
        .padding(.vertical, 14)
        .padding(.horizontal, 12)
        .background(selected ? accent.opacity(0.18) : CalovanColors.elevated)
        .clipShape(Capsule())
        .overlay(
          Capsule()
            .stroke(selected ? accent : accent.opacity(0.45), lineWidth: 1)
        )
    }
    .buttonStyle(.calovanPress)
    .disabled(!enabled)
  }
}
