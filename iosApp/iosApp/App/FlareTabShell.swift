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
        onOpenVenueFunding: { venueId in store.openFundingSheet(venueId: venueId) },
        onOpenVenueReceive: { venueId in store.openReceiveSheet(venueId: venueId) },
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
          onWithdrawVenue: { venueId in store.openWithdrawSheet(venueId: venueId) },
          onReceiveVenue: { venueId in store.openReceiveSheet(venueId: venueId) },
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
