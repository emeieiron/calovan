import SharedLogic
import SwiftUI

/// The bottom-left dock: the live room, when there is one, above the portal pill. It keeps to the
/// left so the bottom right stays clear for Yes, No and trade buttons.
struct FlarePortalDock: View {
  @Bindable var store: FlareAppStore

  static let pillHeight: CGFloat = 48
  private static let roomHeight: CGFloat = 42
  private static let spacing: CGFloat = 10
  private static let bottomInset: CGFloat = 8

  /// How much a root screen leaves free at its bottom so its last rows scroll clear of the dock.
  static func reservedHeight(hasRoom: Bool) -> CGFloat {
    pillHeight + bottomInset + 8 + (hasRoom ? roomHeight + spacing : 0)
  }

  var body: some View {
    VStack(alignment: .leading, spacing: Self.spacing) {
      if let room = store.shellState.activeRoom {
        ActiveRoomPill(
          room: room,
          onToggleMic: store.toggleActiveRoomMic,
          onOpen: { store.openTrade(marketAddress: room.marketId, roomId: room.roomId) }
        )
        .flareGlass(in: Capsule(), interactive: true)
        .transition(.opacity.combined(with: .scale(scale: 0.92, anchor: .bottomLeading)))
      }
      HStack(spacing: 8) {
        FlarePortalPill(store: store)
        if store.hasMultipleVenues {
          FlareVenueGlassPill(store: store)
        }
      }
      .flareGlassGroup(spacing: 8)
    }
    .padding(.leading, 16)
    .padding(.bottom, Self.bottomInset)
    .animation(FlareMotion.move, value: store.shellState.activeRoom != nil)
    // The keyboard covers the dock rather than lifting it into the middle of the screen.
    .ignoresSafeArea(.keyboard)
  }
}

/// Companion Liquid Glass capsule in the portal dock for 1-tap venue switching.
private struct FlareVenueGlassPill: View {
  @Bindable var store: FlareAppStore

  private var dotColor: Color {
    switch store.activeVenueStatus {
    case .ready: FlareColors.positive
    case .awaitingFunds, .needsSetup: FlareColors.warning
    case .notConfigured: FlareColors.textTertiary
    }
  }

  var body: some View {
    Button {
      FlareHaptics.impact(.light)
      store.showVenueSwitcher = true
    } label: {
      HStack(spacing: 6) {
        Circle()
          .fill(dotColor)
          .frame(width: 6, height: 6)
        Text(store.activeVenueName)
          .font(FlareTypography.labelLarge)
          .foregroundStyle(FlareColors.textPrimary)
          .lineLimit(1)
          .id(store.activeVenueId)
          .transition(.blurReplace)
        Image(systemName: "chevron.up.chevron.down")
          .font(.system(size: 10, weight: .semibold))
          .foregroundStyle(FlareColors.textSecondary)
      }
      .padding(.horizontal, 14)
      .frame(height: FlarePortalDock.pillHeight)
      .contentShape(Capsule())
    }
    .buttonStyle(.flarePress)
    .flareGlass(in: Capsule(), interactive: true)
    .animation(FlareMotion.move, value: store.activeVenueId)
    .accessibilityLabel("Venue \(store.activeVenueName)")
    .accessibilityHint("Opens the venue switcher")
  }
}

/// One glass capsule that switches between Markets and Portfolio and stays put while doing it: on
/// Markets it carries the account's value, on Portfolio it becomes the way back. Touch and hold
/// for Deposit, Activity and Account.
struct FlarePortalPill: View {
  @Bindable var store: FlareAppStore

  /// The trade confirmation on show, which stands in for the balance for a moment.
  @State private var shownFlash: TradeFlash? = nil

  private var onPortfolio: Bool { store.selectedTab == .portfolio }

  private enum Face: Hashable {
    case balance
    case back
    case confirmation
  }

  private var face: Face {
    if onPortfolio { return .back }
    return shownFlash == nil ? .balance : .confirmation
  }

  var body: some View {
    Button {
      FlareHaptics.impact(.light)
      withAnimation(FlareMotion.enter(0.24)) {
        store.switchRoot(to: onPortfolio ? .markets : .portfolio)
      }
    } label: {
      label
        .font(FlareTypography.labelLarge)
        .padding(.horizontal, 18)
        .frame(height: FlarePortalDock.pillHeight)
        .contentShape(Capsule())
    }
    .buttonStyle(.flarePress)
    .flareGlass(in: Capsule(), interactive: true)
    .contextMenu {
      if store.hasMultipleVenues {
        Button { store.showVenueSwitcher = true } label: {
          Label("Switch venue", systemImage: "arrow.left.arrow.right.circle")
        }
      }
      Button { store.openAccount(deposit: true) } label: {
        Label("Deposit", systemImage: "arrow.down.circle")
      }
      Button { store.openActivity() } label: {
        Label("Activity", systemImage: "clock.arrow.circlepath")
      }
      Button { store.openAccount() } label: {
        Label("Account", systemImage: "person.crop.circle")
      }
    }
    .animation(FlareMotion.move, value: face)
    .task(id: "\(store.tradeFlash?.id.uuidString ?? "")|\(onPortfolio)") { await showTradeFlash() }
    .accessibilityLabel(accessibilityLabel)
    .accessibilityHint("Touch and hold for Switch venue, Deposit, Activity and Account.")
    .accessibilityActions {
      if store.hasMultipleVenues {
        Button("Switch venue") { store.showVenueSwitcher = true }
      }
      Button("Deposit") { store.openAccount(deposit: true) }
      Button("Activity") { store.openActivity() }
      Button("Account") { store.openAccount() }
    }
  }

  @ViewBuilder
  private var label: some View {
    Group {
      switch face {
      case .back:
        HStack(spacing: 6) {
          Image(systemName: "chevron.left")
            .font(.system(size: 14, weight: .semibold))
          Text("Markets")
        }
        .foregroundStyle(FlareColors.textPrimary)
      case .confirmation:
        HStack(spacing: 6) {
          Text("+\(Self.compact(shownFlash?.amountUsd ?? 0))")
            .monospacedDigit()
          Image(systemName: "checkmark")
            .font(.system(size: 13, weight: .bold))
        }
        .foregroundStyle(FlareColors.positive)
      case .balance:
        HStack(spacing: 8) {
          Image(systemName: "briefcase.fill")
            .font(.system(size: 15, weight: .medium))
            .foregroundStyle(FlareColors.textSecondary)
          Text(balanceText)
            .monospacedDigit()
            .contentTransition(.numericText())
            .foregroundStyle(FlareColors.textPrimary)
        }
      }
    }
    .id(face)
    .transition(.blurReplace)
  }

  private var balanceText: String {
    store.accountValue.map(Self.compact) ?? "Portfolio"
  }

  private var accessibilityLabel: String {
    switch face {
    case .back: "Back to Markets"
    case .confirmation: "Trade placed, \(Self.compact(shownFlash?.amountUsd ?? 0))"
    case .balance: store.accountValue.map { "Portfolio, \(Self.compact($0))" } ?? "Portfolio"
    }
  }

  /// Shows a just-placed trade for a moment on Markets, then hands back to the balance. It waits
  /// for a sheet that placed it to finish leaving, so it isn't missed underneath.
  private func showTradeFlash() async {
    guard let flash = store.tradeFlash, !onPortfolio else { return }
    try? await Task.sleep(for: .milliseconds(400))
    guard !Task.isCancelled else { return }
    shownFlash = flash
    FlareHaptics.notification(.success)
    try? await Task.sleep(for: .seconds(2.2))
    shownFlash = nil
    if store.tradeFlash == flash { store.tradeFlash = nil }
  }

  private static func compact(_ amount: Double) -> String {
    PredictionModelsKt.formatCompactUsd(amount: max(0, amount))
  }
}
