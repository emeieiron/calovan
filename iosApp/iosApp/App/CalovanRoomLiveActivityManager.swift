import ActivityKit
import Foundation
import SharedLogic

/// Owns the ActivityKit lifecycle for Flare's active collaborative trading room.
/// Structural room changes (join, leave, speaker, mic mute, callout, alert, market switch)
/// update immediately; pure price/ROE ticks coalesce on a 2-second cadence to stay crisp
/// without exhausting ActivityKit's update budget.
@MainActor
final class CalovanRoomLiveActivityManager {
  static let shared = CalovanRoomLiveActivityManager()

  private let tickThrottleSeconds: TimeInterval = 2.0
  private let staleIntervalSeconds: TimeInterval = 15 * 60

  private var currentActivity: Activity<FlareRoomActivityAttributes>?
  private var activeRoomId: String?
  private var activeVenueId: String?
  private var lastSentState: FlareRoomActivityAttributes.ContentState?
  private var lastPriorityKey: String?
  private var lastUpdateAt: Date = .distantPast
  private var pendingTickState: FlareRoomActivityAttributes.ContentState?
  private var pendingTickTask: Task<Void, Never>?

  init() {}

  /// Active ActivityKit instance if a room Live Activity is currently running.
  var activeActivity: Activity<FlareRoomActivityAttributes>? {
    if let currentActivity, currentActivity.activityState == .active {
      return currentActivity
    }
    return Activity<FlareRoomActivityAttributes>.activities.first { $0.activityState == .active }
  }

  /// Cleans up leftover Live Activities from a prior process crash or force-quit.
  func reconcileOrphanedActivities(activeRoomId: String?) {
    Task { @MainActor [weak self] in
      guard let self else { return }
      for activity in Activity<FlareRoomActivityAttributes>.activities {
        let matchesActive =
          activeRoomId != nil
          && activity.attributes.roomId.caseInsensitiveCompare(activeRoomId!) == .orderedSame
        if !matchesActive {
          await activity.end(nil, dismissalPolicy: .immediate)
        } else if self.currentActivity == nil {
          self.currentActivity = activity
          self.activeRoomId = activity.attributes.roomId
          self.activeVenueId = activity.attributes.venueId
        }
      }
    }
  }

  /// Syncs the running Live Activity with the latest room snapshot and live market quote.
  func sync(
    room: TradeRoomState?,
    venueId: String,
    venueName: String,
    quote: MarketQuote?
  ) {
    guard let room else {
      endAll()
      return
    }

    let state = Self.makeContentState(room: room, quote: quote)
    let needsNewActivity =
      activeActivity == nil
      || activeRoomId?.caseInsensitiveCompare(room.roomId) != .orderedSame
      || activeVenueId?.caseInsensitiveCompare(venueId) != .orderedSame

    if needsNewActivity {
      startSession(
        roomId: room.roomId,
        venueId: venueId,
        venueName: venueName,
        initialState: state
      )
      return
    }

    guard state != lastSentState else { return }

    let priorityKey = Self.structuralKey(for: state)
    let isStructuralChange = priorityKey != lastPriorityKey
    let elapsed = Date().timeIntervalSince(lastUpdateAt)

    if isStructuralChange || elapsed >= tickThrottleSeconds {
      pendingTickTask?.cancel()
      pendingTickTask = nil
      pendingTickState = nil
      pushUpdate(state: state, priorityKey: priorityKey)
    } else {
      pendingTickState = state
      if pendingTickTask == nil {
        let waitNs = UInt64(max(0.05, tickThrottleSeconds - elapsed) * 1_000_000_000)
        pendingTickTask = Task { @MainActor [weak self] in
          try? await Task.sleep(nanoseconds: waitNs)
          guard let self, !Task.isCancelled else { return }
          self.pendingTickTask = nil
          if let queued = self.pendingTickState, queued != self.lastSentState {
            self.pendingTickState = nil
            self.pushUpdate(state: queued, priorityKey: Self.structuralKey(for: queued))
          }
        }
      }
    }
  }

  /// Immediately ends all active Flare room Live Activities (fire-and-forget wrapper).
  func endAll() {
    pendingTickTask?.cancel()
    pendingTickTask = nil
    pendingTickState = nil
    currentActivity = nil
    activeRoomId = nil
    activeVenueId = nil
    lastSentState = nil
    lastPriorityKey = nil
    Task { @MainActor in
      await Self.endAllSystemActivities()
    }
  }

  /// Async termination helper awaited by E2E and integration tests for deterministic assertions.
  func endAllNow() async {
    pendingTickTask?.cancel()
    pendingTickTask = nil
    pendingTickState = nil
    currentActivity = nil
    activeRoomId = nil
    activeVenueId = nil
    lastSentState = nil
    lastPriorityKey = nil
    await Self.endAllSystemActivities()
  }

  /// Direct async start/update entrypoint used by automated tests against real ActivityKit.
  @discardableResult
  func startOrUpdate(
    attributes: FlareRoomActivityAttributes,
    state: FlareRoomActivityAttributes.ContentState
  ) async throws -> Activity<FlareRoomActivityAttributes> {
    if let existing = activeActivity,
      existing.attributes.roomId.caseInsensitiveCompare(attributes.roomId) == .orderedSame
    {
      let content = ActivityContent(
        state: state,
        staleDate: Date().addingTimeInterval(staleIntervalSeconds)
      )
      await existing.update(content)
      currentActivity = existing
      activeRoomId = attributes.roomId
      activeVenueId = attributes.venueId
      lastSentState = state
      lastPriorityKey = Self.structuralKey(for: state)
      lastUpdateAt = Date()
      return existing
    }

    await Self.endAllSystemActivities()
    let content = ActivityContent(
      state: state,
      staleDate: Date().addingTimeInterval(staleIntervalSeconds)
    )
    let created = try Activity.request(attributes: attributes, content: content, pushType: nil)
    currentActivity = created
    activeRoomId = attributes.roomId
    activeVenueId = attributes.venueId
    lastSentState = state
    lastPriorityKey = Self.structuralKey(for: state)
    lastUpdateAt = Date()
    return created
  }

  // MARK: - Internal Helpers

  private func startSession(
    roomId: String,
    venueId: String,
    venueName: String,
    initialState: FlareRoomActivityAttributes.ContentState
  ) {
    pendingTickTask?.cancel()
    pendingTickTask = nil
    pendingTickState = nil

    guard ActivityAuthorizationInfo().areActivitiesEnabled else { return }

    // Reattach if the system already has an active Live Activity for this exact room.
    if let existing = Activity<FlareRoomActivityAttributes>.activities.first(where: {
      $0.activityState == .active
        && $0.attributes.roomId.caseInsensitiveCompare(roomId) == .orderedSame
        && $0.attributes.venueId.caseInsensitiveCompare(venueId) == .orderedSame
    }) {
      currentActivity = existing
      activeRoomId = roomId
      activeVenueId = venueId
      pushUpdate(state: initialState, priorityKey: Self.structuralKey(for: initialState))
      return
    }

    let attributes = FlareRoomActivityAttributes(
      roomId: roomId,
      venueId: venueId,
      venueName: venueName,
      startedAt: Date()
    )
    let staleDate = Date().addingTimeInterval(staleIntervalSeconds)
    let content = ActivityContent(state: initialState, staleDate: staleDate)

    // End stale activities for any previous room asynchronously before requesting the new one.
    let staleActivities = Activity<FlareRoomActivityAttributes>.activities.filter {
      $0.attributes.roomId.caseInsensitiveCompare(roomId) != .orderedSame
    }
    if !staleActivities.isEmpty {
      Task {
        for activity in staleActivities {
          await activity.end(nil, dismissalPolicy: .immediate)
        }
      }
    }

    do {
      let created = try Activity.request(attributes: attributes, content: content, pushType: nil)
      currentActivity = created
      activeRoomId = roomId
      activeVenueId = venueId
      lastSentState = initialState
      lastPriorityKey = Self.structuralKey(for: initialState)
      lastUpdateAt = Date()
    } catch {
      // ActivityKit throws if Live Activities are disabled or maximum concurrent count is reached.
      currentActivity = nil
    }
  }

  private func pushUpdate(
    state: FlareRoomActivityAttributes.ContentState,
    priorityKey: String
  ) {
    guard let activity = activeActivity else { return }
    lastSentState = state
    lastPriorityKey = priorityKey
    lastUpdateAt = Date()
    let content = ActivityContent(
      state: state,
      staleDate: Date().addingTimeInterval(staleIntervalSeconds)
    )
    Task {
      await activity.update(content)
    }
  }

  private static func endAllSystemActivities() async {
    for activity in Activity<FlareRoomActivityAttributes>.activities {
      await activity.end(nil, dismissalPolicy: .immediate)
    }
  }

  // MARK: - State Mapping (Pure & Unit-Testable)

  static func makeContentState(
    room: TradeRoomState,
    quote: MarketQuote?
  ) -> FlareRoomActivityAttributes.ContentState {
    let rawSymbol =
      quote?.market.symbol
      ?? room.marketSymbol
      ?? room.marketId
      ?? "Room"
    let cleanSymbol =
      rawSymbol
      .trimmingCharacters(in: .whitespacesAndNewlines)
      .split(separator: "/")
      .first
      .map(String.init) ?? rawSymbol

    let markPrice = quote?.markPrice ?? 0.0
    let markPriceText = markPrice > 0 ? CalovanRoomActivityFormatter.markPrice(markPrice) : ""
    let compactPriceText = markPrice > 0 ? CalovanRoomActivityFormatter.compactPrice(markPrice) : ""
    let changePercent24h: Double? =
      if let quote, quote.markPrice.isFinite, quote.markPrice > 0 {
        quote.changePercent24h
      } else {
        nil
      }

    let activeSpeakerId = room.activeSpeakerId?.trimmingCharacters(in: .whitespacesAndNewlines)
    let activeSpeakerParticipant = activeSpeakerId.flatMap { speakerId in
      room.participants.first { $0.id == speakerId }
    }
    let activeSpeakerIsSelf =
      activeSpeakerId != nil && !activeSpeakerId!.isEmpty && activeSpeakerId == room.participantId
    let activeSpeakerName: String? =
      if let speakerId = activeSpeakerId, !speakerId.isEmpty {
        activeSpeakerIsSelf
          ? "You"
          : TradeRoomPresentationKt.roomParticipantDisplayLabel(
            participant: activeSpeakerParticipant,
            fallbackId: speakerId
          )
      } else {
        nil
      }

    // Order up to 3 participant seeds with the active speaker first so they stay visible.
    var orderedSeeds: [Int32] = []
    if let speakerSeed = activeSpeakerParticipant?.avatarSeed {
      orderedSeeds.append(speakerSeed)
    }
    for participant in room.participants where orderedSeeds.count < 3 {
      if !orderedSeeds.contains(participant.avatarSeed) {
        orderedSeeds.append(participant.avatarSeed)
      }
    }

    // Self open position synced in this room (if any).
    let selfPosition = room.positions.first(where: { $0.isSelf })
    let selfPositionLabel: String? = selfPosition.map { pos in
      let dir = pos.isLong ? "LONG" : "SHORT"
      return pos.leverage > 1 ? "\(dir) \(pos.leverage)×" : dir
    }
    let selfPositionRoePercent: Double? = selfPosition.flatMap { pos in
      if markPrice > 0,
        let computed = TradeRoomModelsKt.computePositionRoePercent(
          position: pos,
          markPrice: markPrice
        )
      {
        return computed.doubleValue
      }
      return pos.roePercent?.doubleValue
    }

    // Prioritize hit price alert banner, then live trade callout banner.
    let (calloutHeadline, calloutIsPositive) = resolveCallout(room: room)

    return FlareRoomActivityAttributes.ContentState(
      marketSymbol: cleanSymbol,
      marketId: room.marketId ?? quote?.market.id,
      markPriceText: markPriceText,
      compactPriceText: compactPriceText,
      changePercent24h: changePercent24h,
      connected: room.connected,
      participantCount: max(1, room.participants.count),
      activeSpeakerName: activeSpeakerName,
      activeSpeakerIsSelf: activeSpeakerIsSelf,
      micMuted: room.micMuted,
      voiceConnected: room.voiceStatus == .connected,
      unmutedCount: room.unmutedParticipantIds.count,
      selfPositionLabel: selfPositionLabel,
      selfPositionRoePercent: selfPositionRoePercent,
      calloutHeadline: calloutHeadline,
      calloutIsPositive: calloutIsPositive,
      avatarSeeds: orderedSeeds,
      activeSpeakerSeed: activeSpeakerParticipant?.avatarSeed
    )
  }

  private static func resolveCallout(room: TradeRoomState) -> (String?, Bool?) {
    if let alert = room.activeAlertBanner {
      let price = CalovanRoomActivityFormatter.markPrice(alert.targetPrice)
      let dir = alert.direction.lowercased()
      let isUp = dir.contains("above") || dir.contains("up") || dir.contains("cross")
      let headline = "Alert · \(alert.symbol) \(alert.direction) \(price)"
      return (headline, isUp)
    }
    if let callout = room.activeCalloutBanner {
      let who = TradeRoomPresentationKt.roomParticipantDisplayLabel(
        participant: room.participants.first(where: { $0.id == callout.participantId }),
        fallbackId: callout.participantId
      )
      let side = callout.isLong ? "Long" : "Short"
      let lev = callout.leverage.map { " \($0.int32Value)×" } ?? ""
      let price =
        callout.price > 0 ? " @ \(CalovanRoomActivityFormatter.compactPrice(callout.price))" : ""
      let headline = "\(who) · \(side)\(lev)\(price)"
      return (headline, callout.isLong)
    }
    return (nil, nil)
  }

  private static func structuralKey(for state: FlareRoomActivityAttributes.ContentState) -> String {
    [
      state.marketSymbol,
      state.connected ? "1" : "0",
      "\(state.participantCount)",
      state.activeSpeakerName ?? "",
      state.micMuted ? "1" : "0",
      state.voiceConnected ? "1" : "0",
      state.selfPositionLabel ?? "",
      state.calloutHeadline ?? "",
    ].joined(separator: "|")
  }
}
