import SharedLogic
import SwiftUI

struct TradeRoomDrawingCanvasView: View {
  let room: TradeRoomState
  let metrics: ChartPlotMetrics
  let selectedDrawingId: String?
  let markPrice: Double
  let plotSize: CGSize

  private let fibRatios: [Double] = [0.0, 0.236, 0.382, 0.5, 0.618, 0.786, 1.0]
  private let pillHeight: CGFloat = 22
  private let pillGap: CGFloat = 4
  private let pillTopMargin: CGFloat = 4
  private let sideInset: CGFloat = 12

  var body: some View {
    let chipLeftOffset: CGFloat = room.editingDrawings ? 56 : 12

    ZStack(alignment: .topLeading) {
      Canvas { context, _ in
        drawChartAnnotations(context: &context)
        drawSyncedPositions(context: &context)
        drawCallouts(context: &context)
        drawLaserPointers(context: &context)
      }
      .allowsHitTesting(false)

      laserLabelsLayer()
        .allowsHitTesting(false)

      positionSetupLabelsLayer(chipLeftOffset: chipLeftOffset)
        .allowsHitTesting(false)

      priceRangePillsLayer()
        .allowsHitTesting(false)

      syncedPositionChipsLayer(chipLeftOffset: chipLeftOffset)
        .allowsHitTesting(false)

      horizontalLevelPillsLayer()
        .allowsHitTesting(false)

      peerEditingLockBadgesLayer()
        .allowsHitTesting(false)
    }
    .animation(.easeOut(duration: 0.18), value: room.editingDrawings)
  }

  private func drawChartAnnotations(context: inout GraphicsContext) {
    let handleRadius: CGFloat = 5.5
    let dashStyle = StrokeStyle(lineWidth: 1.75, dash: [5, 4])
    let thinDashStyle = StrokeStyle(lineWidth: 1.25, dash: [5, 4])
    let fibDashStyle = StrokeStyle(lineWidth: 1.25, dash: [4, 4])
    let left = CGFloat(metrics.left)
    let right = CGFloat(metrics.right)
    let top = CGFloat(metrics.top)
    let bottom = CGFloat(metrics.bottom)

    for drawing in room.drawings {
      let showHandles =
        room.canEditDrawings && (room.editingDrawings || drawing.id == selectedDrawingId)

      if let setup = drawing as? SyncedChartDrawingPositionSetup {
        let rawStart = CGFloat(metrics.timeToX(timeMs: setup.startTimeMs))
        let rawEnd = CGFloat(metrics.timeToX(timeMs: setup.endTimeMs))
        let leftX = min(rawStart, rawEnd)
        let rightX = max(max(rawStart, rawEnd), leftX + 36)
        if rightX < left - 8 || leftX > right + 8 { continue }

        let yEntry = CGFloat(metrics.priceToY(price: setup.entryPrice))
        let yTarget = CGFloat(metrics.priceToY(price: setup.targetPrice))
        let yStop = CGFloat(metrics.priceToY(price: setup.stopPrice))

        let rewardTop = min(yEntry, yTarget)
        let rewardBottom = max(yEntry, yTarget)
        let rewardRect = CGRect(
          x: leftX,
          y: rewardTop,
          width: rightX - leftX,
          height: max(1, rewardBottom - rewardTop)
        )
        let rewardGradient = Gradient(
          colors: yTarget <= yEntry
            ? [FlareColors.positive.opacity(0.22), FlareColors.positive.opacity(0.05)]
            : [FlareColors.positive.opacity(0.05), FlareColors.positive.opacity(0.22)]
        )
        context.fill(
          Path(rewardRect),
          with: .linearGradient(
            rewardGradient,
            startPoint: CGPoint(x: leftX, y: rewardTop),
            endPoint: CGPoint(x: leftX, y: max(rewardBottom, rewardTop + 1))
          )
        )

        let riskTop = min(yEntry, yStop)
        let riskBottom = max(yEntry, yStop)
        let riskRect = CGRect(
          x: leftX,
          y: riskTop,
          width: rightX - leftX,
          height: max(1, riskBottom - riskTop)
        )
        let riskGradient = Gradient(
          colors: yStop >= yEntry
            ? [FlareColors.negative.opacity(0.05), FlareColors.negative.opacity(0.22)]
            : [FlareColors.negative.opacity(0.22), FlareColors.negative.opacity(0.05)]
        )
        context.fill(
          Path(riskRect),
          with: .linearGradient(
            riskGradient,
            startPoint: CGPoint(x: leftX, y: riskTop),
            endPoint: CGPoint(x: leftX, y: max(riskBottom, riskTop + 1))
          )
        )

        strokeSegment(
          context: &context,
          from: CGPoint(x: leftX, y: yTarget),
          to: CGPoint(x: rightX, y: yTarget),
          color: FlareColors.positive,
          style: thinDashStyle
        )
        strokeSegment(
          context: &context,
          from: CGPoint(x: leftX, y: yStop),
          to: CGPoint(x: rightX, y: yStop),
          color: FlareColors.negative,
          style: thinDashStyle
        )
        strokeSegment(
          context: &context,
          from: CGPoint(x: leftX, y: yEntry),
          to: CGPoint(x: rightX, y: yEntry),
          color: setup.isLong ? FlareColors.positive : FlareColors.negative,
          style: StrokeStyle(lineWidth: 1.75)
        )

        if showHandles {
          let midX = (leftX + rightX) / 2
          drawHandle(
            &context, center: CGPoint(x: midX, y: yTarget), radius: handleRadius,
            color: FlareColors.positive)
          drawHandle(
            &context, center: CGPoint(x: midX, y: yStop), radius: handleRadius,
            color: FlareColors.negative)
          drawHandle(
            &context, center: CGPoint(x: leftX, y: yEntry), radius: handleRadius,
            color: FlareColors.indicatorCyan)
          drawHandle(
            &context, center: CGPoint(x: rightX, y: yEntry), radius: handleRadius,
            color: FlareColors.indicatorCyan)
        }
      } else if let level = drawing as? SyncedChartDrawingHorizontalLevel {
        let y = CGFloat(metrics.priceToY(price: level.price))
        if y >= top - 4 && y <= bottom + 4 {
          strokeSegment(
            context: &context,
            from: CGPoint(x: left, y: y),
            to: CGPoint(x: right, y: y),
            color: FlareColors.indicatorCyan.opacity(0.9),
            style: dashStyle
          )
          if showHandles {
            let hx = max(left + 20, right - sideInset * 2)
            drawHandle(
              &context, center: CGPoint(x: hx, y: y), radius: handleRadius,
              color: FlareColors.indicatorCyan)
          }
        }
      } else if let trend = drawing as? SyncedChartDrawingTrendLine {
        let start = CGPoint(
          x: CGFloat(metrics.timeToX(timeMs: trend.startTimeMs)),
          y: CGFloat(metrics.priceToY(price: trend.startPrice)))
        let end = CGPoint(
          x: CGFloat(metrics.timeToX(timeMs: trend.endTimeMs)),
          y: CGFloat(metrics.priceToY(price: trend.endPrice)))
        strokeSegment(
          context: &context,
          from: start,
          to: end,
          color: FlareColors.indicatorCyan,
          style: StrokeStyle(lineWidth: 1.75, lineCap: .round)
        )
        if showHandles {
          drawHandle(
            &context, center: start, radius: handleRadius, color: FlareColors.indicatorCyan)
          drawHandle(&context, center: end, radius: handleRadius, color: FlareColors.indicatorCyan)
        }
      } else if let rect = drawing as? SyncedChartDrawingRectangle {
        let sx = CGFloat(metrics.timeToX(timeMs: rect.startTimeMs))
        let sy = CGFloat(metrics.priceToY(price: rect.startPrice))
        let ex = CGFloat(metrics.timeToX(timeMs: rect.endTimeMs))
        let ey = CGFloat(metrics.priceToY(price: rect.endPrice))
        let frame = CGRect(
          x: min(sx, ex),
          y: min(sy, ey),
          width: max(1, abs(ex - sx)),
          height: max(1, abs(ey - sy))
        )
        let path = Path(frame)
        context.fill(path, with: .color(FlareColors.indicatorCyan.opacity(0.12)))
        context.stroke(path, with: .color(FlareColors.indicatorCyan.opacity(0.8)), lineWidth: 1.25)
        if showHandles {
          drawHandle(
            &context, center: CGPoint(x: sx, y: sy), radius: handleRadius,
            color: FlareColors.indicatorCyan)
          drawHandle(
            &context, center: CGPoint(x: ex, y: ey), radius: handleRadius,
            color: FlareColors.indicatorCyan)
        }
      } else if let fib = drawing as? SyncedChartDrawingFibRetracement {
        let sx = CGFloat(metrics.timeToX(timeMs: fib.startTimeMs))
        let sy = CGFloat(metrics.priceToY(price: fib.startPrice))
        let ex = CGFloat(metrics.timeToX(timeMs: fib.endTimeMs))
        let ey = CGFloat(metrics.priceToY(price: fib.endPrice))
        let leftX = min(sx, ex)
        let rightX = max(leftX + 28, max(sx, ex))

        let yHalf = sy + (ey - sy) * 0.5
        let yGolden = sy + (ey - sy) * 0.618
        let pocketRect = CGRect(
          x: leftX,
          y: min(yHalf, yGolden),
          width: rightX - leftX,
          height: max(1, abs(yGolden - yHalf))
        )
        context.fill(Path(pocketRect), with: .color(FlareColors.warning.opacity(0.09)))

        for ratio in fibRatios {
          let y = sy + (ey - sy) * CGFloat(ratio)
          let color: Color =
            switch ratio {
            case 0.5, 0.618: FlareColors.warning.opacity(0.85)
            case 0.0, 1.0: FlareColors.textSecondary.opacity(0.8)
            default: FlareColors.indicatorCyan.opacity(0.65)
            }
          strokeSegment(
            context: &context,
            from: CGPoint(x: leftX, y: y),
            to: CGPoint(x: rightX, y: y),
            color: color,
            style: (ratio == 0.0 || ratio == 1.0) ? StrokeStyle(lineWidth: 1.25) : fibDashStyle
          )
        }

        if showHandles {
          drawHandle(
            &context, center: CGPoint(x: sx, y: sy), radius: handleRadius,
            color: FlareColors.indicatorCyan)
          drawHandle(
            &context, center: CGPoint(x: ex, y: ey), radius: handleRadius,
            color: FlareColors.indicatorCyan)
        }
      } else if let range = drawing as? SyncedChartDrawingPriceRange {
        let sx = CGFloat(metrics.timeToX(timeMs: range.startTimeMs))
        let sy = CGFloat(metrics.priceToY(price: range.startPrice))
        let ex = CGFloat(metrics.timeToX(timeMs: range.endTimeMs))
        let ey = CGFloat(metrics.priceToY(price: range.endPrice))
        let tint = range.endPrice >= range.startPrice ? FlareColors.positive : FlareColors.negative
        let frame = CGRect(
          x: min(sx, ex),
          y: min(sy, ey),
          width: max(1, abs(ex - sx)),
          height: max(1, abs(ey - sy))
        )
        context.fill(Path(frame), with: .color(tint.opacity(0.11)))
        strokeSegment(
          context: &context,
          from: CGPoint(x: frame.minX, y: sy),
          to: CGPoint(x: frame.maxX, y: sy),
          color: tint.opacity(0.7),
          style: StrokeStyle(lineWidth: 1.25)
        )
        strokeSegment(
          context: &context,
          from: CGPoint(x: frame.minX, y: ey),
          to: CGPoint(x: frame.maxX, y: ey),
          color: tint.opacity(0.7),
          style: StrokeStyle(lineWidth: 1.25)
        )
        strokeSegment(
          context: &context,
          from: CGPoint(x: frame.midX, y: sy),
          to: CGPoint(x: frame.midX, y: ey),
          color: tint,
          style: StrokeStyle(lineWidth: 1.25)
        )
        if showHandles {
          drawHandle(&context, center: CGPoint(x: sx, y: sy), radius: handleRadius, color: tint)
          drawHandle(&context, center: CGPoint(x: ex, y: ey), radius: handleRadius, color: tint)
        }
      }
    }
  }

  private func drawSyncedPositions(context: inout GraphicsContext) {
    let left = CGFloat(metrics.left)
    let right = CGFloat(metrics.right)
    let top = CGFloat(metrics.top)
    let bottom = CGFloat(metrics.bottom)
    let style = StrokeStyle(lineWidth: 1.25, dash: [3, 4])

    for pos in room.positions {
      let y = CGFloat(metrics.priceToY(price: pos.entryPrice))
      guard y >= top - 2 && y <= bottom + 2 else { continue }
      let color = (pos.isLong ? FlareColors.positive : FlareColors.negative).opacity(0.55)
      strokeSegment(
        context: &context,
        from: CGPoint(x: left, y: y),
        to: CGPoint(x: right, y: y),
        color: color,
        style: style
      )
    }
  }

  private func drawCallouts(context: inout GraphicsContext) {
    let r: CGFloat = 5.5
    let left = CGFloat(metrics.left) - r
    let right = CGFloat(metrics.right) + r
    let top = CGFloat(metrics.top) - r
    let bottom = CGFloat(metrics.bottom) + r

    for callout in room.tradeCallouts where callout.createdAtMs > 0 {
      let cx = CGFloat(metrics.timeToX(timeMs: callout.createdAtMs))
      let cy = CGFloat(metrics.priceToY(price: callout.price))
      guard cx >= left && cx <= right && cy >= top && cy <= bottom else { continue }

      let tint = callout.isLong ? FlareColors.positive : FlareColors.negative
      let halo = CGRect(x: cx - r * 1.9, y: cy - r * 1.9, width: r * 3.8, height: r * 3.8)
      context.fill(Path(ellipseIn: halo), with: .color(tint.opacity(0.24)))

      var diamond = Path()
      diamond.move(to: CGPoint(x: cx, y: cy - r))
      diamond.addLine(to: CGPoint(x: cx + r, y: cy))
      diamond.addLine(to: CGPoint(x: cx, y: cy + r))
      diamond.addLine(to: CGPoint(x: cx - r, y: cy))
      diamond.closeSubpath()
      context.fill(diamond, with: .color(tint))
    }
  }

  private func drawLaserPointers(context: inout GraphicsContext) {
    let left = CGFloat(metrics.left) - 12
    let right = CGFloat(metrics.right) + 12
    let top = CGFloat(metrics.top) - 12
    let bottom = CGFloat(metrics.bottom) + 12

    for pointer in room.laserPointers.values {
      let px = CGFloat(metrics.timeToX(timeMs: pointer.timeMs))
      let py = CGFloat(metrics.priceToY(price: pointer.price))
      guard px >= left && px <= right && py >= top && py <= bottom else { continue }

      context.fill(
        Path(ellipseIn: CGRect(x: px - 14, y: py - 14, width: 28, height: 28)),
        with: .color(FlareColors.indicatorCyan.opacity(0.22))
      )
      context.stroke(
        Path(ellipseIn: CGRect(x: px - 7, y: py - 7, width: 14, height: 14)),
        with: .color(FlareColors.indicatorCyan.opacity(0.65)),
        lineWidth: 1.25
      )
      context.fill(
        Path(ellipseIn: CGRect(x: px - 3.5, y: py - 3.5, width: 7, height: 7)),
        with: .color(FlareColors.indicatorCyan)
      )
    }
  }

  @ViewBuilder
  private func laserLabelsLayer() -> some View {
    let pointers = Array(room.laserPointers.values).filter { pointer in
      pointer.participantId != room.participantId
        && !(pointer.displayName?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
    }
    ForEach(pointers, id: \.participantId) { pointer in
      let px = CGFloat(metrics.timeToX(timeMs: pointer.timeMs))
      let py = CGFloat(metrics.priceToY(price: pointer.price))
      if px >= CGFloat(metrics.left) && px <= CGFloat(metrics.right) && py >= CGFloat(metrics.top)
        && py <= CGFloat(metrics.bottom),
        let label = pointer.displayName
      {
        Text(label)
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.indicatorCyan)
          .lineLimit(1)
          .padding(.horizontal, 6)
          .padding(.vertical, 2)
          .background(FlareColors.surface.opacity(0.92))
          .clipShape(Capsule())
          .overlay(Capsule().stroke(FlareColors.indicatorCyan.opacity(0.5), lineWidth: 1))
          .offset(x: px + 10, y: max(0, py - 10))
      }
    }
  }

  @ViewBuilder
  private func positionSetupLabelsLayer(chipLeftOffset: CGFloat) -> some View {
    let setups = room.drawings.compactMap { $0 as? SyncedChartDrawingPositionSetup }
    let labelHeight: CGFloat = 18
    let maxW = max(1, plotSize.width)
    let maxH = max(1, plotSize.height)
    let minTop = CGFloat(metrics.top) - labelHeight
    let maxBottom = CGFloat(metrics.bottom) + labelHeight

    ForEach(setups, id: \.id) { setup in
      let rawStart = CGFloat(metrics.timeToX(timeMs: setup.startTimeMs))
      let rawEnd = CGFloat(metrics.timeToX(timeMs: setup.endTimeMs))
      let leftX = min(rawStart, rawEnd)
      let rightX = max(max(rawStart, rawEnd), leftX + 36)
      let yEntry = CGFloat(metrics.priceToY(price: setup.entryPrice))
      let yTarget = CGFloat(metrics.priceToY(price: setup.targetPrice))
      let yStop = CGFloat(metrics.priceToY(price: setup.stopPrice))
      let minY = min(yEntry, min(yTarget, yStop))
      let maxY = max(yEntry, max(yTarget, yStop))

      if RoomDrawingGeometryKt.isRectVisibleInPlot(
        leftX: Float(leftX),
        rightX: Float(rightX),
        minY: Float(minY),
        maxY: Float(maxY),
        metrics: metrics,
        minVisibleWidthPx: 24
      ) {
        let minLeft = room.editingDrawings ? chipLeftOffset : sideInset
        let labelX = min(max(leftX, minLeft), max(sideInset, maxW - 170))
        let maxLabelY = max(0, maxH - labelHeight - pillTopMargin)
        let targetLabelY = min(
          max(yTarget <= yEntry ? yTarget - labelHeight - 2 : yTarget + 2, pillTopMargin), maxLabelY
        )
        let stopLabelY = min(
          max(yStop >= yEntry ? yStop + 2 : yStop - labelHeight - 2, pillTopMargin), maxLabelY)

        if yTarget >= minTop && yTarget <= maxBottom {
          Text(
            "Target \(MarketsRepositoryKt.formatPrice(value: setup.targetPrice)) (\(formatSignedPercent(setup.targetPercent)))"
          )
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.positive)
          .lineLimit(1)
          .offset(x: labelX, y: targetLabelY)
        }

        if yEntry >= minTop && yEntry <= maxBottom {
          let xRight = min(max(rightX - 110, labelX), max(labelX, maxW - 116))
          let entryY = min(max(yEntry - labelHeight - 2, pillTopMargin), maxLabelY)
          Text("Entry \(MarketsRepositoryKt.formatPrice(value: setup.entryPrice))")
            .font(FlareTypography.labelSmall)
            .foregroundStyle(setup.isLong ? FlareColors.positive : FlareColors.negative)
            .lineLimit(1)
            .offset(x: xRight, y: entryY)
        }

        if yStop >= minTop && yStop <= maxBottom {
          Text(
            "Stop \(MarketsRepositoryKt.formatPrice(value: setup.stopPrice)) (\(formatSignedPercent(setup.stopPercent)))"
          )
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.negative)
          .lineLimit(1)
          .offset(x: labelX, y: stopLabelY)
        }
      }
    }
  }

  @ViewBuilder
  private func priceRangePillsLayer() -> some View {
    let ranges = room.drawings.compactMap { $0 as? SyncedChartDrawingPriceRange }
    let maxW = max(1, plotSize.width)
    let maxH = max(1, plotSize.height)

    ForEach(ranges, id: \.id) { range in
      let sx = CGFloat(metrics.timeToX(timeMs: range.startTimeMs))
      let sy = CGFloat(metrics.priceToY(price: range.startPrice))
      let ex = CGFloat(metrics.timeToX(timeMs: range.endTimeMs))
      let ey = CGFloat(metrics.priceToY(price: range.endPrice))
      if RoomDrawingGeometryKt.isRectVisibleInPlot(
        leftX: Float(min(sx, ex)),
        rightX: Float(max(sx, ex)),
        minY: Float(min(sy, ey)),
        maxY: Float(max(sy, ey)),
        metrics: metrics,
        minVisibleWidthPx: 0
      ) {
        let delta = range.endPrice - range.startPrice
        let pct = range.startPrice > 0 ? (delta / range.startPrice) * 100.0 : 0.0
        let tint = delta >= 0 ? FlareColors.positive : FlareColors.negative
        let centerX = min(max((sx + ex) / 2, 56), max(56, maxW - 80))
        let labelY = min(
          max((sy + ey) / 2 - pillHeight / 2, pillTopMargin),
          max(0, maxH - pillHeight - pillTopMargin))

        Text(formatSignedPercent(pct))
          .font(FlareTypography.labelSmall.weight(.semibold))
          .monospacedDigit()
          .foregroundStyle(tint)
          .padding(.horizontal, 7)
          .padding(.vertical, 2)
          .background(FlareColors.surface.opacity(0.94))
          .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
          .overlay(
            RoundedRectangle(cornerRadius: 8, style: .continuous)
              .stroke(tint.opacity(0.55), lineWidth: 1)
          )
          .offset(x: centerX - 52, y: labelY)
      }
    }
  }

  @ViewBuilder
  private func syncedPositionChipsLayer(chipLeftOffset: CGFloat) -> some View {
    let layoutPositions = computeDeoverlappedPositions()
    ForEach(layoutPositions, id: \.position.id) { item in
      SyncedPositionChipView(position: item.position, markPrice: markPrice)
        .offset(x: chipLeftOffset, y: item.y)
    }
  }

  private func computeDeoverlappedPositions() -> [(position: SyncedRoomPosition, y: CGFloat)] {
    let maxH = max(1, plotSize.height)
    let maxAllowedY = max(pillTopMargin, maxH - pillHeight - pillTopMargin)
    var placed: [CGFloat] = []
    var result: [(SyncedRoomPosition, CGFloat)] = []

    for pos in room.positions {
      let ideal = CGFloat(metrics.priceToY(price: pos.entryPrice)) - pillHeight / 2
      var y = min(max(ideal, pillTopMargin), maxAllowedY)
      while placed.contains(where: { abs($0 - y) < pillHeight + pillGap }) {
        let shiftedDown = y + pillHeight + pillGap
        if shiftedDown + pillHeight <= maxH - pillTopMargin {
          y = shiftedDown
        } else {
          y = max(pillTopMargin, y - pillHeight - pillGap)
        }
        if placed.contains(where: { abs($0 - y) < pillHeight + pillGap }) { break }
      }
      placed.append(y)
      result.append((pos, y))
    }
    return result
  }

  @ViewBuilder
  private func horizontalLevelPillsLayer() -> some View {
    let levels = room.drawings.compactMap { $0 as? SyncedChartDrawingHorizontalLevel }
    let top = CGFloat(metrics.top) - 4
    let bottom = CGFloat(metrics.bottom) + 4
    let maxH = max(1, plotSize.height)

    ForEach(levels, id: \.id) { level in
      let rawY = CGFloat(metrics.priceToY(price: level.price))
      if rawY >= top && rawY <= bottom {
        let pillY = min(
          max(rawY - pillHeight / 2, pillTopMargin),
          max(pillTopMargin, maxH - pillHeight - pillTopMargin)
        )
        HStack {
          Spacer()
          Text(MarketsRepositoryKt.formatPrice(value: level.price))
            .font(FlareTypography.labelSmall)
            .monospacedDigit()
            .foregroundStyle(FlareColors.indicatorCyan)
            .padding(.horizontal, 7)
            .padding(.vertical, 2)
            .background(FlareColors.surface.opacity(0.94))
            .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
            .overlay(
              RoundedRectangle(cornerRadius: 8, style: .continuous)
                .stroke(FlareColors.indicatorCyan.opacity(0.55), lineWidth: 1)
            )
            .padding(.trailing, sideInset)
        }
        .offset(y: pillY)
      }
    }
  }

  @ViewBuilder
  private func peerEditingLockBadgesLayer() -> some View {
    let locks = Array(room.editingLocks).filter { $0.value != room.participantId }
    ForEach(locks, id: \.key) { drawingId, peerId in
      if let peer = room.participants.first(where: { $0.id == peerId }),
        let drawing = room.drawings.first(where: { $0.id == drawingId }),
        let anchor = drawingBadgeAnchor(drawing: drawing)
      {
        if anchor.x >= CGFloat(metrics.left) && anchor.x <= CGFloat(metrics.right)
          && anchor.y >= CGFloat(metrics.top) && anchor.y <= CGFloat(metrics.bottom)
        {
          RoomAvatarView(participant: peer, size: 16, ringColor: FlareColors.indicatorCyan)
            .offset(x: anchor.x - 8, y: max(4, anchor.y - 20))
        }
      }
    }
  }

  private func drawingBadgeAnchor(drawing: SyncedChartDrawing) -> CGPoint? {
    if let level = drawing as? SyncedChartDrawingHorizontalLevel {
      return CGPoint(
        x: CGFloat(metrics.right) - 64, y: CGFloat(metrics.priceToY(price: level.price)))
    } else if let setup = drawing as? SyncedChartDrawingPositionSetup {
      let x = max(
        CGFloat(metrics.timeToX(timeMs: setup.startTimeMs)),
        CGFloat(metrics.timeToX(timeMs: setup.endTimeMs)))
      let y = CGFloat(
        metrics.priceToY(price: max(setup.entryPrice, max(setup.targetPrice, setup.stopPrice))))
      return CGPoint(x: x, y: y)
    } else if let trend = drawing as? SyncedChartDrawingTrendLine {
      return CGPoint(
        x: CGFloat(metrics.timeToX(timeMs: trend.endTimeMs)),
        y: CGFloat(metrics.priceToY(price: trend.endPrice)))
    } else if let rect = drawing as? SyncedChartDrawingRectangle {
      let x = max(
        CGFloat(metrics.timeToX(timeMs: rect.startTimeMs)),
        CGFloat(metrics.timeToX(timeMs: rect.endTimeMs)))
      let y = CGFloat(metrics.priceToY(price: max(rect.startPrice, rect.endPrice)))
      return CGPoint(x: x, y: y)
    } else if let fib = drawing as? SyncedChartDrawingFibRetracement {
      let x = max(
        CGFloat(metrics.timeToX(timeMs: fib.startTimeMs)),
        CGFloat(metrics.timeToX(timeMs: fib.endTimeMs)))
      let y = CGFloat(metrics.priceToY(price: max(fib.startPrice, fib.endPrice)))
      return CGPoint(x: x, y: y)
    } else if let range = drawing as? SyncedChartDrawingPriceRange {
      let x = max(
        CGFloat(metrics.timeToX(timeMs: range.startTimeMs)),
        CGFloat(metrics.timeToX(timeMs: range.endTimeMs)))
      let y = CGFloat(metrics.priceToY(price: max(range.startPrice, range.endPrice)))
      return CGPoint(x: x, y: y)
    }
    return nil
  }

  private func strokeSegment(
    context: inout GraphicsContext,
    from: CGPoint,
    to: CGPoint,
    color: Color,
    style: StrokeStyle
  ) {
    var path = Path()
    path.move(to: from)
    path.addLine(to: to)
    context.stroke(path, with: .color(color), style: style)
  }

  private func drawHandle(
    _ context: inout GraphicsContext, center: CGPoint, radius: CGFloat, color: Color
  ) {
    let haloR = radius * 2.1
    context.fill(
      Path(
        ellipseIn: CGRect(
          x: center.x - haloR, y: center.y - haloR, width: haloR * 2, height: haloR * 2)),
      with: .color(color.opacity(0.22))
    )
    let circle = Path(
      ellipseIn: CGRect(
        x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2))
    context.fill(circle, with: .color(color))
    context.stroke(circle, with: .color(FlareColors.canvas), lineWidth: 2)
  }
}

private struct SyncedPositionChipView: View {
  let position: SyncedRoomPosition
  let markPrice: Double

  var body: some View {
    let accent = position.isLong ? FlareColors.positive : FlareColors.negative
    let sideText = position.isLong ? "L" : "S"
    let sizeSuffix =
      position.sizeLabel.flatMap {
        $0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : " · \($0)"
      } ?? ""
    let roeValue =
      (TradeRoomModelsKt.computePositionRoePercent(position: position, markPrice: markPrice)
      ?? position.roePercent)?.doubleValue
    let roeSuffix = roeValue.map { " · \(formatSignedPercent($0))" } ?? ""
    let avatarParticipant = RoomParticipant(
      id: position.participantId,
      avatarSeed: position.avatarSeed,
      avatarUrl: nil,
      displayName: nil,
      venue: nil,
      isHost: false
    )

    HStack(spacing: 5) {
      RoomAvatarView(participant: avatarParticipant, size: 14, ringColor: FlareColors.surface)
      Text(
        "\(sideText) \(position.leverage)× · \(MarketsRepositoryKt.formatPrice(value: position.entryPrice))\(sizeSuffix)\(roeSuffix)"
      )
      .font(FlareTypography.labelSmall.weight(.semibold))
      .monospacedDigit()
      .foregroundStyle(accent)
      .lineLimit(1)
    }
    .frame(height: 22)
    .padding(.leading, 3)
    .padding(.trailing, 8)
    .background(FlareColors.surface.opacity(0.92))
    .clipShape(Capsule())
    .overlay(Capsule().stroke(accent.opacity(0.55), lineWidth: 1))
  }
}

func formatSignedPercent(_ value: Double) -> String {
  let sign = value >= 0 ? "+" : "−"
  return "\(sign)\(MarketsRepositoryKt.formatQuantity(value: abs(value), decimals: 2))%"
}
