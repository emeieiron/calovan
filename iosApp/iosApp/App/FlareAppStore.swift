import Foundation
import Observation
import SharedLogic
import SwiftUI

@MainActor
@Observable
final class FlareAppStore {
  let runtime: IosFlareRuntime
  var shellState: IosShellState
  var selectedTab: FlareTab = .markets
  var paths: [FlareTab: [FlareRoute]] = [:]
  var pendingInvite: RoomInvite? = nil
  var guestRoomInvite: RoomInvite? = nil
  var guestMarketAddress: String? = nil
  var receiveRequested: Bool = false
  /// The account's total value for the portal pill; nil until the account has loaded.
  var accountValue: Double? = nil
  /// A trade just placed, which the portal pill shows briefly before the balance returns.
  var tradeFlash: TradeFlash? = nil

  private var reselectionSubject: [FlareTab: Int] = [:]

  init() {
    let infoPlist = (Bundle.main.infoDictionary ?? [:]).reduce(into: [String: String]()) {
      keys, entry in
      if entry.key.hasPrefix("Flare"), let value = entry.value as? String {
        keys[entry.key] = value
      }
    }
    let runtime = IosVenueSessionKt.createIosFlareRuntime(infoPlist: infoPlist)
    self.runtime = runtime
    self.shellState = runtime.shellState.value
  }

  func observeRuntime() async {
    await withTaskGroup(of: Void.self) { group in
      group.addTask { @MainActor in
        for await state in self.runtime.shellState {
          guard !Task.isCancelled else { return }
          self.shellState = state
          if state.stage == .ready, self.guestRoomInvite != nil {
            self.guestRoomInvite = nil
          }
        }
      }
      group.addTask { @MainActor in
        for await value in self.runtime.accountValue {
          guard !Task.isCancelled else { return }
          self.accountValue = value?.doubleValue
        }
      }
      group.addTask { @MainActor in
        for await invite in IosRoomInviteBridge.shared.pendingInvite {
          guard !Task.isCancelled else { return }
          self.pendingInvite = invite
          if let invite {
            await self.handleIncomingInvite(invite)
          }
        }
      }
    }
  }

  func setForeground(_ active: Bool) {
    runtime.setForeground(active: active)
  }

  func retryUnlock() {
    runtime.retryUnlock()
  }

  func toggleActiveRoomMic() {
    runtime.toggleActiveRoomMic()
  }

  /// Markets and Portfolio each keep their own stack; the one showing is the one pushed to.
  var navigationPath: [FlareRoute] {
    get { paths[selectedTab] ?? [] }
    set { paths[selectedTab] = newValue }
  }

  /// The portal pill's switch. Neither side is torn down, so each returns as it was left.
  func switchRoot(to tab: FlareTab) {
    guard tab != selectedTab else { return }
    selectedTab = tab
  }

  func reselectionCount(for tab: FlareTab) -> Int {
    reselectionSubject[tab, default: 0]
  }

  func openTrade(marketAddress: String? = nil, roomId: String? = nil) {
    navigationPath.append(.trade(marketAddress: marketAddress, roomId: roomId))
  }

  func openPrediction(eventId: String, marketId: String? = nil) {
    navigationPath.append(.predictionDetail(eventId: eventId, marketId: marketId))
  }

  func openPosition(market: String) {
    navigationPath.append(.position(market: market))
  }

  func openSettings() {
    navigationPath.append(.settings)
  }

  func openActivity() {
    navigationPath.append(.activity)
  }

  /// Opens Account; with `deposit`, its deposit address comes up straight away.
  func openAccount(deposit: Bool = false) {
    if deposit { receiveRequested = true }
    navigationPath.append(.account)
  }

  func recordTrade(amountUsd: Double) {
    tradeFlash = TradeFlash(amountUsd: amountUsd)
  }

  func openAccountSetup(mode: String, profileId: String? = nil) {
    navigationPath.append(.accountSetup(mode: mode, profileId: profileId))
  }

  func finishSetup(_ need: SetupNeed) {
    switch need {
    case .funds:
      openAccount(deposit: true)
    case .trading:
      if let profileId = shellState.activeProfileId {
        openAccountSetup(mode: "CONTINUE", profileId: profileId)
      } else {
        openAccount()
      }
    }
  }

  private func handleIncomingInvite(_ invite: RoomInvite) async {
    if shellState.stage == .onboarding {
      guestRoomInvite = invite
      guestMarketAddress = invite.marketId
      IosRoomInviteBridge.shared.consumePendingInvite()
      let resolved = try? await runtime.resolveRoomInviteMarketId(invite: invite)
      if let resolved {
        guestMarketAddress = resolved
      }
    } else if shellState.stage == .ready {
      let resolved = try? await runtime.resolveRoomInviteMarketId(invite: invite)
      openTrade(marketAddress: resolved, roomId: invite.roomId)
      IosRoomInviteBridge.shared.consumePendingInvite()
    }
  }
}

struct TradeFlash: Equatable {
  let id = UUID()
  let amountUsd: Double
}
