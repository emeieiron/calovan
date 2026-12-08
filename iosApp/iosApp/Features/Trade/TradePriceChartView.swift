import SharedLogic
import SwiftUI

struct TradePriceChartView: View {
  let candles: [Candle]
  let style: ChartStyle
  let rising: Bool
  let window: TradeChartWindow
  var syncedViewport: RoomViewportSyncTarget? = nil
  var futureWhitespaceSlots: Int64 = 0
  var panDisabled: Bool = false
  var onViewportChanged: ((Int64, Double, Bool) -> Void)? = nil
  var onReachHistoryStart: (() -> Void)? = nil
  var onDoubleTapToggle: ((CGPoint) -> Bool)? = nil
  var onToggleStyle: (() -> Void)? = nil
  var onLongPressAction: (() -> Void)? = nil

  @State private var panStartRightSlot: Double? = nil
  @State private var zoomStartCount: Double? = nil
  @State private var crosshairLocation: CGPoint? = nil
  @State private var flingTask: Task<Void, Never>? = nil
  @State private var lastEmittedRightMs: Int64 = Int64.min
  @State private var lastEmittedCount: Double = -1
  @State private var lastEmissionTimeMs: Int64 = 0

  private let plotInsets = EdgeInsets(top: 14, leading: 8, bottom: 10, trailing: 14)

  var body: some View {
    if candles.isEmpty {
      VStack(spacing: CalovanSpacing.sm) {
        Text("Price history unavailable")
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(CalovanColors.textSecondary)
      }
      .frame(maxWidth: .infinity, maxHeight: .infinity)
    } else {
      GeometryReader { geo in
        let size = geo.size
        let snapshot = computeViewportSnapshot(size: size)
        let glowAccent = rising ? CalovanColors.positive : CalovanColors.negative
        let liveYFraction = liveGlowYFraction(bounds: snapshot.bounds)

        ZStack(alignment: .topLeading) {
          Canvas { context, canvasSize in
            drawAmbientGlow(
              context: &context,
              size: canvasSize,
              accent: glowAccent,
              liveYFraction: liveYFraction
            )

            guard canvasSize.width > 20, canvasSize.height > 20 else { return }

            if style == .line {
              drawLineSeries(context: &context, snapshot: snapshot, accent: glowAccent)
            } else {
              drawCandlestickSeries(context: &context, snapshot: snapshot)
            }

            if let crosshairLocation {
              drawCrosshair(
                context: &context,
                location: crosshairLocation,
                snapshot: snapshot
              )
            }
          }

          if let crosshairLocation,
            let info = crosshairReadout(at: crosshairLocation, snapshot: snapshot)
          {
            HStack(spacing: CalovanSpacing.sm) {
              Text(MarketsRepositoryKt.formatPrice(value: info.price))
                .font(CalovanTypography.labelSmall)
                .monospacedDigit()
                .foregroundStyle(CalovanColors.textPrimary)
              Text(info.timeLabel)
                .font(CalovanTypography.labelSmall)
                .monospacedDigit()
                .foregroundStyle(CalovanColors.textSecondary)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .calovanGlass(in: Capsule())
            .padding(.top, 4)
            .padding(.leading, 16)
            .sensoryFeedback(.selection, trigger: info.timeLabel)
          }
        }
        .contentShape(Rectangle())
        .gesture(panGesture(snapshot: snapshot), including: panDisabled ? .none : .all)
        .simultaneousGesture(pinchGesture())
        .simultaneousGesture(
          LongPressGesture(minimumDuration: 0.45)
            .onEnded { _ in
              guard onLongPressAction != nil else { return }
              CalovanHaptics.impact(.medium)
              onLongPressAction?()
            },
          including: (onLongPressAction != nil && !panDisabled) ? .all : .none
        )
        .simultaneousGesture(
          crosshairGesture(),
          including: (onLongPressAction == nil && !panDisabled) ? .all : .none
        )
        .onTapGesture(count: 2) { point in
          if onDoubleTapToggle?(point) ?? true {
            CalovanHaptics.selection()
            onToggleStyle?()
          }
        }
        .onAppear {
          publishViewport(snapshot: snapshot)
        }
        .onDisappear {
          flingTask?.cancel()
        }
        .onChange(of: candles.count) { _, _ in
          publishViewport(snapshot: computeViewportSnapshot(size: size))
        }
        .onChange(of: candles.last?.closeTimeMs) { _, _ in
          publishViewport(snapshot: computeViewportSnapshot(size: size))
        }
        .onChange(of: window.rightSlot) { _, _ in
          publishViewport(snapshot: computeViewportSnapshot(size: size))
        }
        .onChange(of: window.visibleCandleCount) { _, _ in
          publishViewport(snapshot: computeViewportSnapshot(size: size))
        }
        .onChange(of: style) { _, _ in
          publishViewport(snapshot: computeViewportSnapshot(size: size))
        }
        .onChange(of: size) { _, newSize in
          publishViewport(snapshot: computeViewportSnapshot(size: newSize))
        }
        .onChange(of: syncedViewport?.generation) { _, _ in
          if let target = syncedViewport {
            let plotWidthPt = max(1, size.width - plotInsets.leading - plotInsets.trailing)
            window.applySyncedViewport(
              target,
              candles: candles,
              intervalMs: snapshot.intervalMs,
              plotWidthPt: plotWidthPt,
              futureWhitespaceSlots: futureWhitespaceSlots
            )
            publishViewport(snapshot: computeViewportSnapshot(size: size))
          }
        }
        .onChange(of: futureWhitespaceSlots) { _, _ in
          publishViewport(snapshot: computeViewportSnapshot(size: size))
        }
      }
      .animation(.easeInOut(duration: 0.45), value: rising)
    }
  }

  private struct ViewportSnapshot {
    let size: CGSize
    let plotLeft: CGFloat
    let plotTop: CGFloat
    let plotRight: CGFloat
    let plotBottom: CGFloat
    let intervalMs: Int64
    let minSlotAvailable: Double
    let maxSlotAvailable: Double
    let defaultLatestRightSlot: Double
    let leftSlot: Double
    let rightSlot: Double
    let visibleRange: ClosedRange<Int>
    let bounds: TradePriceBounds

    var plotWidth: CGFloat { max(1, plotRight - plotLeft) }
    var plotHeight: CGFloat { max(1, plotBottom - plotTop) }
    var span: Double { max(1.0, rightSlot - leftSlot) }

    func slotToX(_ slot: Double) -> CGFloat {
      let span = max(1.0, rightSlot - leftSlot)
      return plotLeft + CGFloat((slot - leftSlot) / span) * plotWidth
    }

    func priceToY(_ price: Double) -> CGFloat {
      let span = max(bounds.max - bounds.min, 1e-12)
      let norm = (price - bounds.min) / span
      return plotBottom - CGFloat(norm) * plotHeight
    }

    func yToPrice(_ y: CGFloat) -> Double {
      let span = max(bounds.max - bounds.min, 1e-12)
      let norm = Double((plotBottom - y) / plotHeight)
      return bounds.min + norm * span
    }

    var metrics: ChartPlotMetrics {
      let span = max(1.0, rightSlot - leftSlot)
      let xSpacing = Float(plotWidth / CGFloat(span))
      return ChartPlotMetrics(
        left: Float(plotLeft),
        top: Float(plotTop),
        right: Float(plotRight),
        bottom: Float(plotBottom),
        minX: leftSlot,
        maxX: max(leftSlot + 1.0, maxSlotAvailable),
        xStep: 1.0,
        xSpacing: xSpacing,
        startPadding: 0,
        scrollOffset: 0,
        minY: bounds.min,
        maxY: bounds.max,
        intervalMs: intervalMs
      )
    }
  }

  private func computeViewportSnapshot(size: CGSize) -> ViewportSnapshot {
    let intervalMs = max(1, candles.first?.timeframe?.durationMs ?? 60_000)
    let firstSlot = Double(candles.first!.openTimeMs) / Double(intervalMs)
    let lastSlot = Double(candles.last!.openTimeMs) / Double(intervalMs)
    let safeFuture = max(0, futureWhitespaceSlots)
    let maxSlot = lastSlot + Double(safeFuture)
    let defaultLatestRight =
      lastSlot + Double(min(safeFuture, ChartViewportKt.DEFAULT_ROOM_FUTURE_SLOTS))
    let span = max(TradeChartWindow.minVisibleCandles, window.visibleCandleCount) - 1.0

    let effectiveRight: Double = {
      if window.followLatest || window.rightSlot == nil {
        return defaultLatestRight
      }
      return min(max(window.rightSlot!, firstSlot + min(span, maxSlot - firstSlot)), maxSlot)
    }()

    let effectiveLeft = effectiveRight - span
    let firstVisibleSlot = Int64(floor(effectiveLeft))
    let lastVisibleSlot = Int64(ceil(effectiveRight))

    // Candles are in open-time order, so the visible ones are found by binary search.
    let firstVisible = partitionIndex(candles) { $0.openTimeMs / intervalMs < firstVisibleSlot }
    let firstIdx = firstVisible < candles.count ? firstVisible : candles.count - 1
    let pastLastVisible = partitionIndex(candles) { $0.openTimeMs / intervalMs <= lastVisibleSlot }
    let lastIdx = pastLastVisible > 0 ? pastLastVisible - 1 : candles.count - 1
    let safeStart = max(0, min(firstIdx, candles.count - 1))
    let safeEnd = max(safeStart, min(lastIdx, candles.count - 1))

    let bounds = TradePresentationKt.computeVisiblePriceBounds(
      candles: candles,
      firstIndex: Int32(safeStart),
      lastIndex: Int32(safeEnd),
      includeWicks: style == .candlestick
    )

    return ViewportSnapshot(
      size: size,
      plotLeft: plotInsets.leading,
      plotTop: plotInsets.top,
      plotRight: max(plotInsets.leading + 1, size.width - plotInsets.trailing),
      plotBottom: max(plotInsets.top + 1, size.height - plotInsets.bottom),
      intervalMs: intervalMs,
      minSlotAvailable: firstSlot,
      maxSlotAvailable: maxSlot,
      defaultLatestRightSlot: defaultLatestRight,
      leftSlot: effectiveLeft,
      rightSlot: effectiveRight,
      visibleRange: safeStart...safeEnd,
      bounds: bounds
    )
  }

  private func liveGlowYFraction(bounds: TradePriceBounds) -> CGFloat {
    guard let close = candles.last?.close else { return 0.5 }
    let span = max(bounds.max - bounds.min, 1e-12)
    let raw = CGFloat(1.0 - (close - bounds.min) / span)
    return min(0.68, max(0.32, raw))
  }

  private func drawAmbientGlow(
    context: inout GraphicsContext,
    size: CGSize,
    accent: Color,
    liveYFraction: CGFloat
  ) {
    guard size.width > 0, size.height > 0 else { return }

    let primaryCenter = CGPoint(x: size.width * 0.54, y: size.height * 0.48)
    let primaryRadius = size.height * 0.49
    let primaryStops: [Gradient.Stop] =
      style == .candlestick
      ? [
        .init(color: accent.opacity(0.14), location: 0.00),
        .init(color: accent.opacity(0.075), location: 0.38),
        .init(color: accent.opacity(0.025), location: 0.72),
        .init(color: .clear, location: 1.00),
      ]
      : [
        .init(color: accent.opacity(0.085), location: 0.00),
        .init(color: accent.opacity(0.04), location: 0.42),
        .init(color: accent.opacity(0.012), location: 0.75),
        .init(color: .clear, location: 1.00),
      ]

    context.drawLayer { ctx in
      ctx.translateBy(x: primaryCenter.x, y: primaryCenter.y)
      ctx.scaleBy(x: 1.65, y: 1.0)
      ctx.translateBy(x: -primaryCenter.x, y: -primaryCenter.y)
      let rect = CGRect(
        x: primaryCenter.x - primaryRadius,
        y: primaryCenter.y - primaryRadius,
        width: primaryRadius * 2,
        height: primaryRadius * 2
      )
      ctx.fill(
        Path(ellipseIn: rect),
        with: .radialGradient(
          Gradient(stops: primaryStops),
          center: primaryCenter,
          startRadius: 0,
          endRadius: primaryRadius
        )
      )
    }

    let liveCenter = CGPoint(x: size.width * 0.86, y: size.height * liveYFraction)
    let liveRadius = size.height * 0.30
    let liveStops: [Gradient.Stop] = [
      .init(color: accent.opacity(0.11), location: 0.00),
      .init(color: accent.opacity(0.035), location: 0.50),
      .init(color: .clear, location: 1.00),
    ]

    context.drawLayer { ctx in
      ctx.translateBy(x: liveCenter.x, y: liveCenter.y)
      ctx.scaleBy(x: 1.15, y: 1.0)
      ctx.translateBy(x: -liveCenter.x, y: -liveCenter.y)
      let rect = CGRect(
        x: liveCenter.x - liveRadius,
        y: liveCenter.y - liveRadius,
        width: liveRadius * 2,
        height: liveRadius * 2
      )
      ctx.fill(
        Path(ellipseIn: rect),
        with: .radialGradient(
          Gradient(stops: liveStops),
          center: liveCenter,
          startRadius: 0,
          endRadius: liveRadius
        )
      )
    }
  }

  private func drawLineSeries(
    context: inout GraphicsContext,
    snapshot: ViewportSnapshot,
    accent: Color
  ) {
    let range = snapshot.visibleRange
    guard !range.isEmpty else { return }

    var strokePath = Path()
    var areaPath = Path()
    var firstPoint: CGPoint?
    var lastPoint: CGPoint?

    for index in range {
      let candle = candles[index]
      guard candle.close.isFinite else { continue }
      let slot = Double(candle.openTimeMs) / Double(snapshot.intervalMs)
      let pt = CGPoint(x: snapshot.slotToX(slot), y: snapshot.priceToY(candle.close))
      if firstPoint == nil {
        firstPoint = pt
        strokePath.move(to: pt)
        areaPath.move(to: CGPoint(x: pt.x, y: snapshot.plotBottom))
        areaPath.addLine(to: pt)
      } else {
        strokePath.addLine(to: pt)
        areaPath.addLine(to: pt)
      }
      lastPoint = pt
    }

    if let lastPoint {
      areaPath.addLine(to: CGPoint(x: lastPoint.x, y: snapshot.plotBottom))
      areaPath.closeSubpath()
      context.fill(
        areaPath,
        with: .linearGradient(
          Gradient(stops: [
            .init(color: accent.opacity(0.18), location: 0),
            .init(color: accent.opacity(0.0), location: 1),
          ]),
          startPoint: CGPoint(x: 0, y: snapshot.plotTop),
          endPoint: CGPoint(x: 0, y: snapshot.plotBottom)
        )
      )
    }

    context.stroke(
      strokePath, with: .color(accent),
      style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
  }

  private func drawCandlestickSeries(
    context: inout GraphicsContext,
    snapshot: ViewportSnapshot
  ) {
    let range = snapshot.visibleRange
    let count = max(1.0, snapshot.rightSlot - snapshot.leftSlot)
    let stepPx = snapshot.plotWidth / CGFloat(count)
    let bodyWidth = min(9, max(2, stepPx * 0.62))

    for index in range {
      let candle = candles[index]
      guard candle.open.isFinite, candle.high.isFinite, candle.low.isFinite, candle.close.isFinite
      else { continue }
      let slot = Double(candle.openTimeMs) / Double(snapshot.intervalMs)
      let cx = snapshot.slotToX(slot)
      if cx < snapshot.plotLeft - 16 || cx > snapshot.plotRight + 16 { continue }

      let color: Color = {
        if candle.close > candle.open { return CalovanColors.positive }
        if candle.close < candle.open { return CalovanColors.negative }
        return CalovanColors.textSecondary
      }()

      let highY = snapshot.priceToY(candle.high)
      let lowY = snapshot.priceToY(candle.low)
      let openY = snapshot.priceToY(candle.open)
      let closeY = snapshot.priceToY(candle.close)

      var wick = Path()
      wick.move(to: CGPoint(x: cx, y: highY))
      wick.addLine(to: CGPoint(x: cx, y: lowY))
      context.stroke(wick, with: .color(color.opacity(0.9)), lineWidth: 1.2)

      let topY = min(openY, closeY)
      let bodyH = max(1.5, abs(closeY - openY))
      let rect = CGRect(x: cx - bodyWidth / 2, y: topY, width: bodyWidth, height: bodyH)
      context.fill(Path(roundedRect: rect, cornerRadius: 1), with: .color(color))
    }
  }

  private func drawCrosshair(
    context: inout GraphicsContext,
    location: CGPoint,
    snapshot: ViewportSnapshot
  ) {
    let x = min(snapshot.plotRight, max(snapshot.plotLeft, location.x))
    var vLine = Path()
    vLine.move(to: CGPoint(x: x, y: snapshot.plotTop))
    vLine.addLine(to: CGPoint(x: x, y: snapshot.plotBottom))
    context.stroke(
      vLine,
      with: .color(CalovanColors.borderStrong),
      style: StrokeStyle(lineWidth: 1, dash: [4, 4])
    )
  }

  private func crosshairReadout(at location: CGPoint, snapshot: ViewportSnapshot) -> (
    price: Double, timeLabel: String
  )? {
    let slot =
      snapshot.leftSlot + Double((location.x - snapshot.plotLeft) / snapshot.plotWidth)
      * (snapshot.rightSlot - snapshot.leftSlot)
    let targetMs = Int64(slot * Double(snapshot.intervalMs))
    guard
      let nearest = candles[snapshot.visibleRange].min(by: {
        abs($0.openTimeMs - targetMs) < abs($1.openTimeMs - targetMs)
      })
    else {
      return nil
    }
    return (nearest.close, TimeFormattingKt.formatCalendarDateTime(unixMs: nearest.openTimeMs))
  }

  private func panGesture(snapshot: ViewportSnapshot) -> some Gesture {
    DragGesture(minimumDistance: 6)
      .onChanged { value in
        window.lastUserGestureMs = Int64(Date().timeIntervalSince1970 * 1000)

        if panStartRightSlot == nil {
          flingTask?.cancel()
          panStartRightSlot = snapshot.rightSlot
        }
        guard let startRight = panStartRightSlot else { return }

        let deltaSlots = Double(value.translation.width / snapshot.plotWidth) * snapshot.span
        scroll(toRightSlot: startRight - deltaSlots, snapshot: snapshot)

        if snapshot.visibleRange.lowerBound < TradeChartWindow.historyPrefetchCandles {
          onReachHistoryStart?()
        }
      }
      .onEnded { value in
        panStartRightSlot = nil
        let slotsPerSecond = Double(value.velocity.width / snapshot.plotWidth) * snapshot.span
        guard abs(slotsPerSecond) > 4 else { return }
        fling(velocity: -slotsPerSecond, snapshot: snapshot)
      }
  }

  /// Moves the view and returns whether it reached either end of the data.
  @discardableResult
  private func scroll(toRightSlot target: Double, snapshot: ViewportSnapshot) -> Bool {
    let minAllowedRight =
      snapshot.minSlotAvailable
      + min(snapshot.span, snapshot.maxSlotAvailable - snapshot.minSlotAvailable)
    let nextRight = min(snapshot.maxSlotAvailable, max(minAllowedRight, target))
    if futureWhitespaceSlots > 0 {
      window.followLatest = abs(nextRight - snapshot.defaultLatestRightSlot) < 0.6
    } else {
      window.followLatest = (snapshot.maxSlotAvailable - nextRight) < 0.6
    }
    window.rightSlot = window.followLatest ? nil : nextRight
    return nextRight != target || window.followLatest
  }

  /// Carries the release velocity on and decays it at UIScrollView's normal rate, so a hard flick
  /// travels far and a gentle one barely drifts. Any new touch stops it.
  private func fling(velocity: Double, snapshot: ViewportSnapshot) {
    let decayPerSecond = pow(UIScrollView.DecelerationRate.normal.rawValue, 1000)
    flingTask?.cancel()
    flingTask = Task { @MainActor in
      var speed = velocity
      var position = window.rightSlot ?? snapshot.rightSlot
      var last = Date()
      while !Task.isCancelled, abs(speed) > 1 {
        try? await Task.sleep(for: .milliseconds(8))
        let now = Date()
        let elapsed = now.timeIntervalSince(last)
        last = now
        position += speed * elapsed
        speed *= pow(decayPerSecond, elapsed)
        window.lastUserGestureMs = Int64(now.timeIntervalSince1970 * 1000)
        if scroll(toRightSlot: position, snapshot: snapshot) { break }
      }
    }
  }

  private func pinchGesture() -> some Gesture {
    MagnifyGesture()
      .onChanged { value in
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        window.lastUserGestureMs = nowMs
        if zoomStartCount == nil {
          flingTask?.cancel()
          zoomStartCount = window.visibleCandleCount
        }
        guard let base = zoomStartCount else { return }
        let next = base / Double(max(0.25, value.magnification))
        let clamped = min(
          TradeChartWindow.maxVisibleCandles, max(TradeChartWindow.minVisibleCandles, next))
        // A light tap when the zoom reaches either end, as a native scroll view does.
        if clamped != next, window.visibleCandleCount != clamped {
          CalovanHaptics.impact(.light)
        }
        window.visibleCandleCount = clamped
      }
      .onEnded { _ in
        zoomStartCount = nil
      }
  }

  private func crosshairGesture() -> some Gesture {
    LongPressGesture(minimumDuration: 0.3)
      .sequenced(before: DragGesture(minimumDistance: 0))
      .onChanged { value in
        switch value {
        case .second(true, let drag):
          if let loc = drag?.location {
            if crosshairLocation == nil { CalovanHaptics.selection() }
            crosshairLocation = loc
          }
        default:
          break
        }
      }
      .onEnded { _ in
        crosshairLocation = nil
      }
  }

  private func publishViewport(snapshot: ViewportSnapshot) {
    let firstSlot = Int64(floor(snapshot.leftSlot))
    let lastSlot = Int64(ceil(snapshot.rightSlot))
    // Observers are notified on every write, so only changes are written.
    let slotRange = firstSlot...lastSlot
    if window.visibleSlotRange != slotRange { window.visibleSlotRange = slotRange }
    if window.visibleIndexRange != snapshot.visibleRange {
      window.visibleIndexRange = snapshot.visibleRange
    }
    if window.plotMetrics != snapshot.metrics { window.plotMetrics = snapshot.metrics }

    if snapshot.visibleRange.lowerBound < TradeChartWindow.historyPrefetchCandles {
      onReachHistoryStart?()
    }

    let rightTimeMs = Int64(snapshot.rightSlot) * snapshot.intervalMs
    let visibleCount = max(1.0, snapshot.rightSlot - snapshot.leftSlot + 1.0)
    let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
    let isUserGesture =
      nowMs > window.programmaticSyncUntilMs && (nowMs - window.lastUserGestureMs < 750)
    let throttled = (nowMs - lastEmissionTimeMs) >= 32

    if throttled
      && (rightTimeMs != lastEmittedRightMs || abs(visibleCount - lastEmittedCount) > 0.5
        || isUserGesture)
    {
      lastEmissionTimeMs = nowMs
      lastEmittedRightMs = rightTimeMs
      lastEmittedCount = visibleCount
      onViewportChanged?(rightTimeMs, visibleCount, isUserGesture)
    }
  }
}

/// The first index whose candle is not [before], in candles that all are before ones that aren't.
private func partitionIndex(_ candles: [Candle], before: (Candle) -> Bool) -> Int {
  var low = 0
  var high = candles.count
  while low < high {
    let mid = (low + high) / 2
    if before(candles[mid]) { low = mid + 1 } else { high = mid }
  }
  return low
}
