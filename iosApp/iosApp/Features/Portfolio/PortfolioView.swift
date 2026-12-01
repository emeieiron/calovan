import SharedLogic
import SwiftUI

struct PortfolioView: View {
  let runtime: IosFlareRuntime
  let reselectionCount: Int
  @Binding var openDeposit: Bool
  let onOpenSetup: () -> Void
  let onMarketClick: (String) -> Void
  let onPositionClick: (String) -> Void
  let onPredictionClick: (_ eventId: String, _ marketId: String?) -> Void
  let onFinishSetup: (SetupNeed) -> Void

  @StateObject private var holder: ScopedViewModelHolder<PortfolioViewModel>
  @State private var state: PortfolioUiState? = nil
  @State private var page: PortfolioPage = .overview
  @State private var showBalanceBreakdown = false
  @State private var query = ""
  @State private var closeTargetMarket: String? = nil
  @State private var vaultAddress: String? = nil

  init(
    runtime: IosFlareRuntime,
    reselectionCount: Int,
    openDeposit: Binding<Bool> = .constant(false),
    onOpenSetup: @escaping () -> Void,
    onMarketClick: @escaping (String) -> Void,
    onPositionClick: @escaping (String) -> Void,
    onPredictionClick: @escaping (_ eventId: String, _ marketId: String?) -> Void,
    onFinishSetup: @escaping (SetupNeed) -> Void
  ) {
    self.runtime = runtime
    self.reselectionCount = reselectionCount
    self._openDeposit = openDeposit
    self.onOpenSetup = onOpenSetup
    self.onMarketClick = onMarketClick
    self.onPositionClick = onPositionClick
    self.onPredictionClick = onPredictionClick
    self.onFinishSetup = onFinishSetup
    _holder = StateObject(
      wrappedValue: ScopedViewModelHolder(runtime: runtime) { $0.portfolioViewModel() })
  }

  private func inspectedVault(in state: PortfolioUiState) -> VaultSummary? {
    guard let vaultAddress else { return nil }
    return state.accountVaults.first(where: { $0.vault.address == vaultAddress })?.vault
      ?? state.vaults.first(where: { $0.address == vaultAddress })
  }

  private func goBack() {
    guard state?.busy != true else { return }
    page = (page == .vaultDetail) ? .vaults : .overview
    query = ""
  }

  var body: some View {
    VStack(spacing: 0) {
      if let state {
        if page != .overview {
          let barTitle =
            (page == .vaultDetail)
            ? (inspectedVault(in: state)?.name ?? page.title)
            : page.title
          BackBar(title: barTitle, onBack: goBack)
        }

        ScrollView(showsIndicators: false) {
          VStack(alignment: .leading, spacing: 0) {
            if state.profile.ownerAddress == nil && state.profile.apiWalletAddress == nil {
              unconnectedView
            } else {
              if let notice = state.positionNotice, page == .overview || page == .positions {
                ActionNoticeView(message: notice, tone: .alert)
                  .padding(.bottom, 12)
              }
              pageBody(state: state)
            }
          }
          .padding(.horizontal, 24)
          .padding(.bottom, 32)
        }
      } else {
        Spacer()
        ProgressView().tint(FlareColors.positive)
        Spacer()
      }
    }
    .background(FlareColors.canvas)
    .sheet(
      isPresented: Binding(
        get: { closeTargetMarket != nil },
        set: { open in if !open { closeTargetMarket = nil } }
      )
    ) {
      if let state, let market = closeTargetMarket,
        let position = state.account.positions.first(where: { $0.marketId == market })
      {
        ClosePositionSheetView(
          state: state,
          position: position,
          chain: runtime.venue.descriptor.chain,
          onIntent: holder.viewModel.onIntent,
          onDismiss: { closeTargetMarket = nil },
          onClosed: { closeTargetMarket = nil }
        )
        .presentationDetents([.medium])
      }
    }
    .sheet(
      isPresented: Binding(
        get: { state?.fundingMode != nil },
        set: { open in
          if !open && state?.busy != true && state?.fundingSwap.working != true {
            holder.viewModel.onIntent(intent: PortfolioIntentCloseFunding.shared)
          }
        }
      )
    ) {
      if let state {
        FundingSheetView(
          state: state,
          venue: runtime.venue.descriptor,
          explorer: runtime.explorer,
          onIntent: holder.viewModel.onIntent
        )
        .presentationDetents([.medium, .large])
      }
    }
    .sheet(
      isPresented: Binding(
        get: { state?.vaultAction != nil && state?.selectedVault != nil },
        set: { open in
          if !open && state?.busy != true {
            holder.viewModel.onIntent(intent: PortfolioIntentDismissVaultAction.shared)
          }
        }
      )
    ) {
      if let state {
        VaultActionSheetView(
          state: state,
          venue: runtime.venue.descriptor,
          explorer: runtime.explorer,
          onIntent: holder.viewModel.onIntent
        )
        .presentationDetents([.medium, .large])
      }
    }
    .task {
      await withTaskGroup(of: Void.self) { group in
        group.addTask { @MainActor in
          await collectStateFlow(holder.viewModel.uiState) { newState in
            state = newState
            if let target = closeTargetMarket,
              !newState.account.positions.contains(where: { $0.marketId == target })
            {
              closeTargetMarket = nil
            }
          }
        }
        group.addTask {
          try? await holder.viewModel.refreshWhileVisible()
        }
      }
    }
    .onChange(of: page) { _, newPage in
      holder.viewModel.onIntent(
        intent: PortfolioIntentSetHistoryVisible(visible: newPage == .history))
      if newPage == .vaults {
        holder.viewModel.onIntent(intent: PortfolioIntentRefreshVaults.shared)
      }
      if newPage == .vaultDetail, let vaultAddress {
        holder.viewModel.onIntent(
          intent: PortfolioIntentInspectVaultCollateral(vaultAddress: vaultAddress))
      }
    }
    .onChange(of: vaultAddress) { _, addr in
      if page == .vaultDetail, let addr {
        holder.viewModel.onIntent(intent: PortfolioIntentInspectVaultCollateral(vaultAddress: addr))
      }
    }
    .onChange(of: reselectionCount) { _, _ in
      if state?.busy != true {
        page = .overview
        query = ""
      }
    }
    .onAppear {
      if openDeposit {
        openDeposit = false
        holder.viewModel.onIntent(intent: PortfolioIntentOpenFunding(mode: .deposit))
      }
    }
    .onChange(of: openDeposit) { _, requested in
      if requested {
        openDeposit = false
        holder.viewModel.onIntent(intent: PortfolioIntentOpenFunding(mode: .deposit))
      }
    }
  }

  private var unconnectedView: some View {
    VStack(alignment: .leading, spacing: 0) {
      Text("Portfolio")
        .font(FlareTypography.headlineMedium)
        .foregroundStyle(FlareColors.textPrimary)
        .padding(.top, FlareSpacing.lg)
        .padding(.bottom, FlareSpacing.md)

      Text("Your portfolio starts here")
        .font(FlareTypography.headlineMedium)
        .foregroundStyle(FlareColors.textPrimary)

      Text("Connect a wallet to view your assets and positions.")
        .font(FlareTypography.bodyMedium)
        .foregroundStyle(FlareColors.textSecondary)
        .padding(.top, 12)

      FlareButton(text: "Create or import wallet", action: onOpenSetup)
        .padding(.top, 24)
    }
  }

  @ViewBuilder
  private func pageBody(state: PortfolioUiState) -> some View {
    switch page {
    case .overview:
      PortfolioOverviewView(
        state: state,
        expanded: showBalanceBreakdown,
        onToggleExpanded: { showBalanceBreakdown.toggle() },
        onIntent: holder.viewModel.onIntent,
        onSelectPage: { next in
          query = ""
          page = next
        },
        onFinishSetup: onFinishSetup
      )
    case .positions:
      positionsPage(state: state)
    case .holdings:
      holdingsPage(state: state)
    case .history:
      PortfolioPerformanceChartView(
        points: state.chartPoints,
        range: state.chartRange,
        metric: state.chartMetric,
        loading: state.chartLoading || (!state.chartLoaded && state.chartError == nil),
        error: state.chartError,
        onRangeSelect: {
          holder.viewModel.onIntent(intent: PortfolioIntentSelectChartRange(range: $0))
        },
        onMetricSelect: {
          holder.viewModel.onIntent(intent: PortfolioIntentSelectChartMetric(metric: $0))
        }
      )
    case .vaults:
      vaultsPage(state: state)
    case .vaultDetail:
      if let vault = inspectedVault(in: state) {
        VaultDetailsView(
          state: state,
          vault: vault,
          venue: runtime.venue.descriptor,
          onIntent: holder.viewModel.onIntent,
          onFinishSetup: onFinishSetup
        )
      } else {
        QuietPortfolioMessageView(message: "This vault is no longer available")
      }
    case .rewards:
      if let rewards = state.rewards, !rewards.isEmpty {
        RewardsDetailsView(state: state, venue: runtime.venue.descriptor)
      } else if !state.rewardsLoaded && !state.rewardsError {
        PortfolioShimmerView()
      } else {
        QuietPortfolioMessageView(
          message: state.rewardsError ? "Rewards unavailable" : "No rewards yet")
      }
    case .predictions:
      predictionsPage(state: state)
    }
  }

  @ViewBuilder
  private func positionsPage(state: PortfolioUiState) -> some View {
    let positions = state.account.positions.sorted { lhs, rhs in
      abs(Double(lhs.size) ?? 0) * lhs.entryPrice > abs(Double(rhs.size) ?? 0) * rhs.entryPrice
    }
    if positions.count > 8 || !query.isEmpty {
      FlareSearchField(query: $query, placeholder: "Search positions")
        .padding(.bottom, 16)
    }
    let visible = positions.filter { pos in
      let label = state.marketSymbols[pos.marketId] ?? pos.marketId
      return query.isEmpty || label.localizedCaseInsensitiveContains(query)
    }
    if positions.isEmpty {
      PositionsEmptyStateView(state: state)
    } else if visible.isEmpty {
      QuietPortfolioMessageView(message: "No matching positions")
    } else {
      LazyVStack(spacing: 0) {
        ForEach(visible, id: \.marketId) { position in
          let closing = state.closingPositions.contains(position.marketId)
          let symbol =
            state.marketSymbols[position.marketId]
            ?? AddressFormatKt.shortAddress(address: position.marketId)
          SwipeActionRowView(
            label: "Close",
            enabled: !state.busy && !closing
              && state.capabilities.unavailableReason(kind: .trading) == nil,
            onAction: { closeTargetMarket = position.marketId }
          ) {
            PositionRowView(
              position: position,
              symbol: symbol,
              markPrice: state.markPrices[position.marketId]?.doubleValue,
              enabled: !state.busy,
              closing: closing,
              onClick: { onPositionClick(position.marketId) }
            )
          }
          Divider().overlay(FlareColors.borderSubtle)
        }
      }
    }
  }

  @ViewBuilder
  private func holdingsPage(state: PortfolioUiState) -> some View {
    if state.spotHoldings.count > 8 || !query.isEmpty {
      FlareSearchField(query: $query, placeholder: "Search holdings")
        .padding(.bottom, 16)
    }
    let visible = state.spotHoldings.filter { holding in
      query.isEmpty || holding.symbol.localizedCaseInsensitiveContains(query)
        || holding.name.localizedCaseInsensitiveContains(query)
    }
    if state.spotHoldings.isEmpty {
      HoldingsEmptyStateView(state: state)
    } else if visible.isEmpty {
      QuietPortfolioMessageView(message: "No matching holdings")
    } else {
      LazyVStack(spacing: 0) {
        ForEach(Array(visible.enumerated()), id: \.offset) { _, holding in
          HoldingRowView(
            holding: holding,
            enabled: holding.marketAddress != nil && !state.busy,
            onClick: {
              if let marketAddress = holding.marketAddress {
                onMarketClick(marketAddress)
              }
            }
          )
          Divider().overlay(FlareColors.borderSubtle)
        }
      }
    }
  }

  @ViewBuilder
  private func vaultsPage(state: PortfolioUiState) -> some View {
    let ownedAddresses = Set(state.accountVaults.map { $0.vault.address })
    var seenAddresses = Set<String>()
    let available = state.vaults.filter { vault in
      guard !ownedAddresses.contains(vault.address) else { return false }
      return seenAddresses.insert(vault.address).inserted
    }
    let ownedMatches = state.accountVaults.filter {
      query.isEmpty || $0.vault.name.localizedCaseInsensitiveContains(query)
    }
    let availableMatches = available.filter {
      query.isEmpty || $0.name.localizedCaseInsensitiveContains(query)
    }
    let protocolMatches = availableMatches.filter { $0.kind == .protocol }
    let userMatches = availableMatches.filter { $0.kind != .protocol }
    let protocolSummary = runtime.venue.descriptor.vaults.protocolVault?.summary

    Text("Invested in vaults")
      .font(FlareTypography.bodyMedium)
      .foregroundStyle(FlareColors.textSecondary)

    if !state.vaultsLoaded && state.vaultsError == nil {
      PortfolioShimmerView(balance: true)
    } else {
      let totalInvested = state.accountVaults.reduce(0.0) { $0 + $1.value }
      Text(state.vaultsLoaded ? MarketsRepositoryKt.formatBalance(value: totalInvested) : "—")
        .font(FlareTypography.displaySmall)
        .monospacedDigit()
        .foregroundStyle(FlareColors.textPrimary)
        .padding(.top, 8)
    }

    if state.vaultsLoaded && state.vaultsError != nil {
      Text("Last updated earlier")
        .font(FlareTypography.bodySmall)
        .foregroundStyle(FlareColors.textTertiary)
        .padding(.top, 4)
    } else if state.vaultsError != nil {
      QuietPortfolioMessageView(message: "Vaults unavailable")
    }

    if state.vaults.count > 8 || !query.isEmpty {
      FlareSearchField(query: $query, placeholder: "Search vaults")
        .padding(.top, 20)
    }

    if !ownedMatches.isEmpty {
      SectionLabelView(title: "Your deposits")
    } else if state.vaultsLoaded && ownedAddresses.isEmpty
      && query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    {
      QuietPortfolioMessageView(message: "No vault deposits yet")
    }

    ForEach(ownedMatches, id: \.vault.address) { position in
      VaultSummaryRowView(
        title: position.vault.name,
        value: MarketsRepositoryKt.formatBalance(value: position.value),
        subtitle: "\(BalanceFormattingKt.formatTokenBalance(amount: position.shares)) shares"
      ) {
        vaultAddress = position.vault.address
        page = .vaultDetail
      }
    }

    ForEach(protocolMatches, id: \.address) { vault in
      ProtocolVaultCardView(vault: vault, summary: protocolSummary) {
        vaultAddress = vault.address
        page = .vaultDetail
      }
    }

    if !userMatches.isEmpty {
      SectionLabelView(title: "Discover")
    }
    ForEach(userMatches, id: \.address) { vault in
      VaultSummaryRowView(
        title: vault.name,
        value: MarketsRepositoryKt.formatBalance(value: vault.totalValue),
        subtitle: "Assets managed · \(VaultFactFormattingKt.managerFeeRate(fee: vault.fee)) fee"
      ) {
        vaultAddress = vault.address
        page = .vaultDetail
      }
    }

    if !state.vaultsLoaded && state.vaultsError == nil {
      PortfolioShimmerView()
    } else if ownedMatches.isEmpty && availableMatches.isEmpty {
      if !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
        QuietPortfolioMessageView(message: "No matching vaults")
      } else if state.vaultsLoaded {
        QuietPortfolioMessageView(message: "No vaults available")
      }
    }
  }

  @ViewBuilder
  private func predictionsPage(state: PortfolioUiState) -> some View {
    if let notice = state.predictionNotice {
      ActionNoticeView(message: notice, tone: .alert)
        .padding(.bottom, 12)
    }
    if state.predictionPositions.count > 6 || !query.isEmpty {
      FlareSearchField(query: $query, placeholder: "Search predictions")
        .padding(.bottom, 16)
    }
    let visible = state.predictionPositions.filter { pos in
      query.isEmpty || pos.eventTitle.localizedCaseInsensitiveContains(query)
        || pos.marketTitle.localizedCaseInsensitiveContains(query)
    }
    if state.predictionPositions.isEmpty {
      QuietPortfolioMessageView(message: "No prediction positions yet")
    } else if visible.isEmpty {
      QuietPortfolioMessageView(message: "No matching predictions")
    } else {
      LazyVStack(spacing: 0) {
        ForEach(visible, id: \.positionId) { position in
          let busy =
            state.busy || state.closingPredictionIds.contains(position.positionId)
            || state.claimingPredictionIds.contains(position.positionId)
          PredictionPositionPortfolioRowView(
            position: position,
            busy: busy,
            onClick: {
              onPredictionClick(position.eventId ?? position.marketId, position.marketId)
            },
            onSell: {
              holder.viewModel.onIntent(
                intent: PortfolioIntentClosePrediction(positionId: position.positionId))
            },
            onClaim: {
              holder.viewModel.onIntent(
                intent: PortfolioIntentClaimPrediction(positionId: position.positionId))
            }
          )
          Divider().overlay(FlareColors.borderSubtle)
        }
      }
    }
  }
}
