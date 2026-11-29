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
    intervalMs: Int64
  ) {
    guard !candles.isEmpty, target.generation != lastAppliedSyncGeneration else { return }
    lastAppliedSyncGeneration = target.generation
    let safeInterval = max(1, intervalMs)
    let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
    programmaticSyncUntilMs = nowMs + 900

    if let desired = target.visibleCandles?.doubleValue {
      visibleCandleCount = min(Self.maxVisibleCandles, max(Self.minVisibleCandles, desired))
    }

    let firstSlot = Double(candles.first!.openTimeMs) / Double(safeInterval)
    let lastSlot = Double(candles.last!.openTimeMs) / Double(safeInterval)
    let targetSlot = Double(target.rightTimeMs) / Double(safeInterval)
    let clamped = min(max(targetSlot, firstSlot), lastSlot)
    if abs(clamped - lastSlot) <= 0.6 {
      followLatest = true
      rightSlot = nil
    } else {
      followLatest = false
      rightSlot = clamped
    }
  }
}
