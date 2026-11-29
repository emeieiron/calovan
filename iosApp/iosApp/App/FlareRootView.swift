import SharedLogic
import SwiftUI

struct FlareRootView: View {
  @State private var store = FlareAppStore()
  @Environment(\.scenePhase) private var scenePhase

  var body: some View {
    ZStack {
      FlareColors.canvas.ignoresSafeArea()

      switch store.shellState.stage {
      case .onboarding:
        onboardingOrGuestView
      case .ready:
        mainShellView
      case .loading, .locked:
        EmptyView()
      }

      LaunchCurtainView(
        stage: store.shellState.stage,
        finishedSetup: store.shellState.finishedSetup,
        locked: store.shellState.unlockError != nil,
        onUnlock: store.retryUnlock
      )
    }
    .preferredColorScheme(.dark)
    .task {
      await store.observeRuntime()
    }
    .onChange(of: scenePhase) { _, phase in
      store.setForeground(phase == .active)
    }
  }

  @ViewBuilder
  private var onboardingOrGuestView: some View {
    if let invite = store.guestRoomInvite {
      TradeView(
        runtime: store.runtime,
        marketAddress: store.guestMarketAddress,
        roomId: invite.roomId,
        isGuestMode: true,
        onBack: {
          store.runtime.activeRoomController.leaveRoom()
          store.guestRoomInvite = nil
        },
        onOpenSetup: {
          store.runtime.activeRoomController.leaveRoom()
          store.guestRoomInvite = nil
        },
        onOpenActivity: nil,
        onFinishSetup: store.finishSetup
      )
    } else {
      OnboardingRouteView(
        runtime: store.runtime,
        initialMode: store.shellState.resumedSetupProfileId != nil
          ? OnboardingContractKt.RESUME : nil,
        profileId: store.shellState.resumedSetupProfileId,
        onCompleted: {},
        onBack: nil
      )
    }
  }

  private var mainShellView: some View {
    NavigationStack(path: $store.navigationPath) {
      ZStack(alignment: .bottom) {
        tabContent
          .frame(maxWidth: .infinity, maxHeight: .infinity)

        if let room = store.shellState.activeRoom, !viewingActiveRoom(room) {
          FloatingActiveRoomPillView(
            room: room,
            onToggleMic: store.toggleActiveRoomMic,
            onClick: {
              store.openTrade(marketAddress: room.marketId, roomId: room.roomId)
            }
          )
          .padding(.bottom, 14)
        }
      }
      .safeAreaInset(edge: .bottom, spacing: 0) {
        if store.navigationPath.isEmpty {
          FlareBottomBarView(
            selectedTab: store.selectedTab,
            onSelectTab: store.selectTab
          )
        }
      }
      .navigationDestination(for: FlareRoute.self) { route in
        routeDestinationView(route)
          .toolbar(.hidden, for: .navigationBar)
      }
      .toolbar(.hidden, for: .navigationBar)
    }
  }

  @ViewBuilder
  private var tabContent: some View {
    switch store.selectedTab {
    case .markets:
      MarketsView(
        runtime: store.runtime,
        reselectionCount: store.reselectionCount(for: .markets),
        onMarketClick: { store.openTrade(marketAddress: $0) },
        onPredictionClick: { store.openPrediction(eventId: $0, marketId: $1) },
        onJoinRoom: { store.openTrade(marketAddress: $0, roomId: $1) }
      )
    case .portfolio:
      PortfolioView(
        runtime: store.runtime,
        reselectionCount: store.reselectionCount(for: .portfolio),
        onOpenSetup: { store.openAccountSetup(mode: "CREATE") },
        onMarketClick: { store.openTrade(marketAddress: $0) },
        onPositionClick: { store.openPosition(market: $0) },
        onPredictionClick: { store.openPrediction(eventId: $0, marketId: $1) },
        onFinishSetup: store.finishSetup
      )
    case .activity:
      OrdersView(
        runtime: store.runtime,
        onOpenSetup: { store.openAccountSetup(mode: "CREATE") },
        onFinishSetup: store.finishSetup
      )
    case .account:
      AccountView(
        runtime: store.runtime,
        receiveRequested: Binding(
          get: { store.receiveRequested },
          set: { store.receiveRequested = $0 }
        ),
        onOpenSettings: { store.openSettings() },
        onAddWallet: { store.openAccountSetup(mode: "CREATE") },
        onFinishSetup: store.finishSetup
      )
    }
  }

  @ViewBuilder
  private func routeDestinationView(_ route: FlareRoute) -> some View {
    switch route {
    case .trade(let marketAddress, let roomId):
      TradeView(
        runtime: store.runtime,
        marketAddress: marketAddress,
        roomId: roomId,
        isGuestMode: false,
        onBack: { store.navigationPath.removeLast() },
        onOpenSetup: { store.openAccountSetup(mode: "CREATE") },
        onOpenActivity: { store.selectTab(.activity) },
        onFinishSetup: store.finishSetup
      )
    case .predictionDetail(let eventId, let marketId):
      PredictionDetailView(
        runtime: store.runtime,
        eventId: eventId,
        marketId: marketId,
        onBack: { store.navigationPath.removeLast() },
        onFinishSetup: store.finishSetup
      )
    case .position(let market):
      PositionDetailsView(
        runtime: store.runtime,
        market: market,
        onBack: { store.navigationPath.removeLast() },
        onFinishSetup: store.finishSetup
      )
    case .settings:
      SettingsView(
        runtime: store.runtime,
        onBack: { store.navigationPath.removeLast() }
      )
    case .accountSetup(let mode, let profileId):
      OnboardingRouteView(
        runtime: store.runtime,
        initialMode: mode,
        profileId: profileId,
        onCompleted: { store.navigationPath.removeLast() },
        onBack: { store.navigationPath.removeLast() }
      )
    }
  }

  private func viewingActiveRoom(_ room: TradeRoomState) -> Bool {
    guard let dest = store.currentTradeDestination else { return false }
    return dest.roomId == room.roomId || dest.marketAddress == nil
      || dest.marketAddress == room.marketId
  }
}
