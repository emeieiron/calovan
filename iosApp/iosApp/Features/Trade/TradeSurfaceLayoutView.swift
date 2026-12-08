import SharedLogic
import SwiftUI

enum TradeStage: Equatable {
  case market
  case edit
  case review
  case result
  case failure
}

struct TradeSurfaceLayoutView<Context: View, Body: View, ActionBar: View>: View {
  let stage: TradeStage
  let pullEnabled: Bool
  let onPullReturn: () -> Void
  @ViewBuilder let context: () -> Context
  @ViewBuilder let bodyContent: () -> Body
  @ViewBuilder let actionBar: () -> ActionBar

  @State private var footerHeight: CGFloat = 68
  @State private var pullOffset: CGFloat = 0

  private let minContextHeight: CGFloat = 120
  private let maxMarketContextHeight: CGFloat = 380
  private let marketFraction: CGFloat = 0.54
  private let compactFraction: CGFloat = 0.30
  private let pullReturnThreshold: CGFloat = 84

  var body: some View {
    GeometryReader { geo in
      let remaining = max(0, geo.size.height - footerHeight)
      let marketCap = min(maxMarketContextHeight, remaining * marketFraction)
      let baseContextHeight: CGFloat = {
        if stage == .market {
          return marketCap
        }
        let floorH = min(minContextHeight, remaining / 3)
        return max(floorH, min(marketCap, remaining * compactFraction))
      }()
      let pullExtra = min(max(0, remaining - baseContextHeight), pullOffset)

      VStack(spacing: 0) {
        context()
          .frame(height: baseContextHeight + pullExtra)
          .clipped()
          .simultaneousGesture(
            DragGesture(minimumDistance: 12)
              .onChanged { value in
                guard pullEnabled, value.translation.height > 0 else { return }
                if abs(value.translation.height) > abs(value.translation.width) {
                  pullOffset = rubberBand(value.translation.height, limit: 220, coefficient: 0.8)
                }
              }
              .onEnded { value in
                if pullEnabled
                  && (pullOffset >= pullReturnThreshold
                    || value.predictedEndTranslation.height > 180)
                {
                  CalovanHaptics.impact(.light)
                  pullOffset = 0
                  onPullReturn()
                } else {
                  withAnimation(CalovanMotion.settle) {
                    pullOffset = 0
                  }
                }
              }
          )

        bodyContent()
          .frame(maxWidth: .infinity, maxHeight: .infinity)
          .clipped()

        actionBar()
          .background(
            GeometryReader { footerGeo in
              Color.clear
                .onAppear { footerHeight = footerGeo.size.height }
                .onChange(of: footerGeo.size.height) { _, newHeight in
                  footerHeight = newHeight
                }
            }
          )
      }
      .animation(CalovanMotion.move, value: stage)
    }
  }
}

struct TradeMarketContextView<RoomOverlay: View>: View {
  let state: TradeUiState
  let stage: TradeStage
  let window: TradeChartWindow
  let draftOverlay: DraftOrderOverlay?
  var allowChartDoubleTap: ((CGPoint) -> Bool)? = nil
  var onChartHoldToDraw: (() -> Void)? = nil
  let onReachHistoryStart: () -> Void
  let onViewportChanged: (Int64, Double, Bool) -> Void
  let onToggleStyle: () -> Void
  let onConfirmPositionEdit: (PendingChartLineEdit) -> Void
  let onDismissPositionNotice: () -> Void
  @ViewBuilder let roomOverlay: () -> RoomOverlay

  @State private var nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)

  var body: some View {
    if let quote = state.quote {
      GeometryReader { geo in
        let expanded = stage == .market && geo.size.height >= 220
        let quoteAgeMs = state.quoteUpdatedAtMs.map { max(0, nowMs - $0.int64Value) }
        // Only surface a quiet delayed indicator after 30s or explicit disconnect so calm books
        // don't flash noise beside the live delta.
        let showStale = state.stale || (quoteAgeMs ?? 0) >= 30_000

        VStack(alignment: .leading, spacing: 0) {
          HStack(alignment: .center, spacing: 8) {
            Text(MarketsRepositoryKt.formatPrice(value: quote.markPrice))
              .font(CalovanTypography.interFont(size: expanded ? 36 : 24, weight: .medium))
              .monospacedDigit()
              .foregroundStyle(CalovanColors.textPrimary)
              .lineLimit(1)
            Spacer()

            VStack(alignment: .trailing, spacing: 2) {
              DeltaLabel(
                text: MarketsRepositoryKt.formatPercent(value: quote.changePercent24h),
                positive: quote.changePercent24h >= 0
              )
              if showStale {
                let staleLabel: String = {
                  guard let quoteAgeMs else { return "Reconnecting" }
                  if quoteAgeMs < 60_000 { return "Delayed \(quoteAgeMs / 1000)s" }
                  return "Delayed \(quoteAgeMs / 60_000)m"
                }()
                HStack(spacing: 4) {
                  Circle()
                    .fill(CalovanColors.indicatorOrange)
                    .frame(width: 5, height: 5)
                  Text(staleLabel)
                    .font(CalovanTypography.labelSmall)
                    .foregroundStyle(CalovanColors.textTertiary)
                }
              }
            }
          }
          .padding(.horizontal, 24)
          .padding(.top, 4)
          .padding(.bottom, 4)

          ZStack {
            if state.chartLoading {
              chartSkeleton
            } else {
              let futureWhitespaceSlots: Int64 = {
                guard let room = state.room, let lastCandle = state.candles.last else { return 0 }
                let stepMs = max(1, lastCandle.timeframe?.durationMs ?? state.timeframe.durationMs)
                return ChartViewportKt.computeFutureWhitespaceSlots(
                  lastCandleSlot: lastCandle.openTimeMs / stepMs,
                  drawings: room.drawings,
                  intervalMs: stepMs,
                  inRoom: true,
                  syncedRightTimeMs: state.roomViewportSyncTarget.map {
                    KotlinLong(value: $0.rightTimeMs)
                  },
                  minRoomSlots: ChartViewportKt.DEFAULT_ROOM_FUTURE_SLOTS,
                  maxFutureSlots: ChartViewportKt.MAX_FUTURE_WHITESPACE_SLOTS
                )
              }()

              TradePriceChartView(
                candles: state.candles,
                style: state.chartStyle,
                rising: quote.changePercent24h >= 0,
                window: window,
                syncedViewport: state.room != nil ? state.roomViewportSyncTarget : nil,
                futureWhitespaceSlots: futureWhitespaceSlots,
                panDisabled: stage == .market && state.room?.editingDrawings == true,
                onViewportChanged: onViewportChanged,
                onReachHistoryStart: onReachHistoryStart,
                onDoubleTapToggle: { point in
                  if let allowChartDoubleTap {
                    return allowChartDoubleTap(point)
                  }
                  return stage == .market && state.room?.editingDrawings != true
                },
                onToggleStyle: onToggleStyle,
                onLongPressAction: onChartHoldToDraw
              )

              TradeChartOverlaysView(
                stage: stage,
                window: window,
                candles: state.candles,
                markPrice: quote.markPrice,
                priceDecimals: Int(quote.market.priceDecimals),
                activePosition: state.activePosition,
                marketOpenOrders: state.marketOpenOrders,
                marketAlerts: state.marketAlerts,
                room: state.room,
                draftOverlay: draftOverlay,
                chartBusy: state.chartPositionBusy,
                chartNotice: state.chartPositionNotice,
                onConfirmPositionEdit: onConfirmPositionEdit,
                onDismissPositionNotice: onDismissPositionNotice
              )

              roomOverlay()
            }
          }
          .frame(maxWidth: .infinity, maxHeight: .infinity)
          .clipped()
        }
        .animation(CalovanMotion.move, value: expanded)
      }
      .task(id: state.quoteUpdatedAtMs?.int64Value) {
        while !Task.isCancelled {
          nowMs = Int64(Date().timeIntervalSince1970 * 1000)
          try? await Task.sleep(for: .seconds(5))
        }
      }
    }
  }

  private var chartSkeleton: some View {
    VStack(alignment: .leading, spacing: 12) {
      Spacer()
      CalovanSkeletonBox(height: 12)
        .padding(.horizontal, 24)
      CalovanSkeletonBox(height: 12)
        .padding(.horizontal, 40)
      Spacer()
    }
    .frame(maxWidth: .infinity, maxHeight: .infinity)
  }
}
