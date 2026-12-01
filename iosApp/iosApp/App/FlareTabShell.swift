import SharedLogic
import SwiftUI

/// One tab's navigation stack. Pages pushed onto it hide the tab bar, since they bring their own
/// bottom controls.
struct FlareTabStack: View {
  @Bindable var store: FlareAppStore
  let tab: FlareTab

  var body: some View {
    NavigationStack(path: pathBinding) {
      FlareTabRoot(store: store, tab: tab)
        .safeAreaInset(edge: .bottom, spacing: 0) {
          if !ActiveRoomAccessory.isNative, let room = store.shellState.activeRoom {
            ActiveRoomPill(
              room: room,
              onToggleMic: store.toggleActiveRoomMic,
              onOpen: { store.openTrade(marketAddress: room.marketId, roomId: room.roomId) }
            )
            .flareGlass(in: Capsule(), interactive: true)
            .padding(.bottom, 10)
          }
        }
        .toolbar(.hidden, for: .navigationBar)
        .navigationDestination(for: FlareRoute.self) { route in
          FlareRouteDestination(store: store, route: route)
            .toolbar(.hidden, for: .navigationBar)
            .toolbar(.hidden, for: .tabBar)
        }
    }
    // The tab bar takes the TabView's tint; content keeps the app's own.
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
        onOpenSetup: { store.openAccountSetup(mode: "CREATE") },
        onFinishSetup: store.finishSetup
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
        onOpenSetup: { store.openAccountSetup(mode: "CREATE") },
        onOpenActivity: { store.selectTab(.activity) },
        onFinishSetup: store.finishSetup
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

/// The live room rides in the tab bar's accessory on iOS 26.1 and later, like a mini player.
struct ActiveRoomAccessory: ViewModifier {
  let room: TradeRoomState?
  let onToggleMic: () -> Void
  let onOpen: (TradeRoomState) -> Void

  static var isNative: Bool {
    if #available(iOS 26.1, *) { true } else { false }
  }

  func body(content: Content) -> some View {
    if #available(iOS 26.1, *) {
      content.tabViewBottomAccessory(isEnabled: room != nil) {
        if let room {
          ActiveRoomPill(room: room, onToggleMic: onToggleMic, onOpen: { onOpen(room) })
        }
      }
    } else {
      content
    }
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
