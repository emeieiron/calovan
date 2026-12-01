import SharedLogic
import SwiftUI

/// Markets' or Portfolio's navigation stack. Its root leaves room at the bottom for the portal
/// dock, so the last rows can scroll clear of it; pushed pages bring their own bottom controls.
struct FlareTabStack: View {
  @Bindable var store: FlareAppStore
  let tab: FlareTab

  var body: some View {
    NavigationStack(path: pathBinding) {
      FlareTabRoot(store: store, tab: tab)
        .safeAreaInset(edge: .bottom, spacing: 0) {
          Color.clear
            .frame(height: FlarePortalDock.reservedHeight(hasRoom: store.shellState.activeRoom != nil))
            .allowsHitTesting(false)
        }
        .toolbar(.hidden, for: .navigationBar)
        .navigationDestination(for: FlareRoute.self) { route in
          FlareRouteDestination(store: store, route: route)
            .toolbar(.hidden, for: .navigationBar)
        }
    }
    .tint(Color.accentColor)
  }

  private var pathBinding: Binding<[FlareRoute]> {
    Binding(get: { store.paths[tab] ?? [] }, set: { store.paths[tab] = $0 })
  }
}

private struct FlareTabRoot: View {
  let store: FlareAppStore
  let tab: FlareTab

  var body: some View {
    switch tab {
    case .markets:
      MarketsView(
        runtime: store.runtime,
        reselectionCount: store.reselectionCount(for: .markets),
        onMarketClick: { store.openTrade(marketAddress: $0) },
        onPredictionClick: { store.openPrediction(eventId: $0, marketId: $1) },
        onJoinRoom: { store.openTrade(marketAddress: $0, roomId: $1) },
        onOpenSetup: { store.openSetupForVenue() },
        onFinishSetup: store.finishSetup,
        onTradePlaced: { store.recordTrade(amountUsd: $0) }
      )
    case .portfolio:
      PortfolioView(
        runtime: store.runtime,
        reselectionCount: store.reselectionCount(for: .portfolio),
        openDeposit: Binding(
          get: { store.openPortfolioDeposit },
          set: { store.openPortfolioDeposit = $0 }
        ),
        onOpenSetup: { store.openSetupForVenue() },
        onMarketClick: { store.openTrade(marketAddress: $0) },
        onPositionClick: { store.openPosition(market: $0) },
        onPredictionClick: { store.openPrediction(eventId: $0, marketId: $1) },
        onFinishSetup: store.finishSetup
      )
    }
  }
}

private struct FlareRouteDestination: View {
  let store: FlareAppStore
  let route: FlareRoute

  var body: some View {
    switch route {
    case .trade(let marketAddress, let roomId):
      TradeView(
        runtime: store.runtime,
        marketAddress: marketAddress,
        roomId: roomId,
        isGuestMode: false,
        onBack: pop,
        onOpenSetup: { store.openSetupForVenue() },
        onOpenActivity: { store.openActivity() },
        onFinishSetup: store.finishSetup,
        onOrderPlaced: { store.recordTrade(amountUsd: $0) }
      )
    case .predictionDetail(let eventId, let marketId):
      PredictionDetailView(
        runtime: store.runtime,
        eventId: eventId,
        marketId: marketId,
        onBack: pop,
        onFinishSetup: store.finishSetup
      )
    case .position(let market):
      PositionDetailsView(
        runtime: store.runtime,
        market: market,
        onBack: pop,
        onFinishSetup: store.finishSetup
      )
    case .activity:
      VStack(spacing: 0) {
        BackBar(title: "", onBack: pop)
        OrdersView(
          runtime: store.runtime,
          onOpenSetup: { store.openSetupForVenue() },
          onFinishSetup: store.finishSetup
        )
      }
      .background(FlareColors.canvas)
    case .account:
      VStack(spacing: 0) {
        BackBar(title: "", onBack: pop)
        AccountView(
          runtime: store.runtime,
          receiveRequested: Binding(
            get: { store.receiveRequested },
            set: { store.receiveRequested = $0 }
          ),
          onOpenSettings: { store.openSettings() },
          onAddWallet: { store.openAccountSetup(mode: OnboardingContractKt.SETUP) },
          onContinueSetup: { profileId in
            store.openAccountSetup(mode: "CONTINUE", profileId: profileId)
          },
          onTopUpTradingAccount: { store.openTopUpTradingAccount() },
          onFinishSetup: store.finishSetup
        )
      }
      .background(FlareColors.canvas)
    case .settings:
      SettingsView(runtime: store.runtime, onBack: pop)
    case .accountSetup(let mode, let profileId):
      OnboardingRouteView(
        runtime: store.runtime,
        initialMode: mode,
        profileId: profileId,
        onCompleted: pop,
        onBack: pop
      )
    }
  }

  private func pop() {
    if !store.navigationPath.isEmpty { store.navigationPath.removeLast() }
  }
}

struct ActiveRoomPill: View {
  let room: TradeRoomState
  let onToggleMic: () -> Void
  let onOpen: () -> Void

  var body: some View {
    HStack(spacing: 8) {
      Button(action: onOpen) {
        HStack(spacing: 8) {
          Circle()
            .fill(room.connected ? FlareColors.positive : FlareColors.warning)
            .frame(width: 7, height: 7)
          Text("\(room.marketSymbol ?? room.marketId ?? "Room") · Live (\(max(1, room.participants.count)))")
            .font(FlareTypography.labelMedium)
            .foregroundStyle(FlareColors.textPrimary)
            .lineLimit(1)
        }
        .frame(maxHeight: .infinity)
        .contentShape(Rectangle())
      }
      .buttonStyle(.flarePress)

      Button(action: onToggleMic) {
        Image(systemName: room.micMuted ? "mic.slash.fill" : "mic.fill")
          .font(.system(size: 13, weight: .semibold))
          .foregroundStyle(room.micMuted ? FlareColors.textPrimary : Color.black)
          .frame(width: 30, height: 30)
          .background(room.micMuted ? FlareColors.elevated : FlareColors.positive, in: Circle())
          .contentTransition(.symbolEffect(.replace))
      }
      .buttonStyle(.flarePress)
      .sensoryFeedback(.impact(weight: .light), trigger: room.micMuted)
      .accessibilityLabel(room.micMuted ? "Unmute microphone" : "Mute microphone")
    }
    .frame(height: 42)
    .padding(.leading, 14)
    .padding(.trailing, 6)
  }
}
