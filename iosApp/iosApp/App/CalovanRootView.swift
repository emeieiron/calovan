import SharedLogic
import SwiftUI

struct CalovanRootView: View {
  @State private var store = CalovanAppStore()
  @State private var portfolioOpened = false
  /// How far Portfolio has been dragged off to the right by the edge swipe back to Markets.
  @State private var backSwipe: CGFloat = 0
  @State private var shellWidth: CGFloat = 402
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
    .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { shellWidth = $0 }
    .gesture(
      ScreenEdgeBackGesture(
        isEnabled: canSwipeBack,
        onChanged: { backSwipe = min($0, shellWidth) },
        onEnded: finishBackSwipe
      )
    )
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
    let progress = min(1, backSwipe / max(1, shellWidth))
    // Markets waits underneath while Portfolio is dragged away, a little behind and dimmed.
    let revealed = tab == .markets && store.selectedTab == .portfolio && backSwipe > 0
    let sliding = tab == .portfolio && showing && backSwipe > 0
    return CalovanTabStack(store: store, tab: tab)
      .background(CalovanColors.canvas.ignoresSafeArea())
      .overlay {
        if revealed {
          Color.black.opacity(0.4 * (1 - progress))
            .ignoresSafeArea()
            .allowsHitTesting(false)
        }
      }
      .overlay(alignment: .leading) {
        if sliding {
          LinearGradient(
            colors: [.clear, .black.opacity(0.35 * (1 - progress))],
            startPoint: .leading,
            endPoint: .trailing
          )
          .frame(width: 14)
          .offset(x: -14)
          .ignoresSafeArea()
          .allowsHitTesting(false)
        }
      }
      .offset(x: revealed ? -shellWidth * 0.3 * (1 - progress) : 0)
      .offset(x: tab == .portfolio && showing ? backSwipe : 0)
      .opacity(showing || revealed ? 1 : 0)
      .allowsHitTesting(showing && backSwipe == 0)
      .accessibilityHidden(!showing)
      .zIndex(showing ? 1 : 0)
  }

  /// The edge swipe only leads back from Portfolio's own first screen.
  private var canSwipeBack: Bool {
    store.selectedTab == .portfolio && store.navigationPath.isEmpty
      && !store.isPortfolioInlineSetupActive
  }

  /// Carries on to Markets when the swipe went far or fast enough, otherwise settles back.
  private func finishBackSwipe(distance: CGFloat, velocity: CGFloat) {
    let projected = distance + velocity * 0.2
    let settle = Animation.interpolatingSpring(duration: 0.32, bounce: 0)
    guard distance > 0, projected > shellWidth * 0.5 else {
      withAnimation(settle) { backSwipe = 0 }
      return
    }
    withAnimation(settle) {
      backSwipe = shellWidth
    } completion: {
      store.switchRoot(to: .markets)
      backSwipe = 0
    }
  }
}
