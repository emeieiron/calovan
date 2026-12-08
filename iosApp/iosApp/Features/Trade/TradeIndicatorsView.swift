import SharedLogic
import SwiftUI

struct ChartStyleToggleView: View {
  let style: ChartStyle
  let onToggle: () -> Void

  var body: some View {
    let nextIsLine = style != .line
    Button(action: onToggle) {
      Image(systemName: nextIsLine ? "chart.xyaxis.line" : "chart.bar.xaxis")
        .font(.system(size: 14, weight: .semibold))
        .foregroundStyle(CalovanColors.textPrimary)
        .frame(width: 32, height: 32)
        .background(CalovanColors.surface)
        .clipShape(Circle())
    }
    .buttonStyle(.calovanPress)
    .accessibilityLabel(nextIsLine ? "Show line chart" : "Show candles")
  }
}

struct ChartTimeframeButtonView: View {
  let timeframe: ChartTimeframe
  let onClick: () -> Void

  var body: some View {
    Button(action: onClick) {
      HStack(spacing: 3) {
        Text(timeframe.label)
          .font(CalovanTypography.labelMedium)
          .foregroundStyle(CalovanColors.textPrimary)
        Image(systemName: "chevron.down")
          .font(.system(size: 11, weight: .semibold))
          .foregroundStyle(CalovanColors.textSecondary)
      }
      .frame(height: 32)
      .padding(.leading, 12)
      .padding(.trailing, 8)
      .background(CalovanColors.surface)
      .clipShape(Capsule())
    }
    .buttonStyle(.calovanPress)
    .accessibilityLabel("Timeframe, \(timeframe.title)")
  }
}

struct ChartTimeframeSheetView: View {
  let selected: ChartTimeframe
  let onSelect: (ChartTimeframe) -> Void
  let onDismiss: () -> Void

  private static let allTimeframes: [ChartTimeframe] = [
    .oneMinute, .fiveMinutes, .fifteenMinutes, .thirtyMinutes,
    .oneHour, .twoHours, .fourHours, .eightHours,
    .twelveHours, .oneDay, .oneWeek, .oneMonth,
  ]

  private let columns = Array(repeating: GridItem(.flexible(), spacing: 8), count: 4)

  var body: some View {
    CalovanSheetContainer(title: "Timeframe") {
      LazyVGrid(columns: columns, spacing: 8) {
        ForEach(Self.allTimeframes, id: \.self) { timeframe in
          let isSelected = timeframe == selected
          Button {
            onSelect(timeframe)
          } label: {
            Text(timeframe.label)
              .font(CalovanTypography.labelLarge)
              .foregroundStyle(isSelected ? CalovanColors.textPrimary : CalovanColors.textSecondary)
              .frame(maxWidth: .infinity)
              .frame(height: 48)
              .background(isSelected ? CalovanColors.elevated : Color.clear)
              .clipShape(Capsule())
              .overlay(
                Capsule().stroke(
                  isSelected ? CalovanColors.elevated : CalovanColors.borderDefault,
                  lineWidth: 1
                )
              )
          }
          .buttonStyle(.calovanPress)
          .accessibilityLabel(timeframe.title)
        }
      }
    }
  }
}

struct TradeIndicatorsView: View {
  let candles: [Candle]
  let window: TradeChartWindow
  let showRsi: Bool
  let showMacd: Bool
  @State private var series = IndicatorSeries()

  var body: some View {
    let anyVisible = showRsi || showMacd
    if anyVisible {
      let rsi = showRsi ? series.rsi(candles) : []
      let macd = showMacd ? series.macd(candles) : []
      let visibleRange = window.visibleIndexRange ?? defaultVisibleRange

      VStack(alignment: .leading, spacing: 12) {
        if showRsi {
          let slicedRsi = sliceRsi(rsi, range: visibleRange)
          let latest = (rsi.last { $0 is KotlinDouble } as? KotlinDouble)?.doubleValue
          IndicatorPanelView(
            title: "RSI 14",
            reading: latest.map { String(format: "%.2f", $0) }
          ) {
            if slicedRsi.isEmpty {
              indicatorPlaceholder
            } else {
              RsiCanvasView(points: slicedRsi, indexCount: visibleRange.count)
            }
          }
        }

        if showMacd {
          let slicedMacd = sliceMacd(macd, range: visibleRange)
          let latest = macd.last?.histogram
          IndicatorPanelView(
            title: "MACD 12 26 9",
            reading: latest.map { String(format: "%.2f", $0) }
          ) {
            if slicedMacd.isEmpty {
              indicatorPlaceholder
            } else {
              MacdCanvasView(points: slicedMacd)
            }
          }
        }
      }
      .padding(.top, 12)
    }
  }

  private var defaultVisibleRange: ClosedRange<Int> {
    guard !candles.isEmpty else { return 0...0 }
    let start = max(0, candles.count - Int(TradeChartWindow.initialCandles))
    return start...(candles.count - 1)
  }

  private var indicatorPlaceholder: some View {
    Text("More candles required")
      .font(CalovanTypography.labelSmall)
      .foregroundStyle(CalovanColors.textTertiary)
      .frame(maxWidth: .infinity, maxHeight: .infinity)
  }

  private func sliceRsi(_ series: [Any], range: ClosedRange<Int>) -> [(Int, Double)] {
    guard !series.isEmpty else { return [] }
    let lo = max(0, range.lowerBound)
    let hi = min(series.count - 1, range.upperBound)
    guard lo <= hi else { return [] }
    return (lo...hi).compactMap { idx in
      (series[idx] as? KotlinDouble).map { (idx - lo, $0.doubleValue) }
    }
  }

  private func sliceMacd(_ series: [TradeMacdPoint], range: ClosedRange<Int>) -> [TradeMacdPoint] {
    guard !series.isEmpty else { return [] }
    let lo = max(0, range.lowerBound)
    let hi = min(series.count - 1, range.upperBound)
    guard lo <= hi else { return [] }
    return Array(series[lo...hi])
  }
}

/// RSI and MACD over the last candles they were computed for, so panning the chart reuses them.
private final class IndicatorSeries {
  private var rsiCandles: [Candle]?
  private var rsiValues: [Any] = []
  private var macdCandles: [Candle]?
  private var macdValues: [TradeMacdPoint] = []

  func rsi(_ candles: [Candle]) -> [Any] {
    if rsiCandles != candles {
      rsiValues = TradePresentationKt.computeRsiSeries(candles: candles)
      rsiCandles = candles
    }
    return rsiValues
  }

  func macd(_ candles: [Candle]) -> [TradeMacdPoint] {
    if macdCandles != candles {
      macdValues = TradePresentationKt.computeMacdSeries(candles: candles)
      macdCandles = candles
    }
    return macdValues
  }
}

private struct IndicatorPanelView<Content: View>: View {
  let title: String
  let reading: String?
  @ViewBuilder let chart: () -> Content

  var body: some View {
    VStack(alignment: .leading, spacing: 4) {
      HStack {
        Text(title)
          .font(CalovanTypography.labelSmall)
          .foregroundStyle(CalovanColors.textTertiary)
        Spacer()
        Text(reading ?? "—")
          .font(CalovanTypography.labelSmall)
          .monospacedDigit()
          .foregroundStyle(CalovanColors.textSecondary)
      }
      chart()
        .frame(height: 88)
        .frame(maxWidth: .infinity)
    }
  }
}

private struct RsiCanvasView: View {
  let points: [(Int, Double)]
  let indexCount: Int

  var body: some View {
    Canvas { context, size in
      guard points.count >= 2, indexCount > 1 else { return }
      let vals = points.map(\.1)
      let lo = min(30.0, vals.min() ?? 0)
      let hi = max(70.0, vals.max() ?? 100)
      let span = max(1.0, hi - lo)

      for guide in [30.0, 70.0] {
        let y = size.height - CGFloat((guide - lo) / span) * (size.height - 8) - 4
        var line = Path()
        line.move(to: CGPoint(x: 0, y: y))
        line.addLine(to: CGPoint(x: size.width, y: y))
        context.stroke(
          line, with: .color(CalovanColors.borderSubtle),
          style: StrokeStyle(lineWidth: 1, dash: [4, 4]))
      }

      var path = Path()
      for (pos, pair) in points.enumerated() {
        let x = CGFloat(pair.0) / CGFloat(max(1, indexCount - 1)) * size.width
        let y = size.height - CGFloat((pair.1 - lo) / span) * (size.height - 8) - 4
        let pt = CGPoint(x: x, y: y)
        if pos == 0 { path.move(to: pt) } else { path.addLine(to: pt) }
      }
      context.stroke(path, with: .color(CalovanColors.indicatorCyan), lineWidth: 1.6)
    }
  }
}

private struct MacdCanvasView: View {
  let points: [TradeMacdPoint]

  var body: some View {
    Canvas { context, size in
      guard points.count >= 2 else { return }
      let allValues = points.flatMap { [$0.macd, $0.signal, $0.histogram, 0.0] }
      let lo = allValues.min() ?? -1
      let hi = allValues.max() ?? 1
      let span = max(1e-9, hi - lo)

      func mapY(_ value: Double) -> CGFloat {
        size.height - CGFloat((value - lo) / span) * (size.height - 8) - 4
      }

      let zeroY = mapY(0)
      let barW = max(1.5, (size.width / CGFloat(points.count)) * 0.55)

      var macdPath = Path()
      var signalPath = Path()

      for (idx, pt) in points.enumerated() {
        let x = CGFloat(idx) / CGFloat(max(1, points.count - 1)) * size.width
        let hY = mapY(pt.histogram)
        let rect = CGRect(
          x: x - barW / 2,
          y: min(zeroY, hY),
          width: barW,
          height: max(1, abs(hY - zeroY))
        )
        context.fill(
          Path(rect),
          with: .color(
            (pt.histogram >= 0 ? CalovanColors.positive : CalovanColors.negative).opacity(0.6))
        )

        let mPt = CGPoint(x: x, y: mapY(pt.macd))
        let sPt = CGPoint(x: x, y: mapY(pt.signal))
        if idx == 0 {
          macdPath.move(to: mPt)
          signalPath.move(to: sPt)
        } else {
          macdPath.addLine(to: mPt)
          signalPath.addLine(to: sPt)
        }
      }

      context.stroke(macdPath, with: .color(CalovanColors.indicatorCyan), lineWidth: 1.4)
      context.stroke(signalPath, with: .color(CalovanColors.indicatorOrange), lineWidth: 1.2)
    }
  }
}
