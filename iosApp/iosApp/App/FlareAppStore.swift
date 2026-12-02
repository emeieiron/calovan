import Foundation
import Observation
import SharedLogic
import SwiftUI

@MainActor
@Observable
final class FlareAppStore {
  let sessionHost: IosFlareSessionHost
  var runtime: IosFlareRuntime
  var defaultVenueId: String
  var venueSummaries: [VenueSummary]
  var shellState: IosShellState
  var selectedTab: FlareTab = .markets
  var paths: [FlareTab: [FlareRoute]] = [:]
  var pendingInvite: RoomInvite? = nil
  var guestRoomInvite: RoomInvite? = nil
  var guestMarketAddress: String? = nil
  var guestVenueId: String? = nil
  /// Combined USD equity across all configured venues for the portal pill; nil until loaded.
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
    self.defaultVenueId = sessionHost.defaultVenueId.value
    self.venueSummaries = sessionHost.venueSummaries.value
    self.shellState = runtime.shellState.value
    self.accountValue =
      sessionHost.combinedAccountValue.value?.doubleValue ?? runtime.accountValue.value?.doubleValue
  }

  var activeVenueId: String {
    runtime.venue.descriptor.id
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

  func venueSummary(for venueId: String) -> VenueSummary? {
    resolvedVenueSummaries.first(where: {
      $0.venueId.caseInsensitiveCompare(venueId) == .orderedSame
    })
  }

  func runtimeFor(venueId: String) -> IosFlareRuntime {
    sessionHost.runtimeFor(venueId: venueId)
  }

  func focusVenue(_ venueId: String) -> IosFlareRuntime {
    let next = sessionHost.focusRuntime(venueId: venueId)
    self.runtime = next
    self.shellState = next.shellState.value
    return next
  }

  func observeSession() async {
    await withTaskGroup(of: Void.self) { group in
      group.addTask { @MainActor in
        for await venueId in self.sessionHost.defaultVenueId {
          guard !Task.isCancelled else { return }
          self.defaultVenueId = venueId
        }
      }
      group.addTask { @MainActor in
        for await summaries in self.sessionHost.venueSummaries {
          guard !Task.isCancelled else { return }
          self.venueSummaries = summaries
        }
      }
      group.addTask { @MainActor in
        for await combined in self.sessionHost.combinedAccountValue {
          guard !Task.isCancelled else { return }
          self.accountValue = combined?.doubleValue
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
    for await state in observedRuntime.shellState {
      guard !Task.isCancelled, self.runtime === observedRuntime else { return }
      self.shellState = state
      if state.stage == .ready, self.guestRoomInvite != nil {
        self.guestRoomInvite = nil
      }
    }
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

  /// Resolves a canonical asset (`perp:BTC`, `spot:SOL/USDC`) or explicit venue market into a
  /// Trade screen route, picking the smartest default venue automatically.
  func openCanonicalTrade(
    canonicalIdOrMarketId: String?,
    preferredVenueId: String? = nil,
    roomId: String? = nil
  ) {
    if let raw = canonicalIdOrMarketId,
      let resolved = sessionHost.resolveTradeTarget(
        canonicalIdOrMarketId: raw,
        preferredVenueId: preferredVenueId
      )
    {
      _ = focusVenue(resolved.venueId)
      navigationPath.append(
        .trade(
          canonicalId: resolved.canonicalId,
          venueId: resolved.venueId,
          marketAddress: resolved.marketId,
          roomId: roomId
        )
      )
      return
    }
    let fallbackVenue = preferredVenueId ?? defaultVenueId
    _ = focusVenue(fallbackVenue)
    navigationPath.append(
      .trade(
        canonicalId: nil,
        venueId: fallbackVenue,
        marketAddress: canonicalIdOrMarketId,
        roomId: roomId
      )
    )
  }

  func openPrediction(eventId: String, marketId: String? = nil) {
    navigationPath.append(.predictionDetail(eventId: eventId, marketId: marketId))
  }

  func openPosition(venueId: String, market: String) {
    _ = focusVenue(venueId)
    navigationPath.append(.position(venueId: venueId, market: market))
  }

  func openVenuePortfolio(venueId: String, openDeposit: Bool = false) {
    _ = focusVenue(venueId)
    navigationPath.append(.venuePortfolio(venueId: venueId, openDeposit: openDeposit))
  }

  func openVenueAccount(venueId: String, receive: Bool = false) {
    _ = focusVenue(venueId)
    navigationPath.append(.venueAccount(venueId: venueId, receive: receive))
  }

  func openSettings() {
    navigationPath.append(.settings)
  }

  func openActivity() {
    navigationPath.append(.activity)
  }

  /// Opens the multi-venue Account hub (or directly triggers Receive on the default configured venue).
  func openAccount(deposit: Bool = false) {
    if deposit {
      let target =
        resolvedVenueSummaries.first(where: { $0.venueId == defaultVenueId && $0.hasWallet })?
        .venueId
        ?? resolvedVenueSummaries.first(where: { $0.hasWallet })?.venueId
      if let target {
        openVenueAccount(venueId: target, receive: true)
        return
      }
    }
    navigationPath.append(.account)
  }

  /// Opens Decibel's (or the target venue's) Main Wallet -> Trading Account funding sheet directly.
  func openTopUpTradingAccount(venueId: String = "decibel") {
    openVenuePortfolio(venueId: venueId, openDeposit: true)
  }

  func recordTrade(amountUsd: Double) {
    tradeFlash = TradeFlash(amountUsd: amountUsd)
  }

  func openAccountSetup(venueId: String? = nil, mode: String, profileId: String? = nil) {
    let targetVenue = venueId ?? defaultVenueId
    _ = focusVenue(targetVenue)
    navigationPath.append(.accountSetup(venueId: targetVenue, mode: mode, profileId: profileId))
  }

  func openSetupForVenue(_ venueId: String? = nil) {
    let targetVenue = venueId ?? defaultVenueId
    let summary = venueSummary(for: targetVenue)
    if summary?.hasWallet != true {
      openAccountSetup(venueId: targetVenue, mode: OnboardingContractKt.SETUP)
    } else {
      openVenueAccount(venueId: targetVenue, receive: false)
    }
  }

  func finishSetup(venueId: String? = nil, _ need: SetupNeed) {
    let targetVenue = venueId ?? activeVenueId
    let targetRuntime = runtimeFor(venueId: targetVenue)
    switch need {
    case .funds:
      openVenueAccount(venueId: targetVenue, receive: true)
    case .trading:
      if let profileId = targetRuntime.shellState.value.activeProfileId {
        openAccountSetup(venueId: targetVenue, mode: "CONTINUE", profileId: profileId)
      } else {
        openVenueAccount(venueId: targetVenue, receive: false)
      }
    }
  }

  private func handleIncomingInvite(_ invite: RoomInvite) async {
    let targetVenue =
      (try? await sessionHost.resolveInviteVenueId(invite: invite)) ?? defaultVenueId
    let rt = focusVenue(targetVenue)
    if shellState.stage == .onboarding {
      guestRoomInvite = invite
      guestVenueId = targetVenue
      guestMarketAddress = invite.marketId
      IosRoomInviteBridge.shared.consumePendingInvite()
      let resolved = try? await rt.resolveRoomInviteMarketId(invite: invite)
      if let resolved {
        guestMarketAddress = resolved
      }
    } else if shellState.stage == .ready {
      let resolved = try? await rt.resolveRoomInviteMarketId(invite: invite)
      openCanonicalTrade(
        canonicalIdOrMarketId: resolved,
        preferredVenueId: targetVenue,
        roomId: invite.roomId
      )
      IosRoomInviteBridge.shared.consumePendingInvite()
    }
  }
}

struct TradeFlash: Equatable {
  let id = UUID()
  let amountUsd: Double
}
