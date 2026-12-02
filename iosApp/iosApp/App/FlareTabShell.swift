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
          if !(tab == .portfolio && store.isPortfolioInlineSetupActive) {
            Color.clear
              .frame(
                height: FlarePortalDock.reservedHeight(hasRoom: store.shellState.activeRoom != nil)
              )
              .allowsHitTesting(false)
          }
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
        sessionHost: store.sessionHost,
        reselectionCount: store.reselectionCount(for: .markets),
        onMarketClick: { canonicalId in
          store.openCanonicalTrade(canonicalIdOrMarketId: canonicalId)
        },
        onPredictionClick: { store.openPrediction(eventId: $0, marketId: $1) },
        onJoinRoom: { marketId, roomId in
          store.openCanonicalTrade(canonicalIdOrMarketId: marketId, roomId: roomId)
        },
        onOpenSetup: { venueId in store.openSetupForVenue(venueId) },
        onFinishSetup: { venueId, need in store.finishSetup(venueId: venueId, need) },
        onTradePlaced: { store.recordTrade(amountUsd: $0) }
      )
    case .portfolio:
      UnifiedPortfolioView(
        sessionHost: store.sessionHost,
        isInlineSetupActive: Binding(
          get: { store.isPortfolioInlineSetupActive },
          set: { store.isPortfolioInlineSetupActive = $0 }
        ),
        onOpenVenuePortfolio: { venueId, openDeposit in
          store.openVenuePortfolio(venueId: venueId, openDeposit: openDeposit)
        },
        onOpenVenueAccount: { venueId, receive in
          store.openVenueAccount(venueId: venueId, receive: receive)
        },
        onOpenVenueSetup: { venueId in store.openSetupForVenue(venueId) },
        onOpenWalletSetup: { store.openWalletOnlySetup() },
        onOpenPosition: { venueId, marketId in
          store.openPosition(venueId: venueId, market: marketId)
        },
        onOpenTrade: { canonicalId, venueId, marketId in
          store.openCanonicalTrade(
            canonicalIdOrMarketId: canonicalId ?? marketId,
            preferredVenueId: venueId
          )
        }
      )
    }
  }
}

private struct FlareRouteDestination: View {
  let store: FlareAppStore
  let route: FlareRoute

  var body: some View {
    switch route {
    case .trade(let canonicalId, let venueId, let marketAddress, let roomId):
      TradeView(
        sessionHost: store.sessionHost,
        initialVenueId: venueId,
        canonicalId: canonicalId,
        marketAddress: marketAddress,
        roomId: roomId,
        isGuestMode: false,
        onBack: pop,
        onOpenSetup: { targetVenue in store.openSetupForVenue(targetVenue) },
        onOpenActivity: { store.openActivity() },
        onFinishSetup: { targetVenue, need in store.finishSetup(venueId: targetVenue, need) },
        onOrderPlaced: { store.recordTrade(amountUsd: $0) }
      )
    case .predictionDetail(let eventId, let marketId):
      PredictionDetailView(
        runtime: store.runtimeFor(venueId: "jupiter"),
        eventId: eventId,
        marketId: marketId,
        onBack: pop,
        onOpenSetup: { store.openSetupForVenue("jupiter") },
        onFinishSetup: { store.finishSetup(venueId: "jupiter", $0) }
      )
    case .position(let venueId, let market):
      PositionDetailsView(
        runtime: store.runtimeFor(venueId: venueId),
        market: market,
        onBack: pop,
        onFinishSetup: { store.finishSetup(venueId: venueId, $0) }
      )
    case .venuePortfolio(let venueId, let openDeposit):
      VenuePortfolioHostView(
        runtime: store.runtimeFor(venueId: venueId),
        initialOpenDeposit: openDeposit,
        onBack: pop,
        onOpenSetup: { store.openSetupForVenue(venueId) },
        onMarketClick: { marketId in
          store.openCanonicalTrade(canonicalIdOrMarketId: marketId, preferredVenueId: venueId)
        },
        onPositionClick: { marketId in store.openPosition(venueId: venueId, market: marketId) },
        onPredictionClick: { store.openPrediction(eventId: $0, marketId: $1) },
        onFinishSetup: { store.finishSetup(venueId: venueId, $0) }
      )
    case .venueAccount(let venueId, let receive):
      VenueAccountHostView(
        runtime: store.runtimeFor(venueId: venueId),
        initialReceive: receive,
        onBack: pop,
        onOpenSettings: { store.openSettings() },
        onAddWallet: {
          store.openAccountSetup(venueId: venueId, mode: OnboardingContractKt.SETUP)
        },
        onContinueSetup: { profileId in
          store.openAccountSetup(venueId: venueId, mode: "CONTINUE", profileId: profileId)
        },
        onTopUpTradingAccount: { store.openTopUpTradingAccount(venueId: venueId) },
        onFinishSetup: { store.finishSetup(venueId: venueId, $0) }
      )
    case .activity:
      VStack(spacing: 0) {
        BackBar(title: "", onBack: pop)
        UnifiedOrdersView(
          sessionHost: store.sessionHost,
          onOpenTrade: { canonicalId, venueId, marketId in
            store.openCanonicalTrade(
              canonicalIdOrMarketId: canonicalId ?? marketId,
              preferredVenueId: venueId
            )
          }
        )
      }
      .background(FlareColors.canvas)
    case .account:
      VStack(spacing: 0) {
        BackBar(title: "", onBack: pop)
        MultiVenueAccountView(
          sessionHost: store.sessionHost,
          summaries: store.resolvedVenueSummaries,
          onOpenSettings: { store.openSettings() },
          onManageVenue: { venueId in store.openVenueAccount(venueId: venueId, receive: false) },
          onReceiveVenue: { venueId in store.openVenueAccount(venueId: venueId, receive: true) },
          onTopUpTradingAccount: { venueId in store.openTopUpTradingAccount(venueId: venueId) },
          onSetupVenue: { venueId in
            store.openSetupForVenue(venueId)
          }
        )
      }
      .background(FlareColors.canvas)
    case .settings:
      SettingsView(
        sessionHost: store.sessionHost,
        runtime: store.runtimeFor(venueId: store.defaultVenueId),
        onBack: pop
      )
    }
  }

  private func pop() {
    if !store.navigationPath.isEmpty { store.navigationPath.removeLast() }
  }
}

private struct VenuePortfolioHostView: View {
  let runtime: IosFlareRuntime
  let initialOpenDeposit: Bool
  let onBack: () -> Void
  let onOpenSetup: () -> Void
  let onMarketClick: (String) -> Void
  let onPositionClick: (String) -> Void
  let onPredictionClick: (_ eventId: String, _ marketId: String?) -> Void
  let onFinishSetup: (SetupNeed) -> Void

  @State private var openDeposit: Bool

  init(
    runtime: IosFlareRuntime,
    initialOpenDeposit: Bool,
    onBack: @escaping () -> Void,
    onOpenSetup: @escaping () -> Void,
    onMarketClick: @escaping (String) -> Void,
    onPositionClick: @escaping (String) -> Void,
    onPredictionClick: @escaping (_ eventId: String, _ marketId: String?) -> Void,
    onFinishSetup: @escaping (SetupNeed) -> Void
  ) {
    self.runtime = runtime
    self.initialOpenDeposit = initialOpenDeposit
    self.onBack = onBack
    self.onOpenSetup = onOpenSetup
    self.onMarketClick = onMarketClick
    self.onPositionClick = onPositionClick
    self.onPredictionClick = onPredictionClick
    self.onFinishSetup = onFinishSetup
    _openDeposit = State(initialValue: initialOpenDeposit)
  }

  var body: some View {
    VStack(spacing: 0) {
      BackBar(title: runtime.venue.descriptor.displayName, onBack: onBack)
      PortfolioView(
        runtime: runtime,
        reselectionCount: 0,
        openDeposit: $openDeposit,
        onOpenSetup: onOpenSetup,
        onMarketClick: onMarketClick,
        onPositionClick: onPositionClick,
        onPredictionClick: onPredictionClick,
        onFinishSetup: onFinishSetup
      )
    }
    .background(FlareColors.canvas)
  }
}

private struct VenueAccountHostView: View {
  let runtime: IosFlareRuntime
  let initialReceive: Bool
  let onBack: () -> Void
  let onOpenSettings: () -> Void
  let onAddWallet: () -> Void
  let onContinueSetup: (String) -> Void
  let onTopUpTradingAccount: () -> Void
  let onFinishSetup: (SetupNeed) -> Void

  @State private var receiveRequested: Bool

  init(
    runtime: IosFlareRuntime,
    initialReceive: Bool,
    onBack: @escaping () -> Void,
    onOpenSettings: @escaping () -> Void,
    onAddWallet: @escaping () -> Void,
    onContinueSetup: @escaping (String) -> Void,
    onTopUpTradingAccount: @escaping () -> Void,
    onFinishSetup: @escaping (SetupNeed) -> Void
  ) {
    self.runtime = runtime
    self.initialReceive = initialReceive
    self.onBack = onBack
    self.onOpenSettings = onOpenSettings
    self.onAddWallet = onAddWallet
    self.onContinueSetup = onContinueSetup
    self.onTopUpTradingAccount = onTopUpTradingAccount
    self.onFinishSetup = onFinishSetup
    _receiveRequested = State(initialValue: initialReceive)
  }

  var body: some View {
    VStack(spacing: 0) {
      BackBar(title: runtime.venue.descriptor.displayName, onBack: onBack)
      AccountView(
        runtime: runtime,
        receiveRequested: $receiveRequested,
        onOpenSettings: onOpenSettings,
        onAddWallet: onAddWallet,
        onContinueSetup: onContinueSetup,
        onTopUpTradingAccount: onTopUpTradingAccount,
        onFinishSetup: onFinishSetup
      )
    }
    .background(FlareColors.canvas)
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
          Text(
            "\(room.marketSymbol ?? room.marketId ?? "Room") · Live (\(max(1, room.participants.count)))"
          )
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
