import SharedLogic
import SwiftUI

struct CalovanRootView: View {
  @State private var store = CalovanAppStore()
  @State private var portfolioOpened = false
  @Environment(\.scenePhase) private var scenePhase

  var body: some View {
    ZStack {
      CalovanColors.canvas.ignoresSafeArea()

      switch store.shellState.stage {
      case .ready:
        mainShellView
      case .loading, .locked:
        EmptyView()
      }

      if store.showFirstInstallIntro == true {
        CalovanMotionIntroView {
          store.markIntroSeen()
        }
        .zIndex(50)
      } else if store.showFirstInstallIntro == false || store.shellState.stage == .locked {
        LaunchCurtainView(
          stage: store.shellState.stage,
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
        CalovanPortalDock(store: store)
          .transition(.opacity.combined(with: .scale(scale: 0.94, anchor: .bottomLeading)))
      }
    }
    .animation(
      CalovanMotion.enter(0.2),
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
        onCompleted: { store.dismissAccountSetup() },
        onBack: { store.dismissAccountSetup() }
      )
      .presentationDetents([.large])
      .presentationDragIndicator(.hidden)
      .presentationCornerRadius(28)
      .presentationBackground(CalovanColors.canvas)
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

  private func root(_ tab: CalovanTab) -> some View {
    let showing = store.selectedTab == tab
    return CalovanTabStack(store: store, tab: tab)
      .opacity(showing ? 1 : 0)
      .allowsHitTesting(showing)
      .accessibilityHidden(!showing)
      .zIndex(showing ? 1 : 0)
  }
}
