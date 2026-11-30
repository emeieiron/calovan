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
  private let maxMarketContextHeight: CGFloat = 440
  private let marketFraction: CGFloat = 0.62
  private let compactFraction: CGFloat = 0.34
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
          .gesture(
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
                  FlareHaptics.impact(.light)
                  pullOffset = 0
                  onPullReturn()
                } else {
                  withAnimation(FlareMotion.settle) {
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
      .animation(FlareMotion.move, value: stage)
    }
  }
}

struct TradeMarketContextView<RoomOverlay: View>: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  let state: TradeUiState
  /// The market's asset details, resolved once by the caller. A whole asset map here would be
  /// compared on every live tick to decide whether this view changed.
  let asset: AssetMetadata?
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
        let expanded = stage == .market && geo.size.height >= 260
        let identity = AssetIdentityKt.resolveAssetIdentity(
          symbol: quote.market.symbol,
          fallbackName: quote.market.displayName,
          metadata: asset
        )
        let quoteAgeMs = state.quoteUpdatedAtMs.map { max(0, nowMs - $0.int64Value) }
        let showStale = state.stale || (quoteAgeMs ?? 0) >= 15_000

        VStack(alignment: .leading, spacing: 0) {
          if expanded {
            HStack(spacing: 12) {
              FlareAssetIconView(
                symbol: identity.symbol,
                iconUrl: identity.iconUrl,
                iconSha256: identity.iconSha256,
                size: 42
              )
              VStack(alignment: .leading, spacing: 2) {
                Text(identity.name)
                  .font(FlareTypography.titleLarge)
                  .foregroundStyle(FlareColors.textPrimary)
                  .lineLimit(1)
                Text(identity.symbol)
                  .font(FlareTypography.labelMedium)
                  .foregroundStyle(FlareColors.textSecondary)
              }
              Spacer()
              InstrumentBadge(text: quote.market.kind == .spot ? "SPOT" : "PERP")
            }
            .padding(.horizontal, 24)
            .frame(height: 62)
            .transition(.flareSlide(.top, reduceMotion: reduceMotion))
          }

          HStack(alignment: .center, spacing: 8) {
            Text(MarketsRepositoryKt.formatPrice(value: quote.markPrice))
              .font(FlareTypography.interFont(size: expanded ? 36 : 24, weight: .medium))
              .monospacedDigit()
              .foregroundStyle(FlareColors.textPrimary)
              .lineLimit(1)
            Spacer()

            if showStale {
              let staleLabel: String = {
                guard let quoteAgeMs else { return "Reconnecting" }
                if quoteAgeMs < 60_000 { return "Stale · \(quoteAgeMs / 1000)s" }
                return "Stale · \(quoteAgeMs / 60_000)m"
              }()
              Text(staleLabel)
                .font(FlareTypography.labelSmall)
                .foregroundStyle(FlareColors.indicatorOrange)
                .padding(.horizontal, 8)
                .padding(.vertical, 3)
                .background(FlareColors.elevated)
                .clipShape(Capsule())
                .overlay(Capsule().stroke(FlareColors.borderDefault, lineWidth: 1))
            }

            DeltaLabel(
              text: MarketsRepositoryKt.formatPercent(value: quote.changePercent24h),
              positive: quote.changePercent24h >= 0
            )
          }
          .padding(.horizontal, 24)
          .padding(.vertical, 4)

          ZStack {
            if state.chartLoading {
              chartSkeleton
            } else {
              TradePriceChartView(
                candles: state.candles,
                style: state.chartStyle,
                rising: quote.changePercent24h >= 0,
                window: window,
                syncedViewport: state.room != nil ? state.roomViewportSyncTarget : nil,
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
        .animation(FlareMotion.move, value: expanded)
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
      FlareSkeletonBox(height: 12)
        .padding(.horizontal, 24)
      FlareSkeletonBox(height: 12)
        .padding(.horizontal, 40)
      Spacer()
    }
    .frame(maxWidth: .infinity, maxHeight: .infinity)
  }
}
