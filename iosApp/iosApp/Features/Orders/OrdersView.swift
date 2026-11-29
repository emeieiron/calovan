import SharedLogic
import SwiftUI

struct OrdersView: View {
  let runtime: IosFlareRuntime
  let onOpenSetup: () -> Void
  let onFinishSetup: (SetupNeed) -> Void

  @StateObject private var holder: ScopedViewModelHolder<OrdersViewModel>
  @State private var state: OrdersUiState? = nil
  @State private var historySelected = false
  @State private var sharePayload: SharePayload? = nil

  init(
    runtime: IosFlareRuntime,
    onOpenSetup: @escaping () -> Void,
    onFinishSetup: @escaping (SetupNeed) -> Void
  ) {
    self.runtime = runtime
    self.onOpenSetup = onOpenSetup
    self.onFinishSetup = onFinishSetup
    _holder = StateObject(
      wrappedValue: ScopedViewModelHolder(runtime: runtime) { $0.ordersViewModel() })
  }

  var body: some View {
    VStack(spacing: 0) {
      if let state {
        ScrollView(showsIndicators: false) {
          VStack(alignment: .leading, spacing: 0) {
            Text("Activity")
              .font(FlareTypography.headlineMedium)
              .foregroundStyle(FlareColors.textPrimary)
              .padding(.top, FlareSpacing.lg)
              .padding(.bottom, FlareSpacing.md)

            FlareSegmentedControl(
              options: [false, true],
              selected: historySelected,
              label: { $0 ? "History" : "Open" },
              onSelect: { isHistory in
                historySelected = isHistory
                holder.viewModel.onIntent(
                  intent: OrdersIntentSelectSection(
                    section: isHistory ? .orders : .open
                  )
                )
              }
            )
            .padding(.bottom, 12)

            let sections = visibleSections(state: state, historySelected: historySelected)
            let chipLabels = sections.map { $0 == .open ? "Orders" : $0.label }
            let selectedChip = sections.firstIndex(of: state.section) ?? 0
            FlareFilterChipsView(
              labels: chipLabels,
              selectedIndex: selectedChip,
              onSelect: { idx in
                guard idx >= 0, idx < sections.count else { return }
                holder.viewModel.onIntent(intent: OrdersIntentSelectSection(section: sections[idx]))
              }
            )
            .padding(.horizontal, -24)
            .padding(.bottom, 12)

            activityContent(state: state)
          }
          .padding(.horizontal, 24)
          .padding(.bottom, 24)
        }
      } else {
        Spacer()
        ProgressView().tint(FlareColors.positive)
        Spacer()
      }
    }
    .background(FlareColors.canvas)
    .sheet(item: $sharePayload) { payload in
      FlareShareSheet(items: payload.items)
    }
    .task {
      await withTaskGroup(of: Void.self) { group in
        group.addTask { @MainActor in
          await collectStateFlow(holder.viewModel.uiState) { newState in
            state = newState
            historySelected = newState.section != .open && newState.section != .twap
          }
        }
        group.addTask {
          try? await holder.viewModel.followHistoryWhileVisible()
        }
      }
    }
  }

  @ViewBuilder
  private func activityContent(state: OrdersUiState) -> some View {
    let hasData = hasReadData(state: state)
    if let readAccessError = state.readAccessError {
      ActionNoticeView(message: readAccessError, tone: .alert)
        .padding(.bottom, 8)
    }
    if state.readUnavailable && hasData && state.readAccessError == nil {
      Text("Last updated earlier")
        .font(FlareTypography.bodySmall)
        .foregroundStyle(FlareColors.textTertiary)
        .padding(.bottom, 8)
    }
    if let error = state.error {
      ActionNoticeView(message: error, tone: .alert)
        .padding(.bottom, 12)
    }

    let actionsUnavailable = state.capabilities.unavailableReason(kind: .trading)
    let twapUnavailable = actionsUnavailable ?? state.capabilities.unavailableReason(kind: .twap)
    let unavailableNotice: String? = {
      if historySelected { return nil }
      if state.section == .twap && !state.activeTwaps.isEmpty { return twapUnavailable }
      if state.section == .open && !state.account.openOrders.isEmpty { return actionsUnavailable }
      return nil
    }()
    if let unavailableNotice {
      UnavailableNoticeView(
        reason: unavailableNotice, need: state.setupNeed, onFinishSetup: onFinishSetup
      )
      .padding(.bottom, 12)
    }

    if state.readAccessError != nil && !hasData {
      EmptyView()
    } else {
      sectionBody(
        state: state,
        actionsUnavailable: actionsUnavailable,
        twapUnavailable: twapUnavailable
      )
      if canLoadMore(state: state) {
        FlareButton(
          text: "Load more",
          action: { holder.viewModel.onIntent(intent: OrdersIntentLoadMore.shared) },
          style: .outline,
          enabled: !state.busy && !state.history.loadingMore,
          working: state.history.loadingMore
        )
        .padding(.vertical, 20)
      }
    }
  }

  @ViewBuilder
  private func sectionBody(
    state: OrdersUiState,
    actionsUnavailable: String?,
    twapUnavailable: String?
  ) -> some View {
    switch state.section {
    case .open:
      if !state.account.openOrders.isEmpty {
        HStack {
          let count = state.account.openOrders.count
          Text("\(count) open \(count == 1 ? "order" : "orders")")
            .font(FlareTypography.labelSmall)
            .foregroundStyle(FlareColors.textSecondary)
          Spacer()
          CompactActionButton(
            text: "Cancel all",
            fillColor: FlareColors.negative,
            contentColor: .black,
            enabled: !state.busy && actionsUnavailable == nil,
            action: { holder.viewModel.onIntent(intent: OrdersIntentCancelAll.shared) }
          )
        }
        .padding(.bottom, 8)

        ForEach(state.account.openOrders, id: \.orderId) { order in
          let isSpot = order.kind == .spot || state.spotMarkets.contains(order.marketId)
          OpenOrderRowView(
            order: order,
            symbol: state.marketSymbols[order.marketId]
              ?? AddressFormatKt.shortAddress(address: order.marketId),
            isSpot: isSpot,
            cancelling: state.busy && state.lastCancelOrderId == order.orderId,
            actionsEnabled: !state.busy && actionsUnavailable == nil,
            onCancel: {
              holder.viewModel.onIntent(
                intent: OrdersIntentCancel(
                  market: order.marketId,
                  orderId: order.orderId,
                  isTpSl: order.isPositionTpSl
                )
              )
            }
          )
          Divider().overlay(FlareColors.borderSubtle)
        }
      } else if state.profile.ownerAddress != nil || state.profile.apiWalletAddress != nil {
        if state.account.stale && !state.readUnavailable {
          activitySkeleton
        } else {
          EmptyStateView(
            title: (state.account.stale || state.account.error != nil)
              ? "Orders unavailable" : "No open orders",
            message: (state.account.stale || state.account.error != nil)
              ? "" : "Working orders will appear here after submission."
          )
        }
      } else {
        EmptyStateView(
          title: "No account orders",
          message: "Connect your account to see orders, trades, and funding in one place.",
          actionLabel: "Connect account",
          onAction: onOpenSetup
        )
      }

    case .twap:
      if (!historySelected && !state.activeTwaps.isEmpty)
        || (historySelected && !state.twapHistory.isEmpty)
      {
        if !historySelected && !state.activeTwaps.isEmpty {
          Text("Active TWAPs")
            .font(FlareTypography.titleSmall)
            .foregroundStyle(FlareColors.textPrimary)
            .padding(.bottom, 8)
          ForEach(state.activeTwaps, id: \.id) { twap in
            ActiveTwapRowView(
              twap: twap,
              symbol: state.marketSymbols[twap.marketId]
                ?? AddressFormatKt.shortAddress(address: twap.marketId),
              cancelling: state.busy && state.lastCancelTwapId == twap.id,
              actionsEnabled: !state.busy && twapUnavailable == nil,
              onCancel: {
                holder.viewModel.onIntent(
                  intent: OrdersIntentCancelTwap(market: twap.marketId, twapId: twap.id))
              }
            )
            Divider().overlay(FlareColors.borderSubtle)
          }
        }
        if historySelected && !state.twapHistory.isEmpty {
          Text("Past TWAPs")
            .font(FlareTypography.titleSmall)
            .foregroundStyle(FlareColors.textSecondary)
            .padding(.top, 16)
            .padding(.bottom, 8)
          ForEach(state.twapHistory, id: \.id) { twap in
            PastTwapRowView(
              twap: twap,
              symbol: state.marketSymbols[twap.marketId]
                ?? AddressFormatKt.shortAddress(address: twap.marketId)
            )
            Divider().overlay(FlareColors.borderSubtle)
          }
        }
      } else {
        EmptyStateView(
          title: "No TWAP orders",
          message: "TWAP orders execute automatically across regular time intervals."
        )
      }

    case .orders:
      if state.history.orders.isEmpty {
        historyEmptyView(
          stale: state.history.stale, unavailable: state.readUnavailable, title: "No order history")
      } else {
        ForEach(Array(state.history.orders.enumerated()), id: \.offset) { _, entry in
          let order = entry.order
          let isSpot = order.kind == .spot || state.spotMarkets.contains(order.marketId)
          HistoricalOrderRowView(
            order: order,
            status: entry.status,
            symbol: state.marketSymbols[order.marketId]
              ?? AddressFormatKt.shortAddress(address: order.marketId),
            isSpot: isSpot
          )
          Divider().overlay(FlareColors.borderSubtle)
        }
      }

    case .trades:
      if state.history.trades.isEmpty {
        historyEmptyView(
          stale: state.history.stale, unavailable: state.readUnavailable, title: "No trade history")
      } else {
        ForEach(Array(state.history.trades.enumerated()), id: \.offset) { _, trade in
          let isSpot = trade.kind == .spot || state.spotMarkets.contains(trade.marketId)
          TradeFillRowView(
            trade: trade,
            symbol: state.marketSymbols[trade.marketId]
              ?? AddressFormatKt.shortAddress(address: trade.marketId),
            isSpot: isSpot
          )
          Divider().overlay(FlareColors.borderSubtle)
        }
      }

    case .recaps:
      if state.recaps.isEmpty {
        EmptyStateView(
          title: "No recaps yet",
          message: "Closed trades and live rooms will leave compact, shareable recaps here."
        )
      } else {
        ForEach(state.recaps, id: \.id) { recap in
          RecapRowView(recap: recap) {
            let card = buildRecapSharePayload(from: recap)
            var items: [Any] = ["\(recap.symbol) \(card.badge) · \(card.headline)"]
            if let image = renderRecapSnapshotImage(card, symbol: recap.symbol) {
              items.append(image)
            }
            sharePayload = SharePayload(items: items)
          }
          Divider().overlay(FlareColors.borderSubtle)
        }
      }

    case .funding:
      if state.history.funding.isEmpty {
        historyEmptyView(
          stale: state.history.stale, unavailable: state.readUnavailable,
          title: "No funding history")
      } else {
        ForEach(Array(state.history.funding.enumerated()), id: \.offset) { _, payment in
          FundingPaymentRowView(
            payment: payment,
            symbol: state.marketSymbols[payment.marketId]
              ?? AddressFormatKt.shortAddress(address: payment.marketId)
          )
          Divider().overlay(FlareColors.borderSubtle)
        }
      }

    case .transfers:
      if state.history.transfers.isEmpty {
        historyEmptyView(
          stale: state.history.stale, unavailable: state.readUnavailable,
          title: "No transfer history")
      } else {
        ForEach(Array(state.history.transfers.enumerated()), id: \.offset) { _, transfer in
          FundMovementRowView(transfer: transfer)
          Divider().overlay(FlareColors.borderSubtle)
        }
      }

    case .predictions:
      if state.predictionHistory.isEmpty {
        historyEmptyView(
          stale: state.history.stale, unavailable: state.readUnavailable,
          title: "No prediction activity")
      } else {
        ForEach(state.predictionHistory, id: \.id) { item in
          PredictionActivityRowView(item: item)
          Divider().overlay(FlareColors.borderSubtle)
        }
      }
    }
  }

  @ViewBuilder
  private func historyEmptyView(stale: Bool, unavailable: Bool, title: String) -> some View {
    if stale && !unavailable {
      activitySkeleton
    } else {
      EmptyStateView(
        title: stale ? "History unavailable" : title,
        message: stale ? "" : "Completed account activity will appear here."
      )
    }
  }

  private var activitySkeleton: some View {
    VStack(spacing: 16) {
      ForEach(0..<3, id: \.self) { _ in
        FlareSkeletonBox(height: 48)
      }
    }
    .accessibilityLabel("Loading activity")
  }

  private func visibleSections(state: OrdersUiState, historySelected: Bool) -> [OrdersSection] {
    let base: [OrdersSection] =
      historySelected
      ? [.orders, .trades, .recaps, .funding, .transfers, .twap, .predictions]
      : [.open, .twap]
    return base.filter { section in
      (section != .twap || state.capabilities.twap)
        && (section != .predictions || state.capabilities.predictions)
    }
  }

  private func hasReadData(state: OrdersUiState) -> Bool {
    switch state.section {
    case .open: !state.account.openOrders.isEmpty
    case .twap: !state.activeTwaps.isEmpty || !state.twapHistory.isEmpty
    case .orders: !state.history.orders.isEmpty
    case .trades: !state.history.trades.isEmpty
    case .recaps: !state.recaps.isEmpty
    case .funding: !state.history.funding.isEmpty
    case .transfers: !state.history.transfers.isEmpty
    case .predictions: !state.predictionHistory.isEmpty
    }
  }

  private func canLoadMore(state: OrdersUiState) -> Bool {
    switch state.section {
    case .open, .twap, .recaps, .predictions: false
    case .orders: state.history.ordersHasMore
    case .trades: state.history.tradesHasMore
    case .funding: state.history.fundingHasMore
    case .transfers: state.history.transfersHasMore
    }
  }
}
