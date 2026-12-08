import SharedLogic
import SwiftUI

/// Direct modal host for per-venue Receive, Funding (deposit/swap), and Withdraw sheets,
/// replacing the legacy single-venue Portfolio and Account drilldown screens.
struct VenueSheetHostView: View {
  let runtime: IosCalovanRuntime
  let summary: VenueSummary?
  let kind: VenueSheetKind
  let onDismiss: () -> Void

  var body: some View {
    switch kind {
    case .receive:
      let address = summary?.ownerAddress ?? ""
      let descriptor = runtime.venue.descriptor
      ReceiveSheetView(
        title: "Receive · \(descriptor.displayName)",
        accountLabel: descriptor.setup.openTradingAccount
          ? "your \(descriptor.chain.name) main wallet"
          : "your \(descriptor.displayName) wallet",
        address: address,
        venue: descriptor,
        onDismiss: onDismiss
      )
      .presentationDetents([.large])
      .presentationBackground(CalovanColors.surface)

    case .funding:
      VenueFundingSheetHost(runtime: runtime, onDismiss: onDismiss)
        .presentationDetents([.large])
        .presentationBackground(CalovanColors.surface)

    case .withdraw:
      VenueWithdrawSheetHost(runtime: runtime, summary: summary, onDismiss: onDismiss)
        .presentationDetents([.large])
        .presentationBackground(CalovanColors.surface)
    }
  }
}

private struct VenueFundingSheetHost: View {
  let runtime: IosCalovanRuntime
  let onDismiss: () -> Void

  @StateObject private var holder: ScopedViewModelHolder<PortfolioViewModel>
  @State private var state: PortfolioUiState? = nil
  @State private var opened = false

  init(runtime: IosCalovanRuntime, onDismiss: @escaping () -> Void) {
    self.runtime = runtime
    self.onDismiss = onDismiss
    _holder = StateObject(
      wrappedValue: ScopedViewModelHolder(runtime: runtime) { $0.portfolioViewModel() }
    )
  }

  var body: some View {
    Group {
      if let state, state.fundingMode != nil {
        FundingSheetView(
          state: state,
          venue: runtime.venue.descriptor,
          explorer: TransactionExplorer(explorer: runtime.venue.descriptor.explorer),
          onIntent: holder.viewModel.onIntent
        )
      } else {
        ProgressView()
          .tint(CalovanColors.positive)
          .frame(maxWidth: .infinity, maxHeight: .infinity)
          .background(CalovanColors.surface)
      }
    }
    .task {
      holder.viewModel.onIntent(intent: PortfolioIntentOpenFunding(mode: .deposit))
      await collectStateFlow(holder.viewModel.uiState) { next in
        if next.fundingMode != nil {
          opened = true
        } else if opened {
          onDismiss()
        }
        state = next
      }
    }
    .onDisappear {
      holder.viewModel.onIntent(intent: PortfolioIntentCloseFunding.shared)
    }
  }
}

private struct VenueWithdrawSheetHost: View {
  let runtime: IosCalovanRuntime
  let summary: VenueSummary?
  let onDismiss: () -> Void

  @StateObject private var holder: ScopedViewModelHolder<SettingsViewModel>
  @State private var state: SettingsUiState? = nil

  init(runtime: IosCalovanRuntime, summary: VenueSummary?, onDismiss: @escaping () -> Void) {
    self.runtime = runtime
    self.summary = summary
    self.onDismiss = onDismiss
    _holder = StateObject(
      wrappedValue: ScopedViewModelHolder(runtime: runtime) { $0.settingsViewModel() }
    )
  }

  var body: some View {
    Group {
      if let state {
        WithdrawSheetView(
          state: state,
          venue: runtime.venue.descriptor,
          explorer: TransactionExplorer(explorer: runtime.venue.descriptor.explorer),
          activeAddress: summary?.ownerAddress ?? state.profile.ownerAddress,
          onIntent: holder.viewModel.onIntent,
          onDismiss: {
            holder.viewModel.onIntent(intent: SettingsIntentDismissWithdraw.shared)
            onDismiss()
          }
        )
      } else {
        ProgressView()
          .tint(CalovanColors.positive)
          .frame(maxWidth: .infinity, maxHeight: .infinity)
          .background(CalovanColors.surface)
      }
    }
    .task {
      holder.viewModel.onIntent(intent: SettingsIntentOpenWithdraw.shared)
      await collectStateFlow(holder.viewModel.uiState) { next in
        state = next
      }
    }
    .onDisappear {
      holder.viewModel.onIntent(intent: SettingsIntentDismissWithdraw.shared)
    }
  }
}
