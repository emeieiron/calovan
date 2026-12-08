import Foundation
import Observation
import SharedLogic
import SwiftUI

@MainActor
@Observable
final class CalovanAppStore {
  let sessionHost: IosCalovanSessionHost
  var runtime: IosCalovanRuntime
  var defaultVenueId: String
  var venueSummaries: [VenueSummary]
  var shellState: IosShellState
  /// `nil` while DataStore hydrates, `true` on clean first install, `false` once intro has played.
  var showFirstInstallIntro: Bool? = nil
  /// Set once the first-install motion intro has taken over this launch so `LaunchCurtainView`
  /// never replays its splash fade-in on top of the already-revealed Markets screen.
  var introPlayedThisSession: Bool = false
  var selectedTab: CalovanTab = .markets
  var paths: [CalovanTab: [CalovanRoute]] = [:]
  /// Active full-height security modal for wallet creation, import, or venue activation.
  var presentedAccountSetup: AccountSetupPresentation? = nil
  /// Active modal sheet for venue-scoped Receive, Funding (deposit/swap), or Withdraw.
  var presentedVenueSheet: VenueSheetPresentation? = nil
  /// True while Portfolio is driving an inline wallet setup/backup/activation step, so the
  /// floating portal dock steps aside cleanly without overlapping primary buttons or secrets.
  var isPortfolioInlineSetupActive: Bool = false
  var pendingInvite: RoomInvite? = nil
  /// Combined USD equity across all configured venues for the portal pill; nil until loaded.
  var accountValue: Double? = nil
  /// A trade just placed, which the portal pill shows briefly before the balance returns.
  var tradeFlash: TradeFlash? = nil

  private var reselectionSubject: [CalovanTab: Int] = [:]
  /// Follows quotes into the Live Activity; it runs only while a room is active.
  @ObservationIgnored private var roomQuotes: Task<Void, Never>?

  init() {
    let infoPlist = (Bundle.main.infoDictionary ?? [:]).reduce(into: [String: String]()) {
      keys, entry in
      if entry.key.hasPrefix("Flare"), let value = entry.value as? String {
        keys[entry.key] = value
      }
    }
    let sessionHost = IosCalovanSessionHostKt.createIosCalovanSessionHost(infoPlist: infoPlist)
    let runtime = sessionHost.currentRuntime()
    self.sessionHost = sessionHost
    self.runtime = runtime
    self.defaultVenueId = sessionHost.defaultVenueId.value
    self.venueSummaries = sessionHost.venueSummaries.value
    self.shellState = runtime.shellState.value
    let initialIntro = sessionHost.showFirstInstallIntro.value?.boolValue
    self.showFirstInstallIntro = initialIntro
    self.introPlayedThisSession = initialIntro == true
    self.accountValue =
      sessionHost.combinedAccountValue.value?.doubleValue ?? runtime.accountValue.value?.doubleValue

    CalovanRoomLiveActivityActionBridge.shared.onToggleMic = { [weak self] in
      self?.toggleActiveRoomMic()
    }
    CalovanRoomLiveActivityActionBridge.shared.onLeaveRoom = { [weak self] in
      self?.leaveActiveRoom()
    }
    CalovanRoomLiveActivityManager.shared.reconcileOrphanedActivities(
      activeRoomId: runtime.shellState.value.activeRoom?.roomId
    )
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
        selectedSubaccount: nil,
        ownerBackupConfirmed: true,
        tradingAccountOpened: false,
        activeProfileId: nil,
        createdInApp: false,
        ownerIsRecoveryPhrase: nil
      )
    }
  }

  func venueSummary(for venueId: String) -> VenueSummary? {
    resolvedVenueSummaries.first(where: {
      $0.venueId.caseInsensitiveCompare(venueId) == .orderedSame
    })
  }

  func runtimeFor(venueId: String) -> IosCalovanRuntime {
    sessionHost.runtimeFor(venueId: venueId)
  }

  func focusVenue(_ venueId: String) -> IosCalovanRuntime {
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
        for await showIntro in self.sessionHost.showFirstInstallIntro {
          guard !Task.isCancelled else { return }
          let value = showIntro?.boolValue
          if value == true {
            self.introPlayedThisSession = true
          }
          self.showFirstInstallIntro = value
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
      self.followRoomQuotes()
      // Without a room the Live Activity only needs ending, which takes no quotes.
      let quotes =
        state.activeRoom != nil ? self.sessionHost.unifiedMarketsViewModel.uiState.value.quotes : []
      self.syncLiveActivity(quotes: quotes)
    }
  }

  private func followRoomQuotes() {
    guard shellState.activeRoom != nil else {
      roomQuotes?.cancel()
      roomQuotes = nil
      return
    }
    guard roomQuotes == nil else { return }
    let markets = sessionHost.unifiedMarketsViewModel
    roomQuotes = Task { @MainActor [weak self] in
      for await marketsState in markets.uiState {
        guard let self, !Task.isCancelled else { return }
        if self.shellState.activeRoom != nil {
          self.syncLiveActivity(quotes: marketsState.quotes)
        }
      }
    }
  }

  func markIntroSeen() {
    introPlayedThisSession = true
    showFirstInstallIntro = false
    sessionHost.markIntroSeen()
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

  func leaveActiveRoom() {
    runtime.activeRoomController.leaveRoom()
    CalovanRoomLiveActivityManager.shared.endAll()
  }

  private func syncLiveActivity(quotes: [MarketQuote]) {
    let room = shellState.activeRoom
    let quote: MarketQuote? = room.flatMap { active in
      RoomMarketQuotesKt.resolveRoomMarketQuote(
        quotes: quotes,
        marketId: active.marketId,
        marketSymbol: active.marketSymbol
      )
    }
    let resolvedVenueId = room?.activeVenueId ?? activeVenueId
    let resolvedVenueName =
      sessionHost.venueDescriptors.first(where: {
        $0.id.caseInsensitiveCompare(resolvedVenueId) == .orderedSame
      })?.displayName ?? runtime.venue.descriptor.displayName
    CalovanRoomLiveActivityManager.shared.sync(
      room: room,
      venueId: resolvedVenueId,
      venueName: resolvedVenueName,
      quote: quote
    )
  }

  /// Markets and Portfolio each keep their own stack; the one showing is the one pushed to.
  var navigationPath: [CalovanRoute] {
    get { paths[selectedTab] ?? [] }
    set { paths[selectedTab] = newValue }
  }

  /// The portal pill's switch. Neither side is torn down, so each returns as it was left.
  func switchRoot(to tab: CalovanTab) {
    guard tab != selectedTab else { return }
    selectedTab = tab
  }

  func reselectionCount(for tab: CalovanTab) -> Int {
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
    let validatedPreferred = preferredVenueId.flatMap { id in
      sessionHost.venueDescriptors.first(where: {
        $0.id.caseInsensitiveCompare(id) == .orderedSame
      })?.id
    }
    let fallbackVenue = validatedPreferred ?? defaultVenueId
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

  func openReceiveSheet(venueId: String) {
    _ = focusVenue(venueId)
    presentedVenueSheet = VenueSheetPresentation(venueId: venueId, kind: .receive)
  }

  func openFundingSheet(venueId: String) {
    _ = focusVenue(venueId)
    presentedVenueSheet = VenueSheetPresentation(venueId: venueId, kind: .funding)
  }

  func openWithdrawSheet(venueId: String) {
    _ = focusVenue(venueId)
    presentedVenueSheet = VenueSheetPresentation(venueId: venueId, kind: .withdraw)
  }

  func dismissVenueSheet() {
    presentedVenueSheet = nil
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
        openReceiveSheet(venueId: target)
        return
      }
    }
    navigationPath.append(.account)
  }

  /// Opens Decibel's (or the target venue's) Main Wallet -> Trading Account funding sheet directly.
  func openTopUpTradingAccount(venueId: String = "decibel") {
    openFundingSheet(venueId: venueId)
  }

  func recordTrade(amountUsd: Double) {
    tradeFlash = TradeFlash(amountUsd: amountUsd)
  }

  func openAccountSetup(venueId: String? = nil, mode: String, profileId: String? = nil) {
    let targetVenue = venueId ?? defaultVenueId
    _ = focusVenue(targetVenue)
    presentedAccountSetup = AccountSetupPresentation(
      venueId: targetVenue,
      mode: mode,
      profileId: profileId
    )
  }

  func dismissAccountSetup() {
    presentedAccountSetup = nil
  }

  /// Intelligent context-aware setup router:
  /// - No wallet yet on device (or on `venueId`): launches multichain wallet setup on `targetVenue`,
  ///   automatically deriving Aptos, HyperCore, and Solana keys from 1 phrase and continuing ONLY
  ///   into what `targetVenue` needs (Decibel trading account, Hyperliquid activation, or instant
  ///   return on Jupiter/Predictions).
  /// - Multichain wallet ALREADY exists on `targetVenue` (`NEEDS_SETUP`): skips wallet creation
  ///   and jumps straight to `targetVenue`'s activation step (e.g. Decibel "Open trading account").
  /// - Waiting for funds (`AWAITING_FUNDS`): opens Receive directly for `targetVenue`.
  func openSetupForVenue(_ venueId: String? = nil) {
    // If a locally created wallet still has an unverified backup, resume it instead of creating a
    // second wallet profile.
    let hasConfirmedWallet = resolvedVenueSummaries.contains { $0.hasWallet && !$0.backupPending }
    if !hasConfirmedWallet,
      let pending = resolvedVenueSummaries.first(where: { $0.backupPending }),
      let pendingProfileId = pending.activeProfileId
    {
      openAccountSetup(
        venueId: pending.venueId,
        mode: OnboardingContractKt.CONTINUE,
        profileId: pendingProfileId
      )
      return
    }
    let targetVenue = venueId ?? defaultVenueId
    let summary = venueSummary(for: targetVenue)
    let targetRuntime = runtimeFor(venueId: targetVenue)
    switch summary?.setupStatus {
    case .notConfigured, nil:
      openAccountSetup(venueId: targetVenue, mode: OnboardingContractKt.SETUP)
    case .needsSetup:
      if let profileId = summary?.activeProfileId ?? targetRuntime.shellState.value.activeProfileId
      {
        openAccountSetup(
          venueId: targetVenue,
          mode: OnboardingContractKt.CONTINUE,
          profileId: profileId
        )
      } else {
        openAccountSetup(venueId: targetVenue, mode: OnboardingContractKt.SETUP)
      }
    case .awaitingFunds:
      openReceiveSheet(venueId: targetVenue)
    case .ready:
      if summary?.descriptor.capabilities.inAppDeposit == true {
        openFundingSheet(venueId: targetVenue)
      } else {
        openReceiveSheet(venueId: targetVenue)
      }
    }
  }

  /// Venue-neutral universal multichain wallet setup (e.g. from Portfolio "Set up wallet") that
  /// derives Aptos, HyperCore, and Solana keys from one recovery phrase without forcing Decibel's
  /// on-chain account opening until the user places an order on Decibel.
  func openWalletOnlySetup() {
    openAccountSetup(venueId: "jupiter", mode: OnboardingContractKt.WALLET_ONLY)
  }

  func finishSetup(venueId: String? = nil, _ need: SetupNeed) {
    let targetVenue = venueId ?? activeVenueId
    let summary = venueSummary(for: targetVenue)
    if summary?.hasWallet != true {
      openSetupForVenue(targetVenue)
      return
    }
    let targetRuntime = runtimeFor(venueId: targetVenue)
    switch need {
    case .funds:
      openReceiveSheet(venueId: targetVenue)
    case .trading:
      if let profileId = targetRuntime.shellState.value.activeProfileId {
        openAccountSetup(
          venueId: targetVenue,
          mode: OnboardingContractKt.CONTINUE,
          profileId: profileId
        )
      } else {
        openSetupForVenue(targetVenue)
      }
    }
  }

  private func handleIncomingInvite(_ invite: RoomInvite) async {
    if shellState.stage == .ready {
      // Returning via Live Activity deep link while already in this room avoids stacking a duplicate Trade route.
      if let active = shellState.activeRoom,
        active.roomId.caseInsensitiveCompare(invite.roomId) == .orderedSame
      {
        let alreadyOnActiveRoomTrade: Bool =
          if case .trade(_, _, let addr, let routeRoomId) = navigationPath.last {
            routeRoomId?.caseInsensitiveCompare(active.roomId) == .orderedSame
              || RoomMarketQuotesKt.matchesRoomTarget(
                room: active,
                targetMarketIdOrSymbol: addr
              )
          } else {
            false
          }
        IosRoomInviteBridge.shared.consumePendingInvite()
        if !alreadyOnActiveRoomTrade {
          openCanonicalTrade(
            canonicalIdOrMarketId: active.marketId ?? active.marketSymbol,
            preferredVenueId: active.activeVenueId ?? active.hostVenueId ?? activeVenueId,
            roomId: active.roomId
          )
        }
        return
      }
      let targetVenue =
        (try? await sessionHost.resolveInviteVenueId(invite: invite)) ?? defaultVenueId
      let rt = focusVenue(targetVenue)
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
