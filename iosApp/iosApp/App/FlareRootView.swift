import SharedLogic
import SwiftUI

struct FlareRootView: View {
  @State private var store = FlareAppStore()
  @State private var portfolioOpened = false
  @Environment(\.scenePhase) private var scenePhase

  var body: some View {
    ZStack {
      FlareColors.canvas.ignoresSafeArea()

      switch store.shellState.stage {
      case .onboarding:
        onboardingOrGuestView
          .id(store.activeVenueId)
      case .ready:
        mainShellView
          .id(store.activeVenueId)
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
    .sheet(isPresented: $store.showVenueSwitcher) {
      VenueSwitcherSheet(
        activeVenueId: store.activeVenueId,
        summaries: store.resolvedVenueSummaries,
        onSelectVenue: { venueId in
          store.switchVenue(to: venueId)
        },
        onDismiss: { store.showVenueSwitcher = false }
      )
      .presentationDetents([.medium, .large])
      .presentationBackground(FlareColors.surface)
    }
    .task {
      await store.observeSession()
    }
    .task(id: store.activeVenueId) {
      await store.observeRuntime()
    }
    .onChange(of: store.activeVenueId) { _, _ in
      portfolioOpened = false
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
        venueStatus: store.activeVenueStatus,
        hasMultipleVenues: store.hasMultipleVenues,
        onOpenVenueSwitcher: { store.showVenueSwitcher = true },
        onExplore: { store.allowBrowsing() },
        onCompleted: {},
        onBack: nil
      )
    }
  }

  /// Markets and Portfolio, one over the other, crossfading as the portal pill switches them. Both
  /// stay alive, so each comes back exactly as it was left. Portfolio is built on first visit.
  private var mainShellView: some View {
    ZStack {
      root(.markets)
      if portfolioOpened || store.selectedTab == .portfolio {
        root(.portfolio)
      }
    }
    .overlay(alignment: .bottomLeading) {
      // Pushed pages bring their own bottom controls, so the dock steps aside for them.
      if store.navigationPath.isEmpty {
        FlarePortalDock(store: store)
          .transition(.opacity.combined(with: .scale(scale: 0.94, anchor: .bottomLeading)))
      }
    }
    .animation(FlareMotion.enter(0.2), value: store.navigationPath.isEmpty)
    .onChange(of: store.selectedTab) { _, tab in
      if tab == .portfolio { portfolioOpened = true }
    }
  }

  private func root(_ tab: FlareTab) -> some View {
    let showing = store.selectedTab == tab
    return FlareTabStack(store: store, tab: tab)
      .opacity(showing ? 1 : 0)
      .allowsHitTesting(showing)
      .accessibilityHidden(!showing)
      .zIndex(showing ? 1 : 0)
  }
}
