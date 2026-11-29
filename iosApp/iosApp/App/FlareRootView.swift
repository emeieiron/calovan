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
      // Face ID, passcode and paste prompts make the scene inactive; locking then would cancel them.
      switch phase {
      case .active: store.setForeground(true)
      case .background: store.setForeground(false)
      default: break
      }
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
    TabView(selection: Binding(get: { store.selectedTab }, set: { store.selectTab($0) })) {
      ForEach(FlareTab.allCases, id: \.self) { tab in
        Tab(tab.title, systemImage: tab.systemImage, value: tab) {
          FlareTabStack(store: store, tab: tab)
        }
      }
    }
    .tint(FlareColors.textPrimary)
    .flareTabBarMinimizesOnScroll()
    .modifier(
      ActiveRoomAccessory(
        room: store.shellState.activeRoom,
        onToggleMic: store.toggleActiveRoomMic,
        onOpen: { room in store.openTrade(marketAddress: room.marketId, roomId: room.roomId) }
      )
    )
  }
}
