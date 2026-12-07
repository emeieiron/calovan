import Foundation
import Observation
import SharedLogic

@MainActor
@Observable
final class TradeChartWindow {
  static let initialCandles: Double = 60
  static let minVisibleCandles: Double = 12
  static let maxVisibleCandles: Double = 240
  static let historyPrefetchCandles: Int = 40

  var visibleSlotRange: ClosedRange<Int64>? = nil
  var visibleIndexRange: ClosedRange<Int>? = nil
  var plotMetrics: ChartPlotMetrics? = nil
  var visibleCandleCount: Double = initialCandles
  /// Rightmost continuous candle slot in view; nil stays pinned to the latest candle.
  var rightSlot: Double? = nil
  var followLatest: Bool = true
  var lastUserGestureMs: Int64 = 0
  var programmaticSyncUntilMs: Int64 = 0
  var lastAppliedSyncGeneration: Int64 = -1

  func reset() {
    visibleSlotRange = nil
    visibleIndexRange = nil
    plotMetrics = nil
    visibleCandleCount = Self.initialCandles
    rightSlot = nil
    followLatest = true
    lastUserGestureMs = 0
    programmaticSyncUntilMs = 0
    lastAppliedSyncGeneration = -1
  }

  func applySyncedViewport(
    _ target: RoomViewportSyncTarget,
    candles: [Candle],
    intervalMs: Int64,
    plotWidthPt: CGFloat = 0,
    futureWhitespaceSlots: Int64 = 0
  ) {
    guard !candles.isEmpty, target.generation != lastAppliedSyncGeneration else { return }
    lastAppliedSyncGeneration = target.generation
    let safeInterval = max(1, intervalMs)
    let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
    programmaticSyncUntilMs = nowMs + 900

    if let desired = target.visibleCandles?.doubleValue {
      visibleCandleCount = ChartViewportKt.adaptVisibleCandlesForWidth(
        requestedCandles: desired,
        plotWidthDp: Float(plotWidthPt),
        minCandles: Self.minVisibleCandles,
        maxCandles: Self.maxVisibleCandles,
        minPitchDp: ChartViewportKt.MIN_READABLE_CANDLE_PITCH_DP,
        maxPitchDp: ChartViewportKt.MAX_READABLE_CANDLE_PITCH_DP
      )
    }

    let firstOpen = candles.first!.openTimeMs
    let lastOpen = candles.last!.openTimeMs
    let safeFuture = max(0, futureWhitespaceSlots)
    let clampedMs = ChartViewportKt.clampSyncedRightTimeMs(
      targetRightTimeMs: target.rightTimeMs,
      firstCandleOpenMs: firstOpen,
      lastCandleOpenMs: lastOpen,
      intervalMs: safeInterval,
      futureSlots: safeFuture
    )
    let lastSlot = Double(lastOpen) / Double(safeInterval)
    let defaultLatestRight =
      lastSlot + Double(min(safeFuture, ChartViewportKt.DEFAULT_ROOM_FUTURE_SLOTS))
    let clampedSlot = Double(clampedMs) / Double(safeInterval)
    if abs(clampedSlot - defaultLatestRight) <= 0.6 {
      followLatest = true
      rightSlot = nil
    } else {
      followLatest = false
      rightSlot = clampedSlot
    }
  }
}
