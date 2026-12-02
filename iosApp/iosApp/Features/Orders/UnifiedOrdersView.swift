import SharedLogic
import SwiftUI

/// Multi-venue Activity view merging open orders, order history, fills, funding, and transfers
/// across every configured venue with venue badges, venue filter chips, and venue-accurate cancel.
struct UnifiedOrdersView: View {
  let sessionHost: IosFlareSessionHost
  let onOpenTrade: (_ canonicalId: String?, _ venueId: String, _ marketId: String) -> Void

  @State private var state = UnifiedOrdersUiState(
    loading: false,
    selectedSection: .open,
    selectedVenueFilter: nil,
    availableVenues: [],
    openOrders: [],
    orderHistory: [],
    trades: [],
    funding: [],
    transfers: [],
    cancellingKeys: [],
    error: nil
  )

  private let sections: [OrdersSection] = [.open, .orders, .trades, .funding, .transfers]

  var body: some View {
    ScrollView(showsIndicators: false) {
      VStack(alignment: .leading, spacing: 14) {
        Text("Activity")
          .font(FlareTypography.headlineMedium)
          .foregroundStyle(FlareColors.textPrimary)
          .padding(.top, FlareSpacing.sm)

        if state.availableVenues.count > 1 {
          ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
              FlareChip(
                text: "All venues",
                selected: state.selectedVenueFilter == nil,
                action: { sessionHost.unifiedOrdersViewModel.selectVenueFilter(venueId: nil) }
              )
              ForEach(state.availableVenues, id: \.venueId) { venue in
                FlareChip(
                  text: venue.descriptor.displayName,
                  selected: state.selectedVenueFilter == venue.venueId,
                  action: {
                    sessionHost.unifiedOrdersViewModel.selectVenueFilter(venueId: venue.venueId)
                  }
                )
              }
            }
          }
        }

        FlareFilterChipsView(
          labels: sections.map { $0 == .open ? "Open" : $0.label },
          selectedIndex: sections.firstIndex(of: state.selectedSection) ?? 0,
          onSelect: { idx in
            guard idx >= 0, idx < sections.count else { return }
            sessionHost.unifiedOrdersViewModel.selectSection(section: sections[idx])
          }
        )
        .padding(.horizontal, -24)

        if let error = state.error {
          ActionNoticeView(message: error, tone: .alert)
        }

        sectionList
      }
      .padding(.horizontal, 24)
      .padding(.bottom, 32)
    }
    .refreshable {
      sessionHost.unifiedOrdersViewModel.refresh()
    }
    .background(FlareColors.canvas.ignoresSafeArea())
    .task {
      let vm = sessionHost.unifiedOrdersViewModel
      state = vm.uiState.value
      vm.refresh()
      await collectStateFlow(vm.uiState) { next in
        state = next
      }
    }
  }

  @ViewBuilder
  private var sectionList: some View {
    switch state.selectedSection {
    case .open:
      if state.openOrders.isEmpty {
        EmptyStateView(
          title: "No open orders",
          message: "Active limit and trigger orders across your configured venues appear here."
        )
        .padding(.top, 24)
      } else {
        VStack(spacing: 8) {
          ForEach(state.openOrders, id: \.cancelKey) { item in
            openOrderRow(item)
          }
        }
      }
    case .orders:
      if state.orderHistory.isEmpty {
        EmptyStateView(
          title: "No order history", message: "Recent orders across venues appear here."
        )
        .padding(.top, 24)
      } else {
        VStack(spacing: 8) {
          ForEach(Array(state.orderHistory.enumerated()), id: \.offset) { _, item in
            HStack {
              VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                  Text(item.symbol)
                    .font(FlareTypography.titleMedium)
                    .foregroundStyle(FlareColors.textPrimary)
                  venueBadge(item.venueDisplayName)
                }
                Text("\(item.entry.order.isBuy ? "Buy" : "Sell") · \(item.entry.status)")
                  .font(FlareTypography.bodySmall)
                  .foregroundStyle(FlareColors.textSecondary)
              }
              Spacer()
              if let px = item.entry.order.price?.doubleValue {
                Text(MarketsRepositoryKt.formatPrice(value: px))
                  .font(FlareTypography.bodyMedium)
                  .monospacedDigit()
                  .foregroundStyle(FlareColors.textPrimary)
              }
            }
            .padding(14)
            .background(
              FlareColors.surface,
              in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
            )
          }
        }
      }
    case .trades:
      if state.trades.isEmpty {
        EmptyStateView(
          title: "No trades yet", message: "Executed fills across your venues appear here."
        )
        .padding(.top, 24)
      } else {
        VStack(spacing: 8) {
          ForEach(Array(state.trades.enumerated()), id: \.offset) { _, item in
            HStack {
              VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                  Text(item.symbol)
                    .font(FlareTypography.titleMedium)
                    .foregroundStyle(FlareColors.textPrimary)
                  venueBadge(item.venueDisplayName)
                }
                Text(
                  "\(item.fill.action.isEmpty ? "Fill" : item.fill.action) · \(MarketsRepositoryKt.formatQuantity(value: item.fill.size, decimals: 4))"
                )
                .font(FlareTypography.bodySmall)
                .foregroundStyle(FlareColors.textSecondary)
              }
              Spacer()
              Text(MarketsRepositoryKt.formatPrice(value: item.fill.price))
                .font(FlareTypography.bodyMedium)
                .monospacedDigit()
                .foregroundStyle(FlareColors.textPrimary)
            }
            .padding(14)
            .background(
              FlareColors.surface,
              in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
            )
          }
        }
      }
    case .funding:
      if state.funding.isEmpty {
        EmptyStateView(
          title: "No funding history", message: "Funding payments across venues appear here."
        )
        .padding(.top, 24)
      } else {
        VStack(spacing: 8) {
          ForEach(Array(state.funding.enumerated()), id: \.offset) { _, item in
            HStack {
              HStack(spacing: 6) {
                Text(item.symbol)
                  .font(FlareTypography.titleMedium)
                  .foregroundStyle(FlareColors.textPrimary)
                venueBadge(item.venueDisplayName)
              }
              Spacer()
              Text(MarketsRepositoryKt.formatSignedBalance(value: item.payment.amount))
                .font(FlareTypography.bodyMedium)
                .monospacedDigit()
                .foregroundStyle(
                  item.payment.amount >= 0 ? FlareColors.positive : FlareColors.negative
                )
            }
            .padding(14)
            .background(
              FlareColors.surface,
              in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
            )
          }
        }
      }
    case .transfers, .twap, .recaps, .predictions:
      if state.transfers.isEmpty {
        EmptyStateView(
          title: "No transfers yet", message: "Deposits and withdrawals across venues appear here."
        )
        .padding(.top, 24)
      } else {
        VStack(spacing: 8) {
          ForEach(Array(state.transfers.enumerated()), id: \.offset) { _, item in
            HStack {
              VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                  let kindLabel = item.movement.kind.name
                    .replacingOccurrences(of: "_", with: " ")
                    .capitalized
                  Text(kindLabel)
                    .font(FlareTypography.titleMedium)
                    .foregroundStyle(FlareColors.textPrimary)
                  venueBadge(item.venueDisplayName)
                }
                Text(item.movement.status)
                  .font(FlareTypography.bodySmall)
                  .foregroundStyle(FlareColors.textSecondary)
              }
              Spacer()
              Text(MarketsRepositoryKt.formatBalance(value: item.movement.amount))
                .font(FlareTypography.bodyMedium)
                .monospacedDigit()
                .foregroundStyle(FlareColors.textPrimary)
            }
            .padding(14)
            .background(
              FlareColors.surface,
              in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
            )
          }
        }
      }
    }
  }

  private func openOrderRow(_ item: MultiVenueOpenOrder) -> some View {
    let cancelling = state.cancellingKeys.contains(item.cancelKey)
    return HStack(spacing: 12) {
      Button {
        onOpenTrade(item.canonicalId, item.venueId, item.order.marketId)
      } label: {
        VStack(alignment: .leading, spacing: 3) {
          HStack(spacing: 6) {
            Text(item.symbol)
              .font(FlareTypography.titleMedium)
              .foregroundStyle(FlareColors.textPrimary)
            Text(item.order.isBuy ? "Buy" : "Sell")
              .font(FlareTypography.labelSmall)
              .foregroundStyle(item.order.isBuy ? FlareColors.positive : FlareColors.negative)
            venueBadge(item.venueDisplayName)
          }
          let priceText =
            item.order.price.map { MarketsRepositoryKt.formatPrice(value: $0.doubleValue) }
            ?? item.order.triggerPrice.map {
              "Trigger \(MarketsRepositoryKt.formatPrice(value: $0.doubleValue))"
            }
            ?? "Market"
          let sizeText =
            item.order.remainingSize.map {
              MarketsRepositoryKt.formatQuantity(value: $0.doubleValue, decimals: 4)
            } ?? ""
          Text("\(priceText)\(sizeText.isEmpty ? "" : " · \(sizeText)")")
            .font(FlareTypography.bodySmall)
            .monospacedDigit()
            .foregroundStyle(FlareColors.textSecondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
      }
      .buttonStyle(.flarePress)

      Button {
        sessionHost.unifiedOrdersViewModel.cancelOrder(item: item)
      } label: {
        if cancelling {
          ProgressView().tint(FlareColors.textSecondary)
        } else {
          Text("Cancel")
            .font(FlareTypography.labelMedium)
            .foregroundStyle(FlareColors.negative)
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .background(FlareColors.negative.opacity(0.12), in: Capsule())
        }
      }
      .disabled(cancelling)
      .buttonStyle(.flarePress)
    }
    .padding(14)
    .background(
      FlareColors.surface, in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
    )
    .overlay(
      RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
        .stroke(FlareColors.borderSubtle, lineWidth: 1)
    )
  }

  private func venueBadge(_ name: String) -> some View {
    Text(name)
      .font(FlareTypography.labelSmall)
      .foregroundStyle(FlareColors.textSecondary)
      .padding(.horizontal, 6)
      .padding(.vertical, 2)
      .background(FlareColors.elevated, in: Capsule())
  }
}
