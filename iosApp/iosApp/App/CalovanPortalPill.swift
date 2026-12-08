import SharedLogic
import SwiftUI

/// The bottom-left dock: the live room, when there is one, above the single pure Liquid Glass
/// portal pill. Keeps to the left so the bottom right stays clear for Yes, No and trade buttons.
struct CalovanPortalDock: View {
  @Bindable var store: CalovanAppStore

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
          onOpen: {
            store.openCanonicalTrade(
              canonicalIdOrMarketId: room.marketId ?? room.marketSymbol,
              preferredVenueId: room.activeVenueId ?? room.hostVenueId ?? store.activeVenueId,
              roomId: room.roomId
            )
          }
        )
        .calovanGlass(in: Capsule(), interactive: true)
        .transition(.opacity.combined(with: .scale(scale: 0.92, anchor: .bottomLeading)))
      }
      CalovanPortalPill(store: store)
    }
    .padding(.leading, 16)
    .padding(.bottom, Self.bottomInset)
    .animation(CalovanMotion.move, value: store.shellState.activeRoom != nil)
    // The keyboard covers the dock rather than lifting it into the middle of the screen.
    .ignoresSafeArea(.keyboard)
  }
}

/// One glass capsule that switches between Markets and Portfolio and stays put while doing it: on
/// Markets it carries the combined account value across all configured venues, on Portfolio it
/// becomes the way back. Touch and hold for Deposit, Activity and Account.
struct CalovanPortalPill: View {
  @Bindable var store: CalovanAppStore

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
      CalovanHaptics.impact(.light)
      withAnimation(CalovanMotion.enter(0.24)) {
        store.switchRoot(to: onPortfolio ? .markets : .portfolio)
      }
    } label: {
      label
        .font(CalovanTypography.labelLarge)
        .padding(.horizontal, 18)
        .frame(height: CalovanPortalDock.pillHeight)
        .contentShape(Capsule())
    }
    .buttonStyle(.calovanPress)
    .calovanGlass(in: Capsule(), interactive: true)
    .contextMenu {
      Button {
        store.openAccount(deposit: true)
      } label: {
        Label("Deposit", systemImage: "arrow.down.circle")
      }
      Button {
        store.openActivity()
      } label: {
        Label("Activity", systemImage: "clock.arrow.circlepath")
      }
      Button {
        store.openAccount()
      } label: {
        Label("Account", systemImage: "person.crop.circle")
      }
    }
    .animation(CalovanMotion.move, value: face)
    .task(id: "\(store.tradeFlash?.id.uuidString ?? "")|\(onPortfolio)") { await showTradeFlash() }
    .accessibilityLabel(accessibilityLabel)
    .accessibilityHint("Touch and hold for Deposit, Activity and Account.")
    .accessibilityActions {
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
        .foregroundStyle(CalovanColors.textPrimary)
      case .confirmation:
        HStack(spacing: 6) {
          Text("+\(Self.compact(shownFlash?.amountUsd ?? 0))")
            .monospacedDigit()
          Image(systemName: "checkmark")
            .font(.system(size: 13, weight: .bold))
        }
        .foregroundStyle(CalovanColors.positive)
      case .balance:
        HStack(spacing: 8) {
          Image(systemName: "briefcase.fill")
            .font(.system(size: 15, weight: .medium))
            .foregroundStyle(CalovanColors.textSecondary)
          Text(balanceText)
            .monospacedDigit()
            .contentTransition(.numericText())
            .foregroundStyle(CalovanColors.textPrimary)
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

  private func showTradeFlash() async {
    guard !onPortfolio, let flash = store.tradeFlash else {
      shownFlash = nil
      return
    }
    shownFlash = flash
    try? await Task.sleep(for: .seconds(1.8))
    if shownFlash == flash {
      shownFlash = nil
      if store.tradeFlash == flash { store.tradeFlash = nil }
    }
  }

  /// Compact enough for a floating capsule: `$12.4K`, `$482`, `$0`.
  private static func compact(_ value: Double) -> String {
    let absValue = abs(value)
    let sign = value < 0 ? "-" : ""
    switch absValue {
    case 1_000_000...: return "\(sign)$\(String(format: "%.1fM", absValue / 1_000_000))"
    case 1_000...: return "\(sign)$\(String(format: "%.1fK", absValue / 1_000))"
    case 100...: return "\(sign)$\(String(format: "%.0f", absValue))"
    case 0.005...: return "\(sign)$\(String(format: "%.2f", absValue))"
    default: return "$0"
    }
  }
}
