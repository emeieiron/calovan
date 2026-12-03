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
      case .ready:
        mainShellView
      case .loading, .locked:
        EmptyView()
      }

      if store.showFirstInstallIntro == true {
        FlareMotionIntroView {
          store.markIntroSeen()
        }
        .zIndex(50)
      } else if store.showFirstInstallIntro == false || store.shellState.stage == .locked {
        LaunchCurtainView(
          stage: store.shellState.stage,
          finishedSetup: store.shellState.finishedSetup,
          locked: store.shellState.unlockError != nil,
          skipInitialCurtain: store.introPlayedThisSession,
          onUnlock: store.retryUnlock
        )
      }
    }
    .preferredColorScheme(.dark)
    .task {
      await store.observeSession()
    }
    .task(id: store.activeVenueId) {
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
      let guestVenue = store.guestVenueId ?? store.defaultVenueId
      TradeView(
        sessionHost: store.sessionHost,
        initialVenueId: guestVenue,
        canonicalId: nil,
        marketAddress: store.guestMarketAddress,
        roomId: invite.roomId,
        isGuestMode: true,
        onBack: {
          store.runtimeFor(venueId: guestVenue).activeRoomController.leaveRoom()
          store.guestRoomInvite = nil
        },
        onOpenSetup: { _ in
          store.runtimeFor(venueId: guestVenue).activeRoomController.leaveRoom()
          store.guestRoomInvite = nil
        },
        onOpenActivity: nil,
        onFinishSetup: { venueId, need in store.finishSetup(venueId: venueId, need) }
      )
    } else {
      OnboardingRouteView(
        runtime: store.runtime,
        initialMode: store.shellState.resumedSetupProfileId != nil
          ? OnboardingContractKt.RESUME : nil,
        profileId: store.shellState.resumedSetupProfileId,
        venueStatus: store.venueSummary(for: store.defaultVenueId)?.setupStatus ?? .notConfigured,
        hasMultipleVenues: false,
        onOpenVenueSwitcher: nil,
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
      // Pushed pages and Portfolio's inline setup steps bring their own bottom controls, so the
      // portal dock steps aside cleanly for them.
      let showPortalDock =
        store.navigationPath.isEmpty
        && !(store.selectedTab == .portfolio && store.isPortfolioInlineSetupActive)
      if showPortalDock {
        FlarePortalDock(store: store)
          .transition(.opacity.combined(with: .scale(scale: 0.94, anchor: .bottomLeading)))
      }
    }
    .animation(
      FlareMotion.enter(0.2),
      value: store.navigationPath.isEmpty
        && !(store.selectedTab == .portfolio && store.isPortfolioInlineSetupActive)
    )
    .onChange(of: store.selectedTab) { _, tab in
      if tab == .portfolio { portfolioOpened = true }
    }
    .sheet(item: $store.presentedAccountSetup) { request in
      OnboardingRouteView(
        runtime: store.runtimeFor(venueId: request.venueId),
        initialMode: request.mode,
        profileId: request.profileId,
        venueStatus: store.venueSummary(for: request.venueId)?.setupStatus ?? .notConfigured,
        onCompleted: { store.dismissAccountSetup() },
        onBack: { store.dismissAccountSetup() }
      )
      .presentationDetents([.large])
      .presentationDragIndicator(.hidden)
      .presentationCornerRadius(28)
      .presentationBackground(FlareColors.canvas)
    }
    .sheet(item: $store.presentedVenueSheet) { sheet in
      VenueSheetHostView(
        runtime: store.runtimeFor(venueId: sheet.venueId),
        summary: store.venueSummary(for: sheet.venueId),
        kind: sheet.kind,
        onDismiss: { store.dismissVenueSheet() }
      )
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
