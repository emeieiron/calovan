import Foundation
import Observation
import SharedLogic
import SwiftUI

@MainActor
@Observable
final class FlareAppStore {
  let sessionHost: IosFlareSessionHost
  var runtime: IosFlareRuntime
  var activeVenueId: String
  var venueSummaries: [VenueSummary]
  var shellState: IosShellState
  var selectedTab: FlareTab = .markets
  var paths: [FlareTab: [FlareRoute]] = [:]
  var pendingInvite: RoomInvite? = nil
  var guestRoomInvite: RoomInvite? = nil
  var guestMarketAddress: String? = nil
  var receiveRequested: Bool = false
  var openPortfolioDeposit: Bool = false
  var showVenueSwitcher: Bool = false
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
    let sessionHost = IosFlareSessionHostKt.createIosFlareSessionHost(infoPlist: infoPlist)
    let runtime = sessionHost.currentRuntime()
    self.sessionHost = sessionHost
    self.runtime = runtime
    self.activeVenueId = sessionHost.activeVenueId.value
    self.venueSummaries = sessionHost.venueSummaries.value
    self.shellState = runtime.shellState.value
    self.accountValue = runtime.accountValue.value?.doubleValue
  }

  var hasMultipleVenues: Bool {
    sessionHost.venueDescriptors.count > 1
  }

  var resolvedVenueSummaries: [VenueSummary] {
    if !venueSummaries.isEmpty {
      return venueSummaries
    }
    return sessionHost.venueDescriptors.map { descriptor in
      VenueSummary(
        descriptor: descriptor,
        setupStatus: .notConfigured,
        hasWallet: false,
        hasOwnerWallet: false,
        accountValueUsd: nil,
        ownerAddress: nil,
        selectedSubaccount: nil
      )
    }
  }

  var activeVenueName: String {
    runtime.venue.descriptor.displayName
  }

  var activeVenueStatus: VenueSetupStatus {
    resolvedVenueSummaries.first(where: { $0.venueId == activeVenueId })?.setupStatus
      ?? .notConfigured
  }

  func observeSession() async {
    await withTaskGroup(of: Void.self) { group in
      group.addTask { @MainActor in
        for await venueId in self.sessionHost.activeVenueId {
          guard !Task.isCancelled else { return }
          if venueId != self.activeVenueId || self.runtime !== self.sessionHost.currentRuntime() {
            self.adoptCurrentRuntime(venueId: venueId)
          }
        }
      }
      group.addTask { @MainActor in
        for await summaries in self.sessionHost.venueSummaries {
          guard !Task.isCancelled else { return }
          self.venueSummaries = summaries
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

  func observeRuntime() async {
    let observedRuntime = self.runtime
    await withTaskGroup(of: Void.self) { group in
      group.addTask { @MainActor in
        for await state in observedRuntime.shellState {
          guard !Task.isCancelled, self.runtime === observedRuntime else { return }
          self.shellState = state
          if state.stage == .ready, self.guestRoomInvite != nil {
            self.guestRoomInvite = nil
          }
        }
      }
      group.addTask { @MainActor in
        for await value in observedRuntime.accountValue {
          guard !Task.isCancelled, self.runtime === observedRuntime else { return }
          self.accountValue = value?.doubleValue
        }
      }
    }
  }

  func switchVenue(to venueId: String) {
    guard venueId != activeVenueId else { return }
    let next = sessionHost.switchVenue(venueId: venueId)
    adoptRuntime(next, venueId: next.venue.descriptor.id)
  }

  func allowBrowsing() {
    sessionHost.allowBrowsing()
  }

  func setForeground(_ active: Bool) {
    sessionHost.setForeground(active: active)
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

  /// Switches to Portfolio and opens the in-app Main Wallet -> Trading Account transfer sheet.
  func openTopUpTradingAccount() {
    paths = [:]
    selectedTab = .portfolio
    openPortfolioDeposit = true
  }

  func recordTrade(amountUsd: Double) {
    tradeFlash = TradeFlash(amountUsd: amountUsd)
  }

  func openAccountSetup(mode: String, profileId: String? = nil) {
    navigationPath.append(.accountSetup(mode: mode, profileId: profileId))
  }

  func openSetupForVenue() {
    if shellState.activeProfileId == nil {
      openAccountSetup(mode: OnboardingContractKt.SETUP)
    } else {
      openAccount()
    }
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

  private func adoptCurrentRuntime(venueId: String) {
    let next = sessionHost.currentRuntime()
    adoptRuntime(next, venueId: venueId)
  }

  private func adoptRuntime(_ next: IosFlareRuntime, venueId: String) {
    self.runtime = next
    self.activeVenueId = venueId
    self.shellState = next.shellState.value
    self.accountValue = next.accountValue.value?.doubleValue
    self.selectedTab = .markets
    self.paths = [:]
    self.receiveRequested = false
    self.openPortfolioDeposit = false
    self.guestRoomInvite = nil
    self.guestMarketAddress = nil
    self.tradeFlash = nil
  }

  private func handleIncomingInvite(_ invite: RoomInvite) async {
    if let targetVenue = try? await sessionHost.resolveInviteVenueId(invite: invite),
      targetVenue != activeVenueId
    {
      switchVenue(to: targetVenue)
    }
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
