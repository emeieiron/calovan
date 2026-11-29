import SharedLogic
import SwiftUI

struct RoomDrawingToolRailView: View {
  let activeTool: ChartDrawTool
  let canUndo: Bool
  let onSelectTool: (ChartDrawTool) -> Void
  let onUndo: () -> Void
  let onDone: () -> Void

  private static let tools: [(tool: ChartDrawTool, icon: String, label: String)] = [
    (.pointer, "cursorarrow.rays", "Laser pointer tool"),
    (.trendLine, "line.diagonal", "Trendline tool"),
    (.positionSetup, "arrow.up.and.down.square", "Position setup tool"),
    (.rectangle, "rectangle", "Rectangle tool"),
    (.level, "minus", "Level tool"),
    (.fibRetracement, "line.3.horizontal", "Fibonacci tool"),
    (.priceRange, "arrow.up.and.down", "Price range tool"),
  ]

  var body: some View {
    ScrollView(showsIndicators: false) {
      VStack(spacing: 4) {
        ForEach(Self.tools, id: \.tool) { item in
          let selected = item.tool == activeTool
          Button {
            FlareHaptics.selection()
            onSelectTool(item.tool)
          } label: {
            Image(systemName: item.icon)
              .font(.system(size: 13, weight: .semibold))
              .foregroundStyle(selected ? FlareColors.indicatorCyan : FlareColors.textSecondary)
              .frame(width: 26, height: 26)
              .background(selected ? FlareColors.elevated : Color.clear)
              .clipShape(Circle())
              .overlay {
                if selected {
                  Circle().stroke(FlareColors.indicatorCyan.opacity(0.5), lineWidth: 1)
                }
              }
          }
          .buttonStyle(.plain)
          .accessibilityLabel(item.label)
        }

        Divider()
          .overlay(FlareColors.borderSubtle)
          .padding(.horizontal, 7)
          .padding(.vertical, 1)

        Button(action: onUndo) {
          Image(systemName: "arrow.uturn.backward")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(canUndo ? FlareColors.textPrimary : FlareColors.textDisabled)
            .frame(width: 26, height: 26)
            .clipShape(Circle())
        }
        .buttonStyle(.plain)
        .disabled(!canUndo)
        .accessibilityLabel("Undo drawing")

        Button(action: onDone) {
          Image(systemName: "checkmark")
            .font(.system(size: 13, weight: .bold))
            .foregroundStyle(FlareColors.canvas)
            .frame(width: 26, height: 26)
            .background(FlareColors.positive)
            .clipShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Done drawing")
      }
      .padding(.vertical, 5)
    }
    .frame(width: 36)
    .frame(maxHeight: 290)
    .fixedSize(horizontal: false, vertical: true)
    .background(FlareColors.surface.opacity(0.94))
    .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    .overlay(
      RoundedRectangle(cornerRadius: 18, style: .continuous)
        .stroke(FlareColors.borderDefault, lineWidth: 1)
    )
  }
}

struct TradeRoomOverlayView: View {
  let room: TradeRoomState
  let window: TradeChartWindow
  let candles: [Candle]
  let markPrice: Double
  let showTradeActions: Bool
  @Binding var selectedDrawingId: String?
  let onIntent: (TradeIntent) -> Void
  let onUsePositionSetup: (SyncedChartDrawingPositionSetup) -> Void
  let onSharePositionSetup: (SyncedChartDrawingPositionSetup) -> Void
  let onCreateAlertAtPrice: (Double) -> Void

  @State private var activeTarget: DragTarget? = nil
  @State private var wasAlreadySelectedOnDragStart = false
  @State private var dragStartPoint: CGPoint? = nil
  @State private var dragMoved = false
  @State private var dragStartedFromEditCreate = false
  @State private var pointerSamples: [PointerSample] = []
  @State private var lastSnapPrice: Double? = nil
  @State private var reactionsExpanded = false

  private let handleHitRadius: Float = 28
  private let bodyHitRadius: Float = 18
  private let snapThresholdPx: Float = 10
  private let minSetupWidthPx: Float = 36
  private let createDragThreshold: CGFloat = 8
  private let flingMinVelocity: Float = 900
  private let flingMinDistance: Float = 48

  var body: some View {
    GeometryReader { geo in
      let size = geo.size

      ZStack {
        if let metrics = window.plotMetrics {
          TradeRoomDrawingCanvasView(
            room: room,
            metrics: metrics,
            selectedDrawingId: selectedDrawingId,
            markPrice: markPrice,
            plotSize: size
          )

          if room.editingDrawings {
            editModeGestureLayer(metrics: metrics)
          } else {
            passiveDrawingHitTargetsLayer(metrics: metrics)
          }

          offscreenAndActionHUD(metrics: metrics)
        }

        if room.editingDrawings {
          HStack {
            RoomDrawingToolRailView(
              activeTool: room.activeTool,
              canUndo: room.canUndo,
              onSelectTool: { onIntent(TradeIntentSelectRoomDrawTool(tool: $0)) },
              onUndo: { onIntent(TradeIntentUndoRoomDrawing.shared) },
              onDone: { onIntent(TradeIntentSetRoomDrawingEdit(editing: false)) }
            )
            .padding(.leading, 10)
            Spacer()
          }
          .transition(.opacity.combined(with: .move(edge: .leading)))
        }
      }
      .animation(.easeOut(duration: 0.16), value: room.editingDrawings)
      .onChange(of: room.roomId) { _, _ in
        selectedDrawingId = nil
        reactionsExpanded = false
        resetGestureState()
      }
    }
  }

  // MARK: - Edit-mode full-plot gesture capture (drawing creation + laser pointer)

  @ViewBuilder
  private func editModeGestureLayer(metrics: ChartPlotMetrics) -> some View {
    Color.clear
      .contentShape(Rectangle())
      .gesture(
        DragGesture(minimumDistance: 0)
          .onChanged { value in
            if room.activeTool == .pointer {
              let timeMs = metrics.xToTimeMs(x: Float(value.location.x))
              let clampedY = min(max(Float(value.location.y), metrics.top), metrics.bottom)
              let price = metrics.yToPrice(y: clampedY)
              onIntent(
                TradeIntentMoveRoomLaserPointer(
                  timeMs: KotlinLong(value: timeMs),
                  price: KotlinDouble(double: price)
                ))
              return
            }

            guard room.canEditDrawings else { return }

            if dragStartPoint == nil {
              beginEditGesture(at: value.startLocation, metrics: metrics)
            }

            updateEditGesture(to: value.location, metrics: metrics)
          }
          .onEnded { value in
            if room.activeTool == .pointer {
              onIntent(TradeIntentMoveRoomLaserPointer(timeMs: nil, price: nil))
              resetGestureState()
              return
            }

            guard room.canEditDrawings else {
              resetGestureState()
              return
            }

            endEditGesture(at: value.location, metrics: metrics)
          }
      )
  }

  private func beginEditGesture(at start: CGPoint, metrics: ChartPlotMetrics) {
    dragStartPoint = start
    dragMoved = false
    lastSnapPrice = nil
    pointerSamples = [PointerSample(timeMs: currentUnixMs(), position: start.chartPoint)]

    if let hit = RoomDrawingGeometryKt.findDrawingTarget(
      drawings: room.drawings,
      metrics: metrics,
      pointer: start.chartPoint,
      handleHitRadiusPx: handleHitRadius,
      bodyHitRadiusPx: bodyHitRadius,
      minSetupWidthPx: minSetupWidthPx
    ) {
      wasAlreadySelectedOnDragStart = (hit.drawing.id == selectedDrawingId)
      selectedDrawingId = hit.drawing.id
      activeTarget = hit
      dragStartedFromEditCreate = false
      onIntent(
        TradeIntentBeginRoomDrawingDrag(drawingId: hit.drawing.id, initialSnapshot: hit.drawing))
    } else {
      wasAlreadySelectedOnDragStart = false
      activeTarget = nil
      dragStartedFromEditCreate = true
    }
  }

  private func updateEditGesture(to location: CGPoint, metrics: ChartPlotMetrics) {
    guard let start = dragStartPoint else { return }
    let dist = hypot(location.x - start.x, location.y - start.y)
    let nowMs = currentUnixMs()
    if let last = pointerSamples.last,
      Float(location.x) != last.position.x || Float(location.y) != last.position.y
    {
      pointerSamples.append(PointerSample(timeMs: nowMs, position: location.chartPoint))
    }

    if activeTarget == nil && dragStartedFromEditCreate && dist > createDragThreshold {
      let created = RoomDrawingGeometryKt.createDraftTarget(
        tool: room.activeTool,
        metrics: metrics,
        start: start.chartPoint,
        authorId: room.participantId.isEmpty ? "self" : room.participantId
      )
      activeTarget = created
      selectedDrawingId = created.drawing.id
      onIntent(TradeIntentBeginRoomDrawingDrag(drawingId: created.drawing.id, initialSnapshot: nil))
      onIntent(TradeIntentUpsertRoomDrawing(drawing: created.drawing, recordUndo: false))
    }

    if let currentTarget = activeTarget {
      if !dragMoved && dist >= 5 {
        dragMoved = true
      }
      if dragMoved || dragStartedFromEditCreate {
        let updatedTarget = applySnappedDrag(target: currentTarget, at: location, metrics: metrics)
        activeTarget = updatedTarget
      }
    }
  }

  private func endEditGesture(at location: CGPoint, metrics: ChartPlotMetrics) {
    defer { resetGestureState() }

    let nowMs = currentUnixMs()
    if let last = pointerSamples.last,
      Float(location.x) != last.position.x || Float(location.y) != last.position.y
    {
      pointerSamples.append(PointerSample(timeMs: nowMs, position: location.chartPoint))
    }

    if let currentTarget = activeTarget {
      var deleted = false
      if !dragStartedFromEditCreate && dragMoved, let start = dragStartPoint {
        let speed = RoomDrawingGeometryKt.computeReleaseSpeedPxPerSec(
          samples: pointerSamples,
          liftTimeMs: nowMs,
          windowMs: 160,
          stationaryPauseMs: 120
        )
        let travel = Float(hypot(location.x - start.x, location.y - start.y))
        if RoomDrawingGeometryKt.shouldDeleteByFling(
          canFlingDelete: wasAlreadySelectedOnDragStart,
          speedPxPerSec: speed,
          travelDistancePx: travel,
          minVelocityPxPerSec: flingMinVelocity,
          minDistancePx: flingMinDistance
        ) {
          FlareHaptics.impact(.medium)
          selectedDrawingId = nil
          onIntent(
            TradeIntentRemoveRoomDrawing(drawingId: currentTarget.drawing.id, showUndoPill: true))
          deleted = true
        }
      }
      onIntent(
        TradeIntentEndRoomDrawingDrag(
          drawingId: currentTarget.drawing.id,
          finalDrawing: deleted ? nil : currentTarget.drawing,
          deleted: deleted
        ))
      return
    }

    if dragStartedFromEditCreate, let start = dragStartPoint {
      if room.activeTool == .level {
        let clampedY = min(max(Float(start.y), metrics.top), metrics.bottom)
        let snap = ChartGeometryKt.snapPriceToChartTarget(
          rawPrice: metrics.yToPrice(y: clampedY),
          metrics: metrics,
          candles: candles,
          levelPrices: [],
          thresholdPx: snapThresholdPx,
          nearTimeMs: KotlinLong(value: metrics.xToTimeMs(x: Float(start.x)))
        )
        if snap.snapped {
          FlareHaptics.selection()
        }
        let created = RoomDrawingGeometryKt.createDraftTarget(
          tool: .level,
          metrics: metrics,
          start: ChartPoint(x: Float(start.x), y: metrics.priceToY(price: snap.price)),
          authorId: room.participantId.isEmpty ? "self" : room.participantId
        )
        onIntent(
          TradeIntentBeginRoomDrawingDrag(drawingId: created.drawing.id, initialSnapshot: nil))
        onIntent(TradeIntentUpsertRoomDrawing(drawing: created.drawing, recordUndo: false))
        onIntent(
          TradeIntentEndRoomDrawingDrag(
            drawingId: created.drawing.id, finalDrawing: created.drawing, deleted: false))
        selectedDrawingId = created.drawing.id
      } else {
        selectedDrawingId = nil
      }
    }
  }

  // MARK: - Passive hit targets when tool rail is closed (pan/pinch pass through)

  @ViewBuilder
  private func passiveDrawingHitTargetsLayer(metrics: ChartPlotMetrics) -> some View {
    ForEach(room.drawings, id: \.id) { drawing in
      if let hitFrame = passiveHitFrame(for: drawing, metrics: metrics) {
        Color.clear
          .contentShape(Rectangle())
          .frame(width: hitFrame.width, height: hitFrame.height)
          .position(x: hitFrame.midX, y: hitFrame.midY)
          .onTapGesture {
            if !room.canEditDrawings {
              selectedDrawingId = drawing.id
            } else {
              selectedDrawingId = (selectedDrawingId == drawing.id) ? nil : drawing.id
            }
          }
          .gesture(
            DragGesture(minimumDistance: 5)
              .onChanged { value in
                guard room.canEditDrawings else { return }
                if activeTarget == nil {
                  guard
                    let target = RoomDrawingGeometryKt.findDrawingTarget(
                      drawings: [drawing],
                      metrics: metrics,
                      pointer: value.startLocation.chartPoint,
                      handleHitRadiusPx: handleHitRadius,
                      bodyHitRadiusPx: bodyHitRadius,
                      minSetupWidthPx: minSetupWidthPx
                    )
                  else { return }
                  wasAlreadySelectedOnDragStart = (drawing.id == selectedDrawingId)
                  selectedDrawingId = drawing.id
                  activeTarget = target
                  dragStartPoint = value.startLocation
                  dragMoved = true
                  lastSnapPrice = nil
                  pointerSamples = [
                    PointerSample(timeMs: currentUnixMs(), position: value.startLocation.chartPoint)
                  ]
                  onIntent(
                    TradeIntentBeginRoomDrawingDrag(drawingId: drawing.id, initialSnapshot: drawing)
                  )
                }
                guard let currentTarget = activeTarget else { return }
                let nowMs = currentUnixMs()
                pointerSamples.append(
                  PointerSample(timeMs: nowMs, position: value.location.chartPoint))
                activeTarget = applySnappedDrag(
                  target: currentTarget, at: value.location, metrics: metrics)
              }
              .onEnded { value in
                guard let currentTarget = activeTarget else { return }
                defer { resetGestureState() }
                let nowMs = currentUnixMs()
                pointerSamples.append(
                  PointerSample(timeMs: nowMs, position: value.location.chartPoint))
                var deleted = false
                if let start = dragStartPoint {
                  let speed = RoomDrawingGeometryKt.computeReleaseSpeedPxPerSec(
                    samples: pointerSamples,
                    liftTimeMs: nowMs,
                    windowMs: 160,
                    stationaryPauseMs: 120
                  )
                  let travel = Float(hypot(value.location.x - start.x, value.location.y - start.y))
                  if RoomDrawingGeometryKt.shouldDeleteByFling(
                    canFlingDelete: wasAlreadySelectedOnDragStart,
                    speedPxPerSec: speed,
                    travelDistancePx: travel,
                    minVelocityPxPerSec: flingMinVelocity,
                    minDistancePx: flingMinDistance
                  ) {
                    FlareHaptics.impact(.medium)
                    selectedDrawingId = nil
                    onIntent(
                      TradeIntentRemoveRoomDrawing(
                        drawingId: currentTarget.drawing.id, showUndoPill: true))
                    deleted = true
                  }
                }
                onIntent(
                  TradeIntentEndRoomDrawingDrag(
                    drawingId: currentTarget.drawing.id,
                    finalDrawing: deleted ? nil : currentTarget.drawing,
                    deleted: deleted
                  ))
              }
          )
      }
    }
  }

  private func passiveHitFrame(for drawing: SyncedChartDrawing, metrics: ChartPlotMetrics)
    -> CGRect?
  {
    let minTop = CGFloat(metrics.top) - 18
    let maxBottom = CGFloat(metrics.bottom) + 18
    let left = CGFloat(metrics.left)
    let right = CGFloat(metrics.right)

    if let level = drawing as? SyncedChartDrawingHorizontalLevel {
      let y = CGFloat(metrics.priceToY(price: level.price))
      guard y >= minTop && y <= maxBottom else { return nil }
      return CGRect(x: left, y: y - 18, width: max(40, right - left), height: 36)
    } else if let setup = drawing as? SyncedChartDrawingPositionSetup {
      let lx = min(
        CGFloat(metrics.timeToX(timeMs: setup.startTimeMs)),
        CGFloat(metrics.timeToX(timeMs: setup.endTimeMs)))
      let rx = max(
        max(
          CGFloat(metrics.timeToX(timeMs: setup.startTimeMs)),
          CGFloat(metrics.timeToX(timeMs: setup.endTimeMs))), lx + 36)
      let ys = [
        CGFloat(metrics.priceToY(price: setup.entryPrice)),
        CGFloat(metrics.priceToY(price: setup.targetPrice)),
        CGFloat(metrics.priceToY(price: setup.stopPrice)),
      ]
      guard rx >= left && lx <= right else { return nil }
      let topY = (ys.min() ?? 0) - 16
      let bottomY = (ys.max() ?? 0) + 16
      return CGRect(
        x: lx - 16, y: topY, width: max(48, (rx - lx) + 32), height: max(48, bottomY - topY))
    } else if let trend = drawing as? SyncedChartDrawingTrendLine {
      let sx = CGFloat(metrics.timeToX(timeMs: trend.startTimeMs))
      let ex = CGFloat(metrics.timeToX(timeMs: trend.endTimeMs))
      let sy = CGFloat(metrics.priceToY(price: trend.startPrice))
      let ey = CGFloat(metrics.priceToY(price: trend.endPrice))
      return CGRect(
        x: min(sx, ex) - 20,
        y: min(sy, ey) - 20,
        width: max(44, abs(ex - sx) + 40),
        height: max(44, abs(ey - sy) + 40)
      )
    } else if let rect = drawing as? SyncedChartDrawingRectangle {
      let sx = CGFloat(metrics.timeToX(timeMs: rect.startTimeMs))
      let ex = CGFloat(metrics.timeToX(timeMs: rect.endTimeMs))
      let sy = CGFloat(metrics.priceToY(price: rect.startPrice))
      let ey = CGFloat(metrics.priceToY(price: rect.endPrice))
      return CGRect(
        x: min(sx, ex) - 14, y: min(sy, ey) - 14, width: max(44, abs(ex - sx) + 28),
        height: max(44, abs(ey - sy) + 28))
    } else if let fib = drawing as? SyncedChartDrawingFibRetracement {
      let sx = CGFloat(metrics.timeToX(timeMs: fib.startTimeMs))
      let ex = CGFloat(metrics.timeToX(timeMs: fib.endTimeMs))
      let sy = CGFloat(metrics.priceToY(price: fib.startPrice))
      let ey = CGFloat(metrics.priceToY(price: fib.endPrice))
      return CGRect(
        x: min(sx, ex) - 14, y: min(sy, ey) - 14, width: max(44, abs(ex - sx) + 28),
        height: max(44, abs(ey - sy) + 28))
    } else if let range = drawing as? SyncedChartDrawingPriceRange {
      let sx = CGFloat(metrics.timeToX(timeMs: range.startTimeMs))
      let ex = CGFloat(metrics.timeToX(timeMs: range.endTimeMs))
      let sy = CGFloat(metrics.priceToY(price: range.startPrice))
      let ey = CGFloat(metrics.priceToY(price: range.endPrice))
      return CGRect(
        x: min(sx, ex) - 14, y: min(sy, ey) - 14, width: max(44, abs(ex - sx) + 28),
        height: max(44, abs(ey - sy) + 28))
    }
    return nil
  }

  private func applySnappedDrag(target: DragTarget, at location: CGPoint, metrics: ChartPlotMetrics)
    -> DragTarget
  {
    let clampedY = min(max(Float(location.y), metrics.top), metrics.bottom)
    let pointerTimeMs = metrics.xToTimeMs(x: Float(location.x))
    let levelPrices = room.drawings
      .compactMap { $0 as? SyncedChartDrawingHorizontalLevel }
      .filter { $0.id != target.drawing.id }
      .map { KotlinDouble(double: $0.price) }
    let snap = ChartGeometryKt.snapPriceToChartTarget(
      rawPrice: metrics.yToPrice(y: clampedY),
      metrics: metrics,
      candles: candles,
      levelPrices: levelPrices,
      thresholdPx: snapThresholdPx,
      nearTimeMs: KotlinLong(value: pointerTimeMs)
    )
    if snap.snapped && snap.price != lastSnapPrice {
      FlareHaptics.selection()
    }
    lastSnapPrice = snap.snapped ? snap.price : nil

    if let updated = RoomDrawingGeometryKt.applyDragTarget(
      currentDrawings: room.drawings,
      target: target,
      timeMs: pointerTimeMs,
      price: snap.price,
      intervalMs: metrics.intervalMs
    ) {
      onIntent(TradeIntentUpsertRoomDrawing(drawing: updated, recordUndo: false))
      return target.withDrawing(updated: updated)
    }
    return target
  }

  private func resetGestureState() {
    activeTarget = nil
    wasAlreadySelectedOnDragStart = false
    dragStartPoint = nil
    dragMoved = false
    dragStartedFromEditCreate = false
    pointerSamples = []
    lastSnapPrice = nil
  }

  // MARK: - HUD pills, presenter badge, banners, reactions & setup actions

  @ViewBuilder
  private func offscreenAndActionHUD(metrics: ChartPlotMetrics) -> some View {
    let offscreenSummary = RoomDrawingGeometryKt.computeOffscreenDrawings(
      drawings: room.drawings, metrics: metrics)
    let verticalOffscreen = RoomDrawingGeometryKt.computeOffscreenVerticalPrices(
      drawings: room.drawings, metrics: metrics)
    let presenter = room.participants.first(where: { $0.id == room.presenterId })
    let showFollowPill = !room.isPresenter && room.participants.count > 1 && presenter != nil
    let selectedSetup =
      (showTradeActions
        ? selectedDrawingId.flatMap { id in
          room.drawings.first(where: { $0.id == id }) as? SyncedChartDrawingPositionSetup
        } : nil)
    let selectedLevel =
      (showTradeActions
        ? selectedDrawingId.flatMap { id in
          room.drawings.first(where: { $0.id == id }) as? SyncedChartDrawingHorizontalLevel
        } : nil)

    VStack(spacing: 0) {
      // Top bar: Notice / Callout / Alert banner + Presenter Follow & Top edge price
      HStack(alignment: .top) {
        Spacer(minLength: 8)
        topCenterBanners()
        Spacer(minLength: 8)
      }
      .overlay(alignment: .topTrailing) {
        VStack(alignment: .trailing, spacing: 6) {
          if let presenter, showFollowPill {
            presenterFollowBadge(presenter: presenter)
          }
          if let above = verticalOffscreen.abovePrice?.doubleValue {
            chartPillButton(
              text: "↑ \(MarketsRepositoryKt.formatPrice(value: above))",
              accent: FlareColors.indicatorCyan
            ) {}
          }
        }
        .padding(.top, 6)
        .padding(.trailing, 12)
      }

      Spacer()

      // Bottom row: Reactions / Left offscreen (bottomLeading) + Undo (center) + Actions / Right offscreen (bottomTrailing)
      ZStack(alignment: .bottom) {
        HStack(alignment: .bottom) {
          VStack(alignment: .leading, spacing: 6) {
            if showTradeActions && !room.editingDrawings && room.connected {
              reactionControlsCluster()
            }
            if offscreenSummary.leftCount > 0,
              let leftMs = offscreenSummary.nearestLeftTimeMs?.int64Value
            {
              chartPillButton(text: "← \(offscreenSummary.leftCount)") {
                onIntent(TradeIntentJumpRoomChartToTime(timeMs: leftMs))
              }
              .padding(.leading, room.editingDrawings ? 46 : 0)
            }
          }

          Spacer()

          VStack(alignment: .trailing, spacing: 6) {
            if let below = verticalOffscreen.belowPrice?.doubleValue {
              chartPillButton(
                text: "↓ \(MarketsRepositoryKt.formatPrice(value: below))",
                accent: FlareColors.indicatorCyan
              ) {}
            }
            if let setup = selectedSetup {
              HStack(spacing: 6) {
                chartPillButton(text: "Alert", accent: FlareColors.indicatorOrange) {
                  onCreateAlertAtPrice(setup.entryPrice)
                }
                chartPillButton(text: "Share", accent: FlareColors.textPrimary) {
                  onSharePositionSetup(setup)
                }
                chartPillButton(
                  text: "Use setup",
                  accent: setup.isLong ? FlareColors.positive : FlareColors.negative
                ) {
                  onUsePositionSetup(setup)
                }
              }
            } else if let level = selectedLevel {
              chartPillButton(
                text: "Alert \(MarketsRepositoryKt.formatPrice(value: level.price))",
                accent: FlareColors.indicatorOrange
              ) {
                onCreateAlertAtPrice(level.price)
              }
            }
            if offscreenSummary.rightCount > 0,
              let rightMs = offscreenSummary.nearestRightTimeMs?.int64Value
            {
              chartPillButton(text: "\(offscreenSummary.rightCount) →") {
                onIntent(TradeIntentJumpRoomChartToTime(timeMs: rightMs))
              }
            }
          }
        }
        .padding(.horizontal, 10)
        .padding(.bottom, 10)

        if room.recentDeletedDrawing != nil {
          chartPillButton(text: "Removed · Undo") {
            onIntent(TradeIntentUndoRecentRoomDelete.shared)
          }
          .padding(.bottom, 10)
        }
      }
    }
  }

  @ViewBuilder
  private func topCenterBanners() -> some View {
    VStack(spacing: 6) {
      if let notice = room.notice {
        Button {
          onIntent(TradeIntentClearRoomNotice.shared)
        } label: {
          Text(notice)
            .font(FlareTypography.labelSmall)
            .foregroundStyle(FlareColors.textPrimary)
            .lineLimit(1)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(FlareColors.surface.opacity(0.94))
            .clipShape(Capsule())
            .overlay(Capsule().stroke(FlareColors.borderDefault, lineWidth: 1))
        }
        .buttonStyle(.plain)
      }

      if let callout = room.activeCalloutBanner {
        let accent = callout.isLong ? FlareColors.positive : FlareColors.negative
        let actor =
          callout.displayName.flatMap { $0.isEmpty ? nil : $0 }
          ?? room.participants.first(where: { $0.id == callout.participantId })?.displayName
          ?? "Member"
        let verb =
          callout.action == "close"
          ? "closed"
          : (callout.isLong ? "entered long" : "entered short")
        let lev = callout.leverage.map { " \($0.intValue)×" } ?? ""

        Text("\(actor) \(verb)\(lev) · \(MarketsRepositoryKt.formatPrice(value: callout.price))")
          .font(FlareTypography.labelSmall.weight(.semibold))
          .foregroundStyle(accent)
          .lineLimit(1)
          .padding(.horizontal, 10)
          .padding(.vertical, 4)
          .background(FlareColors.surface.opacity(0.94))
          .clipShape(Capsule())
          .overlay(Capsule().stroke(accent.opacity(0.55), lineWidth: 1))
      } else if let alertHit = room.activeAlertBanner {
        let actor =
          alertHit.displayName.flatMap { $0.isEmpty ? nil : $0 }
          ?? room.participants.first(where: { $0.id == alertHit.participantId })?.displayName
          ?? "Member"
        let dirWord =
          alertHit.direction.caseInsensitiveCompare("below") == .orderedSame ? "below" : "above"

        Text(
          "\(actor) · \(alertHit.symbol) crossed \(dirWord) \(MarketsRepositoryKt.formatPrice(value: alertHit.targetPrice))"
        )
        .font(FlareTypography.labelSmall.weight(.semibold))
        .foregroundStyle(FlareColors.indicatorOrange)
        .lineLimit(1)
        .padding(.horizontal, 10)
        .padding(.vertical, 4)
        .background(FlareColors.surface.opacity(0.94))
        .clipShape(Capsule())
        .overlay(Capsule().stroke(FlareColors.indicatorOrange.opacity(0.55), lineWidth: 1))
      }
    }
    .padding(.top, 6)
  }

  @ViewBuilder
  private func presenterFollowBadge(presenter: RoomParticipant) -> some View {
    let following = room.followingPresenter
    Button {
      if !following {
        onIntent(TradeIntentFollowRoomPresenter.shared)
      }
    } label: {
      HStack(spacing: 5) {
        RoomAvatarView(
          participant: presenter,
          size: 15,
          ringColor: following ? FlareColors.surface : FlareColors.positive
        )
        Text(following ? "Following" : "Follow")
          .font(FlareTypography.labelSmall.weight(.semibold))
          .foregroundStyle(following ? FlareColors.textSecondary : .black)
      }
      .padding(.leading, 5)
      .padding(.trailing, 10)
      .padding(.vertical, 4)
      .background(following ? FlareColors.surface.opacity(0.88) : FlareColors.positive)
      .clipShape(Capsule())
      .overlay(
        Capsule().stroke(
          following ? FlareColors.borderDefault : FlareColors.positive,
          lineWidth: 1
        )
      )
    }
    .buttonStyle(.plain)
    .disabled(following)
  }

  @ViewBuilder
  private func reactionControlsCluster() -> some View {
    let reactionKinds: [RoomReactionKind] = [.watching, .setup, .taking, .fire]

    VStack(alignment: .leading, spacing: 4) {
      ForEach(Array(room.reactions.suffix(3)), id: \.id) { reaction in
        let actor =
          reaction.displayName.flatMap { $0.isEmpty ? nil : $0 }
          ?? room.participants.first(where: { $0.id == reaction.participantId })?.displayName
          ?? "Member"
        Text("\(actor) · \(reaction.kind.label)")
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.textPrimary)
          .lineLimit(1)
          .padding(.horizontal, 8)
          .padding(.vertical, 2)
          .background(FlareColors.surface.opacity(0.9))
          .clipShape(Capsule())
          .overlay(Capsule().stroke(FlareColors.indicatorCyan.opacity(0.45), lineWidth: 1))
      }

      HStack(spacing: 6) {
        Button {
          withAnimation(.easeOut(duration: 0.14)) {
            reactionsExpanded.toggle()
          }
        } label: {
          Image(systemName: reactionsExpanded ? "xmark" : "face.smiling")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(
              reactionsExpanded ? FlareColors.indicatorCyan : FlareColors.textSecondary
            )
            .frame(width: 28, height: 28)
            .background(FlareColors.surface.opacity(0.92))
            .clipShape(Circle())
            .overlay(
              Circle().stroke(
                reactionsExpanded
                  ? FlareColors.indicatorCyan.opacity(0.5) : FlareColors.borderDefault,
                lineWidth: 1
              )
            )
        }
        .buttonStyle(.plain)
        .accessibilityLabel(reactionsExpanded ? "Close reactions" : "Send room reaction")

        if reactionsExpanded {
          HStack(spacing: 4) {
            ForEach(reactionKinds, id: \.wireName) { kind in
              chartPillButton(text: kind.label, accent: FlareColors.textSecondary) {
                onIntent(TradeIntentSendRoomReaction(kind: kind, drawingId: selectedDrawingId))
                reactionsExpanded = false
              }
            }
          }
          .transition(.opacity.combined(with: .scale(scale: 0.92, anchor: .leading)))
        }
      }
    }
  }

  private func chartPillButton(
    text: String,
    accent: Color = FlareColors.textPrimary,
    action: @escaping () -> Void
  ) -> some View {
    Button(action: action) {
      Text(text)
        .font(FlareTypography.labelSmall.weight(.medium))
        .foregroundStyle(accent)
        .lineLimit(1)
        .padding(.horizontal, 10)
        .padding(.vertical, 5)
        .background(FlareColors.surface.opacity(0.94))
        .clipShape(Capsule())
        .overlay(Capsule().stroke(FlareColors.borderDefault, lineWidth: 1))
    }
    .buttonStyle(.plain)
  }

  private func currentUnixMs() -> Int64 {
    Int64(Date().timeIntervalSince1970 * 1000)
  }
}

extension CGPoint {
  fileprivate var chartPoint: ChartPoint {
    ChartPoint(x: Float(x), y: Float(y))
  }
}
