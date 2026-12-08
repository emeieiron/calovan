import SharedLogic
import SwiftUI

struct TradeChartOverlaysView: View {
  let stage: TradeStage
  let window: TradeChartWindow
  let candles: [Candle]
  let markPrice: Double
  let priceDecimals: Int
  let activePosition: Position?
  let marketOpenOrders: [OpenOrder]
  let marketAlerts: [PriceAlertEntity]
  let room: TradeRoomState?
  let draftOverlay: DraftOrderOverlay?
  let chartBusy: Bool
  let chartNotice: String?
  let onConfirmPositionEdit: (PendingChartLineEdit) -> Void
  let onDismissPositionNotice: () -> Void

  @State private var draggingLine: ChartEditableLine? = nil
  @State private var draggingPrice: Double? = nil
  @State private var snapIndicator: ChartSnapResult? = nil
  @State private var pendingEdit: PendingChartLineEdit? = nil
  @State private var lastSnappedPrice: Double? = nil

  var body: some View {
    if let metrics = window.plotMetrics {
      let hideDuplicateSelfEntry =
        room?.sharePosition == true && (room?.positions.contains(where: \.isSelf) ?? false)
      let editableLines =
        (stage == .market && !chartBusy && room?.editingDrawings != true)
        ? TradePresentationKt.buildEditableChartLines(
          position: activePosition, orders: marketOpenOrders)
        : []

      ZStack(alignment: .topLeading) {
        Canvas { context, _ in
          drawChartLines(
            context: &context, metrics: metrics, hideDuplicateSelfEntry: hideDuplicateSelfEntry)
        }
        .allowsHitTesting(false)

        lineTagsLayer(metrics: metrics, hideDuplicateSelfEntry: hideDuplicateSelfEntry)
          .allowsHitTesting(false)

        ForEach(Array(editableLines.enumerated()), id: \.offset) { _, line in
          let previewPrice = resolvedEditablePrice(for: line)
          let lineY = CGFloat(metrics.priceToY(price: previewPrice))
          if lineY >= CGFloat(metrics.top) - 18 && lineY <= CGFloat(metrics.bottom) + 18 {
            Rectangle()
              .fill(Color.clear)
              .contentShape(Rectangle())
              .frame(width: CGFloat(metrics.width), height: 40)
              .position(
                x: CGFloat(metrics.left) + CGFloat(metrics.width) / 2,
                y: lineY
              )
              .gesture(editableLineDragGesture(line: line, metrics: metrics))
          }
        }

        if let pendingEdit {
          pendingConfirmPill(edit: pendingEdit)
        } else if let chartNotice {
          chartNoticePill(message: chartNotice)
        }
      }
    }
  }

  private func drawChartLines(
    context: inout GraphicsContext,
    metrics: ChartPlotMetrics,
    hideDuplicateSelfEntry: Bool
  ) {
    let fineDash = StrokeStyle(lineWidth: 1.4, dash: [6, 5])
    let denseDash = StrokeStyle(lineWidth: 1.2, dash: [3, 4])
    let left = CGFloat(metrics.left)
    let right = CGFloat(metrics.right)
    let top = CGFloat(metrics.top)
    let bottom = CGFloat(metrics.bottom)

    func horizontalLine(_ y: CGFloat, color: Color, style: StrokeStyle) {
      guard y >= top && y <= bottom else { return }
      var path = Path()
      path.move(to: CGPoint(x: left, y: y))
      path.addLine(to: CGPoint(x: right, y: y))
      context.stroke(path, with: .color(color), style: style)
    }

    // 1. Enabled price alerts
    for alert in marketAlerts where alert.enabled && alert.targetPrice > 0 {
      let y = CGFloat(metrics.priceToY(price: alert.targetPrice))
      horizontalLine(y, color: CalovanColors.indicatorOrange.opacity(0.72), style: denseDash)
    }

    // 2. Draft order preview lines in .edit stage
    if stage == .edit, let draftOverlay {
      if let entry = draftOverlay.entryPrice?.doubleValue, entry > 0 {
        let y = CGFloat(metrics.priceToY(price: entry))
        horizontalLine(y, color: CalovanColors.textSecondary.opacity(0.7), style: fineDash)
      }
      if let tp = draftOverlay.takeProfitPrice?.doubleValue, tp > 0 {
        let y = CGFloat(metrics.priceToY(price: tp))
        horizontalLine(y, color: CalovanColors.positive.opacity(0.85), style: fineDash)
      }
      if let sl = draftOverlay.stopLossPrice?.doubleValue, sl > 0 {
        let y = CGFloat(metrics.priceToY(price: sl))
        horizontalLine(y, color: CalovanColors.negative.opacity(0.85), style: fineDash)
      }
      if let liq = draftOverlay.estLiquidationPrice?.doubleValue, liq > 0 {
        let y = CGFloat(metrics.priceToY(price: liq))
        horizontalLine(y, color: CalovanColors.indicatorOrange.opacity(0.6), style: denseDash)
      }
    }

    // 3. Active position & resting limit orders in .market stage
    if stage == .market {
      if let pos = activePosition {
        let accent = pos.isLong ? CalovanColors.positive : CalovanColors.negative
        if !hideDuplicateSelfEntry && pos.entryPrice > 0 {
          let y = CGFloat(metrics.priceToY(price: pos.entryPrice))
          horizontalLine(y, color: accent.opacity(0.85), style: StrokeStyle(lineWidth: 1.6))
        }
        if let liq = pos.liquidationPrice?.doubleValue, liq > 0 {
          let y = CGFloat(metrics.priceToY(price: liq))
          horizontalLine(y, color: CalovanColors.negative.opacity(0.55), style: denseDash)
        }
        if let tp = resolvedPositionTpPrice(pos), tp > 0 {
          let y = CGFloat(metrics.priceToY(price: tp))
          horizontalLine(y, color: CalovanColors.positive.opacity(0.9), style: fineDash)
          if y >= top && y <= bottom {
            let dot = CGRect(x: left + 12, y: y - 4.5, width: 9, height: 9)
            context.fill(Path(ellipseIn: dot), with: .color(CalovanColors.positive))
          }
        }
        if let sl = resolvedPositionSlPrice(pos), sl > 0 {
          let y = CGFloat(metrics.priceToY(price: sl))
          horizontalLine(y, color: CalovanColors.negative.opacity(0.9), style: fineDash)
          if y >= top && y <= bottom {
            let dot = CGRect(x: left + 12, y: y - 4.5, width: 9, height: 9)
            context.fill(Path(ellipseIn: dot), with: .color(CalovanColors.negative))
          }
        }
      }

      for order in restingLimitOrders {
        let preview = resolvedLimitPrice(order)
        let y = CGFloat(metrics.priceToY(price: preview))
        let accent = order.isBuy ? CalovanColors.indicatorCyan : CalovanColors.indicatorOrange
        horizontalLine(y, color: accent.opacity(0.85), style: fineDash)
        if y >= top && y <= bottom {
          let dot = CGRect(x: left + 12, y: y - 4, width: 8, height: 8)
          context.fill(Path(ellipseIn: dot), with: .color(accent))
        }
      }
    }

    // 4. Wick snap anchor ring
    if let snap = snapIndicator, snap.snapped, let anchorMs = snap.anchorTimeMs?.int64Value {
      let sx = CGFloat(metrics.timeToX(timeMs: anchorMs))
      let sy = CGFloat(metrics.priceToY(price: snap.price))
      if sx >= left && sx <= right && sy >= top && sy <= bottom {
        context.fill(
          Path(ellipseIn: CGRect(x: sx - 8, y: sy - 8, width: 16, height: 16)),
          with: .color(CalovanColors.indicatorCyan.opacity(0.25))
        )
        context.stroke(
          Path(ellipseIn: CGRect(x: sx - 4, y: sy - 4, width: 8, height: 8)),
          with: .color(CalovanColors.indicatorCyan),
          lineWidth: 1.5
        )
      }
    }
  }

  @ViewBuilder
  private func lineTagsLayer(metrics: ChartPlotMetrics, hideDuplicateSelfEntry: Bool) -> some View {
    let left = CGFloat(metrics.left)
    let right = CGFloat(metrics.right)
    let top = CGFloat(metrics.top)
    let bottom = CGFloat(metrics.bottom)
    let rightTagX = max(88, right - 78)
    let leftTagX = left + 74

    if stage == .market, let pos = activePosition {
      if !hideDuplicateSelfEntry && pos.entryPrice > 0 {
        let y = CGFloat(metrics.priceToY(price: pos.entryPrice))
        if y >= top && y <= bottom {
          let signedSize = Double(pos.size) ?? 0
          let pnl =
            (markPrice > 0 && signedSize != 0) ? (markPrice - pos.entryPrice) * signedSize : nil
          let sidePrefix = "\(pos.isLong ? "L" : "S") \(pos.leverage)×"
          let text =
            pnl.map { "\(sidePrefix) · \(MarketsRepositoryKt.formatSignedBalance(value: $0))" }
            ?? "\(sidePrefix) · \(MarketsRepositoryKt.formatPrice(value: pos.entryPrice))"
          ChartLineTagView(
            text: text, accent: pos.isLong ? CalovanColors.positive : CalovanColors.negative
          )
          .position(x: rightTagX, y: y)
        }
      }
      if let liq = pos.liquidationPrice?.doubleValue, liq > 0 {
        let y = CGFloat(metrics.priceToY(price: liq))
        if y >= top && y <= bottom {
          ChartLineTagView(
            text: "LIQ \(MarketsRepositoryKt.formatPrice(value: liq))", accent: CalovanColors.negative
          )
          .position(x: leftTagX, y: y)
        }
      }
      if let tp = resolvedPositionTpPrice(pos), tp > 0 {
        let y = CGFloat(metrics.priceToY(price: tp))
        if y >= top && y <= bottom {
          let absSize = abs(Double(pos.size) ?? 0)
          let sign = pos.isLong ? 1.0 : -1.0
          let suffix =
            absSize > 0
            ? " (\(MarketsRepositoryKt.formatSignedBalance(value: (tp - pos.entryPrice) * absSize * sign)))"
            : ""
          ChartLineTagView(
            text: "TP \(MarketsRepositoryKt.formatPrice(value: tp))\(suffix)",
            accent: CalovanColors.positive
          )
          .position(x: rightTagX, y: y)
        }
      }
      if let sl = resolvedPositionSlPrice(pos), sl > 0 {
        let y = CGFloat(metrics.priceToY(price: sl))
        if y >= top && y <= bottom {
          let absSize = abs(Double(pos.size) ?? 0)
          let sign = pos.isLong ? 1.0 : -1.0
          let suffix =
            absSize > 0
            ? " (\(MarketsRepositoryKt.formatSignedBalance(value: (sl - pos.entryPrice) * absSize * sign)))"
            : ""
          ChartLineTagView(
            text: "SL \(MarketsRepositoryKt.formatPrice(value: sl))\(suffix)",
            accent: CalovanColors.negative
          )
          .position(x: rightTagX, y: y)
        }
      }
    }

    if stage == .market {
      ForEach(restingLimitOrders, id: \.orderId) { order in
        let price = resolvedLimitPrice(order)
        let y = CGFloat(metrics.priceToY(price: price))
        if y >= top && y <= bottom {
          let prefix = order.isBuy ? "LIMIT BUY" : "LIMIT SELL"
          ChartLineTagView(
            text: "\(prefix) \(MarketsRepositoryKt.formatPrice(value: price))",
            accent: order.isBuy ? CalovanColors.indicatorCyan : CalovanColors.indicatorOrange
          )
          .position(x: leftTagX, y: y)
        }
      }
    }

    if stage == .edit, let draftOverlay {
      if let tp = draftOverlay.takeProfitPrice?.doubleValue, tp > 0 {
        let y = CGFloat(metrics.priceToY(price: tp))
        if y >= top && y <= bottom {
          ChartLineTagView(
            text: "TP \(MarketsRepositoryKt.formatPrice(value: tp))", accent: CalovanColors.positive
          )
          .position(x: rightTagX, y: y)
        }
      }
      if let sl = draftOverlay.stopLossPrice?.doubleValue, sl > 0 {
        let y = CGFloat(metrics.priceToY(price: sl))
        if y >= top && y <= bottom {
          ChartLineTagView(
            text: "SL \(MarketsRepositoryKt.formatPrice(value: sl))", accent: CalovanColors.negative
          )
          .position(x: rightTagX, y: y)
        }
      }
      if let liq = draftOverlay.estLiquidationPrice?.doubleValue, liq > 0 {
        let y = CGFloat(metrics.priceToY(price: liq))
        if y >= top && y <= bottom {
          ChartLineTagView(
            text: "EST LIQ \(MarketsRepositoryKt.formatPrice(value: liq))",
            accent: CalovanColors.indicatorOrange
          )
          .position(x: leftTagX, y: y)
        }
      }
    }

    ForEach(marketAlerts.filter { $0.enabled && $0.targetPrice > 0 }, id: \.id) { alert in
      let y = CGFloat(metrics.priceToY(price: alert.targetPrice))
      if y >= top && y <= bottom {
        ChartLineTagView(
          text: "Alert \(MarketsRepositoryKt.formatPrice(value: alert.targetPrice))",
          accent: CalovanColors.indicatorOrange
        )
        .position(x: leftTagX, y: y)
      }
    }
  }

  private func pendingConfirmPill(edit: PendingChartLineEdit) -> some View {
    let label: String = {
      if edit.line is ChartEditableLinePositionTp {
        return "Move TP → \(MarketsRepositoryKt.formatPrice(value: edit.newPrice))"
      } else if edit.line is ChartEditableLinePositionSl {
        return "Move SL → \(MarketsRepositoryKt.formatPrice(value: edit.newPrice))"
      } else if let limitLine = edit.line as? ChartEditableLineLimitOrderLine {
        return
          "Move \(limitLine.order.isBuy ? "buy" : "sell") → \(MarketsRepositoryKt.formatPrice(value: edit.newPrice))"
      }
      return "Update → \(MarketsRepositoryKt.formatPrice(value: edit.newPrice))"
    }()

    return HStack(spacing: 10) {
      Text(label)
        .font(CalovanTypography.labelSmall)
        .foregroundStyle(CalovanColors.textPrimary)
        .lineLimit(1)
      Button("Cancel") {
        pendingEdit = nil
      }
      .font(CalovanTypography.labelSmall)
      .foregroundStyle(CalovanColors.textSecondary)
      .disabled(chartBusy)
      Button(chartBusy ? "Updating…" : "Confirm") {
        onConfirmPositionEdit(edit)
        pendingEdit = nil
      }
      .font(CalovanTypography.labelSmall)
      .foregroundStyle(chartBusy ? CalovanColors.textDisabled : CalovanColors.positive)
      .disabled(chartBusy)
    }
    .padding(.horizontal, 12)
    .padding(.vertical, 6)
    .background(CalovanColors.surface.opacity(0.96))
    .clipShape(Capsule())
    .overlay(Capsule().stroke(CalovanColors.borderDefault, lineWidth: 1))
    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
    .padding(.bottom, 10)
  }

  private func chartNoticePill(message: String) -> some View {
    Button(action: onDismissPositionNotice) {
      Text(message)
        .font(CalovanTypography.labelSmall)
        .foregroundStyle(CalovanColors.textPrimary)
        .lineLimit(1)
        .padding(.horizontal, 12)
        .padding(.vertical, 5)
        .background(CalovanColors.surface.opacity(0.95))
        .clipShape(Capsule())
        .overlay(Capsule().stroke(CalovanColors.borderDefault, lineWidth: 1))
    }
    .buttonStyle(.calovanPress)
    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
    .padding(.top, 6)
  }

  private func editableLineDragGesture(line: ChartEditableLine, metrics: ChartPlotMetrics)
    -> some Gesture
  {
    DragGesture(minimumDistance: 6, coordinateSpace: .local)
      .onChanged { value in
        if draggingLine == nil {
          draggingLine = line
          draggingPrice = line.currentPrice
          pendingEdit = nil
        }
        let startY = CGFloat(metrics.priceToY(price: line.currentPrice))
        let clampedY = min(
          CGFloat(metrics.bottom), max(CGFloat(metrics.top), startY + value.translation.height))
        let rawPrice = metrics.yToPrice(y: Float(clampedY))
        let levelPrices: [KotlinDouble] = (room?.drawings ?? []).compactMap { drawing in
          (drawing as? SyncedChartDrawingHorizontalLevel).map { KotlinDouble(double: $0.price) }
        }
        let snap = ChartGeometryKt.snapPriceToChartTarget(
          rawPrice: rawPrice,
          metrics: metrics,
          candles: candles,
          levelPrices: levelPrices,
          thresholdPx: 10,
          nearTimeMs: nil
        )
        if snap.snapped && snap.price != lastSnappedPrice {
          CalovanHaptics.selection()
        }
        lastSnappedPrice = snap.snapped ? snap.price : nil
        snapIndicator = snap.snapped ? snap : nil
        draggingPrice = snap.price
      }
      .onEnded { _ in
        let finalPrice = draggingPrice ?? line.currentPrice
        draggingLine = nil
        draggingPrice = nil
        snapIndicator = nil
        lastSnappedPrice = nil
        pendingEdit = PendingChartLineEdit(line: line, newPrice: finalPrice)
      }
  }

  private var restingLimitOrders: [OpenOrder] {
    marketOpenOrders.filter {
      !$0.isPositionTpSl && !$0.reduceOnly && ($0.price?.doubleValue ?? 0) > 0
    }
  }

  private func resolvedPositionTpPrice(_ pos: Position) -> Double? {
    if draggingLine is ChartEditableLinePositionTp, let draggingPrice { return draggingPrice }
    if pendingEdit?.line is ChartEditableLinePositionTp, let pendingEdit {
      return pendingEdit.newPrice
    }
    return pos.takeProfitTriggerPrice?.doubleValue
  }

  private func resolvedPositionSlPrice(_ pos: Position) -> Double? {
    if draggingLine is ChartEditableLinePositionSl, let draggingPrice { return draggingPrice }
    if pendingEdit?.line is ChartEditableLinePositionSl, let pendingEdit {
      return pendingEdit.newPrice
    }
    return pos.stopLossTriggerPrice?.doubleValue
  }

  private func resolvedLimitPrice(_ order: OpenOrder) -> Double {
    if let dragOrder = draggingLine as? ChartEditableLineLimitOrderLine,
      dragOrder.order.orderId == order.orderId,
      let draggingPrice
    {
      return draggingPrice
    }
    if let pendOrder = pendingEdit?.line as? ChartEditableLineLimitOrderLine,
      pendOrder.order.orderId == order.orderId,
      let pendingEdit
    {
      return pendingEdit.newPrice
    }
    return order.price?.doubleValue ?? 0
  }

  private func resolvedEditablePrice(for line: ChartEditableLine) -> Double {
    if let tp = line as? ChartEditableLinePositionTp {
      if draggingLine is ChartEditableLinePositionTp, let draggingPrice { return draggingPrice }
      if pendingEdit?.line is ChartEditableLinePositionTp, let pendingEdit {
        return pendingEdit.newPrice
      }
      return tp.currentPrice
    }
    if let sl = line as? ChartEditableLinePositionSl {
      if draggingLine is ChartEditableLinePositionSl, let draggingPrice { return draggingPrice }
      if pendingEdit?.line is ChartEditableLinePositionSl, let pendingEdit {
        return pendingEdit.newPrice
      }
      return sl.currentPrice
    }
    if let lim = line as? ChartEditableLineLimitOrderLine {
      return resolvedLimitPrice(lim.order)
    }
    return line.currentPrice
  }
}

private struct ChartLineTagView: View {
  let text: String
  let accent: Color

  var body: some View {
    Text(text)
      .font(CalovanTypography.labelSmall)
      .monospacedDigit()
      .foregroundStyle(accent)
      .lineLimit(1)
      .padding(.horizontal, 7)
      .padding(.vertical, 2)
      .background(CalovanColors.surface.opacity(0.92))
      .clipShape(Capsule())
      .overlay(Capsule().stroke(accent.opacity(0.55), lineWidth: 1))
  }
}
