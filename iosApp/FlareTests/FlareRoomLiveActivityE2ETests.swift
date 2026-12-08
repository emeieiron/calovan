import ActivityKit
import Foundation
import SharedLogic
import XCTest

@testable import flare

@MainActor
final class FlareRoomLiveActivityE2ETests: XCTestCase {
  override func tearDown() async throws {
    await CalovanRoomLiveActivityManager.shared.endAllNow()
    CalovanRoomLiveActivityActionBridge.shared.onToggleMic = nil
    CalovanRoomLiveActivityActionBridge.shared.onLeaveRoom = nil
    try await super.tearDown()
  }

  func testDeepLinkRoundTripIdenticonsAndPayloadBudget() throws {
    let attributes = FlareRoomActivityAttributes(
      roomId: "XK7P2M",
      venueId: "decibel",
      venueName: "Decibel",
      startedAt: Date(timeIntervalSince1970: 1_750_000_000)
    )
    let url = try XCTUnwrap(attributes.deepLinkURL(marketId: "perp:BTC"))
    XCTAssertEqual(url.scheme, "calovan")
    XCTAssertEqual(url.host, "room")

    let parsed = try XCTUnwrap(TradeRoomInviteKt.parseRoomInvite(raw: url.absoluteString))
    XCTAssertEqual(parsed.roomId, "XK7P2M")
    XCTAssertEqual(parsed.venueId, "decibel")
    XCTAssertEqual(parsed.marketId, "perp:BTC")

    // Verify deterministic identicon bitmask & accent index match Kotlin bit-for-bit.
    for seed: Int32 in [0, 1, -1, 42, -987_654, 1_234_567, Int32.max, Int32.min] {
      XCTAssertEqual(
        CalovanRoomActivityFormatter.identiconBits(seed: seed),
        TradeRoomPresentationKt.roomIdenticonBits(seed: seed),
        "identiconBits mismatch for seed \(seed)"
      )
      XCTAssertEqual(
        CalovanRoomActivityFormatter.avatarAccentIndex(seed: seed, paletteSize: 6),
        Int(TradeRoomPresentationKt.roomAvatarAccentIndex(seed: seed, paletteSize: 6)),
        "avatarAccentIndex mismatch for seed \(seed)"
      )
    }

    // Verify ActivityKit JSON payload stays far below Apple's 4 KB ceiling.
    let richState = FlareRoomActivityAttributes.ContentState(
      marketSymbol: "BTC",
      marketId: "perp:BTC",
      markPriceText: "$84,215.50",
      compactPriceText: "$84.2K",
      changePercent24h: 2.45,
      connected: true,
      participantCount: 8,
      activeSpeakerName: "Alex",
      activeSpeakerIsSelf: false,
      micMuted: false,
      voiceConnected: true,
      unmutedCount: 3,
      selfPositionLabel: "LONG 20×",
      selfPositionRoePercent: 14.25,
      calloutHeadline: "Alex · Long 10× @ $84.1K",
      calloutIsPositive: true,
      avatarSeeds: [101, 202, 303],
      activeSpeakerSeed: 202
    )
    let encoded = try JSONEncoder().encode(richState)
    XCTAssertLessThan(encoded.count, 1024, "ContentState payload should stay compact (<1KB)")
    let decoded = try JSONDecoder().decode(
      FlareRoomActivityAttributes.ContentState.self, from: encoded)
    XCTAssertEqual(decoded, richState)
  }

  func testMakeContentStateMapsRoomQuotePositionAndCallouts() {
    let selfParticipant = RoomParticipant(
      id: "self-user",
      avatarSeed: 101,
      avatarUrl: nil,
      displayName: "You",
      venue: "decibel",
      isHost: true
    )
    let peer = RoomParticipant(
      id: "peer-alex",
      avatarSeed: 202,
      avatarUrl: nil,
      displayName: "Alex",
      venue: "decibel",
      isHost: false
    )
    let selfPos = SyncedRoomPosition(
      id: "pos-1",
      participantId: "self-user",
      avatarSeed: 101,
      isLong: true,
      entryPrice: 80_000.0,
      leverage: 20,
      sizeLabel: nil,
      roePercent: nil,
      isSelf: true
    )
    let callout = RoomTradeCallout(
      id: "call-1",
      participantId: "peer-alex",
      avatarSeed: 202,
      displayName: "Alex",
      venue: "decibel",
      action: "Long",
      isLong: true,
      price: 84_100.0,
      leverage: KotlinInt(int: 10),
      pnlPercent: nil,
      marketSymbol: "BTC",
      createdAtMs: 1_750_000_000_000
    )

    let room = TradeRoomState(
      roomId: "RM42AB",
      marketId: "perp:BTC",
      marketSymbol: "BTC/USD",
      participantId: "self-user",
      participantToken: "tok",
      ownerId: "self-user",
      presenterId: "self-user",
      isHost: true,
      connected: true,
      hostOnlyDraw: false,
      locked: false,
      followingPresenter: true,
      presenterViewport: nil,
      sharePosition: true,
      hidePositionSize: true,
      selfDisplayName: "You",
      participants: [selfParticipant, peer],
      drawings: [],
      positions: [selfPos],
      editingLocks: [:],
      laserPointers: [:],
      tradeCallouts: [callout],
      activeCalloutBanner: callout,
      activeAlertBanner: nil,
      reactions: [],
      canUndo: false,
      recentDeletedDrawing: nil,
      editingDrawings: false,
      activeTool: .trendLine,
      micMuted: false,
      voiceStatus: .connected,
      voiceError: nil,
      activeSpeakerId: "peer-alex",
      unmutedParticipantIds: Set(["self-user", "peer-alex"]),
      audioDevices: [],
      selectedAudioDeviceId: nil,
      notice: nil
    )

    let market = Market(
      id: "perp:BTC",
      symbol: "BTC",
      displayName: "Bitcoin",
      kind: .perp,
      category: "crypto",
      priceDecimals: 2,
      sizeDecimals: 4,
      maxLeverage: 40,
      isolatedOnly: false,
      rules: StubOrderRules(),
      quoteAsset: "USDC"
    )
    let quote = MarketQuote(
      market: market,
      markPrice: 84_000.0,
      changePercent24h: 3.15,
      volume24h: 120_000_000.0,
      openInterest: 45_000_000.0,
      favorite: true,
      fundingRateBps: KotlinDouble(double: 0.5)
    )

    let mapped = CalovanRoomLiveActivityManager.makeContentState(room: room, quote: quote)
    XCTAssertEqual(mapped.marketSymbol, "BTC")
    XCTAssertEqual(mapped.markPriceText, "$84,000.00")
    XCTAssertEqual(mapped.compactPriceText, "$84.0K")
    XCTAssertEqual(mapped.changePercent24h ?? 0, 3.15, accuracy: 0.001)
    XCTAssertEqual(mapped.participantCount, 2)
    XCTAssertEqual(mapped.activeSpeakerName, "Alex")
    XCTAssertFalse(mapped.activeSpeakerIsSelf)
    XCTAssertFalse(mapped.micMuted)
    XCTAssertTrue(mapped.voiceConnected)
    XCTAssertEqual(mapped.unmutedCount, 2)
    XCTAssertEqual(mapped.selfPositionLabel, "LONG 20×")
    // (84000 - 80000) / 80000 * 20 * 100 = +100.0%
    XCTAssertEqual(mapped.selfPositionRoePercent ?? 0, 100.0, accuracy: 0.01)
    XCTAssertEqual(mapped.calloutHeadline, "Alex · Long 10× @ $84.1K")
    XCTAssertEqual(mapped.calloutIsPositive, true)
    // Active speaker seed should appear first in avatar stack.
    XCTAssertEqual(mapped.avatarSeeds.first, 202)
    XCTAssertEqual(mapped.activeSpeakerSeed, 202)
  }

  func testRealActivityKitLifecycleUpdatesAndInteractiveIntents() async throws {
    let auth = ActivityAuthorizationInfo()
    XCTAssertTrue(
      auth.areActivitiesEnabled,
      "Live Activities must be enabled in Info.plist (NSSupportsLiveActivities=YES)"
    )

    let manager = CalovanRoomLiveActivityManager.shared
    await manager.endAllNow()
    XCTAssertTrue(Activity<FlareRoomActivityAttributes>.activities.isEmpty)

    // 1. Start a live room ActivityKit session.
    let attrs = FlareRoomActivityAttributes(
      roomId: "E2E99X",
      venueId: "hyperliquid",
      venueName: "Hyperliquid",
      startedAt: Date()
    )
    let initial = FlareRoomActivityAttributes.ContentState(
      marketSymbol: "BTC",
      marketId: "perp:BTC",
      markPriceText: "$84,120.00",
      compactPriceText: "$84.1K",
      changePercent24h: 1.85,
      connected: true,
      participantCount: 2,
      activeSpeakerName: nil,
      activeSpeakerIsSelf: false,
      micMuted: true,
      voiceConnected: true,
      unmutedCount: 0,
      avatarSeeds: [101, 202],
      activeSpeakerSeed: nil
    )

    let started = try await manager.startOrUpdate(attributes: attrs, state: initial)
    XCTAssertEqual(started.activityState, .active)
    XCTAssertEqual(started.attributes.roomId, "E2E99X")
    XCTAssertEqual(started.content.state.marketSymbol, "BTC")
    XCTAssertEqual(started.content.state.markPriceText, "$84,120.00")
    XCTAssertTrue(started.content.state.micMuted)
    XCTAssertEqual(Activity<FlareRoomActivityAttributes>.activities.count, 1)

    // 2. Push live updates (speaker talking, mic unmuted, price tick, callout, open position).
    let updatedState = FlareRoomActivityAttributes.ContentState(
      marketSymbol: "BTC",
      marketId: "perp:BTC",
      markPriceText: "$84,650.00",
      compactPriceText: "$84.7K",
      changePercent24h: 2.52,
      connected: true,
      participantCount: 4,
      activeSpeakerName: "Alex",
      activeSpeakerIsSelf: false,
      micMuted: false,
      voiceConnected: true,
      unmutedCount: 2,
      selfPositionLabel: "LONG 20×",
      selfPositionRoePercent: 12.6,
      calloutHeadline: "Alex · Long 10× @ $84.5K",
      calloutIsPositive: true,
      avatarSeeds: [202, 101, 303],
      activeSpeakerSeed: 202
    )
    let updated = try await manager.startOrUpdate(attributes: attrs, state: updatedState)
    XCTAssertEqual(updated.id, started.id)
    // ActivityKit commits `activity.content` over XPC; wait briefly for chronod to publish it.
    var observedState = updated.content.state
    if observedState != updatedState {
      let deadline = Date().addingTimeInterval(3.0)
      while Date() < deadline && observedState != updatedState {
        try await Task.sleep(nanoseconds: 50_000_000)
        observedState =
          Activity<FlareRoomActivityAttributes>.activities.first(where: { $0.id == started.id })?
          .content.state ?? updated.content.state
      }
    }
    XCTAssertEqual(observedState, updatedState)
    XCTAssertEqual(Activity<FlareRoomActivityAttributes>.activities.count, 1)

    // 3. Verify interactive LiveActivityIntents route cleanly through the action bridge.
    var micToggledCount = 0
    var leaveCount = 0
    CalovanRoomLiveActivityActionBridge.shared.onToggleMic = { micToggledCount += 1 }
    CalovanRoomLiveActivityActionBridge.shared.onLeaveRoom = { leaveCount += 1 }

    _ = try await ToggleFlareRoomMicIntent().perform()
    XCTAssertEqual(micToggledCount, 1)

    _ = try await LeaveFlareRoomIntent().perform()
    XCTAssertEqual(leaveCount, 1)

    // 4. End the Live Activity and verify clean dismissal.
    await manager.endAllNow()
    let remainingActive = Activity<FlareRoomActivityAttributes>.activities.filter {
      $0.activityState == .active
    }
    XCTAssertTrue(remainingActive.isEmpty, "Live Activity should be dismissed on room leave")
  }

  func testOrphanedActivityReconciliation() async throws {
    let manager = CalovanRoomLiveActivityManager.shared
    await manager.endAllNow()

    let orphanAttrs = FlareRoomActivityAttributes(
      roomId: "STALE1",
      venueId: "decibel",
      venueName: "Decibel",
      startedAt: Date().addingTimeInterval(-600)
    )
    let orphanState = FlareRoomActivityAttributes.ContentState(
      marketSymbol: "SOL",
      marketId: "perp:SOL",
      markPriceText: "$150.00",
      compactPriceText: "$150.00",
      connected: true,
      participantCount: 1
    )
    _ = try await manager.startOrUpdate(attributes: orphanAttrs, state: orphanState)
    XCTAssertEqual(Activity<FlareRoomActivityAttributes>.activities.count, 1)

    manager.reconcileOrphanedActivities(activeRoomId: nil)
    try await Task.sleep(nanoseconds: 400_000_000)

    let activeAfter = Activity<FlareRoomActivityAttributes>.activities.filter {
      $0.activityState == .active
    }
    XCTAssertTrue(activeAfter.isEmpty, "Orphaned Live Activity should be ended on launch")
  }
}

private final class StubOrderRules: OrderRules {
  let minimumSize: String? = "0.001"
  func check(order: OrderRequest, orderBook: OrderBook?) -> OrderCheck {
    OrderCheckValid(order: order)
  }
  func checkExitPrices(takeProfit: String?, stopLoss: String?) -> String? { nil }
}
