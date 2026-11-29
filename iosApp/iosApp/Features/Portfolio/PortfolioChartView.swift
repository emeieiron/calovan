import SharedLogic
import SwiftUI

struct FlareLineChartView: View {
  let points: [SeriesPoint]
  let lineColor: Color
  var loading: Bool = false
  var error: String? = nil
  var emptyText: String = "No history yet"
  var fullBleed: Bool = true
  var height: CGFloat = 240

  @State private var scrubIndex: Int? = nil

  var body: some View {
    if points.isEmpty && loading && error == nil {
      VStack(alignment: .leading, spacing: 24) {
        FlareSkeletonBox(width: 160, height: 40)
        FlareSkeletonBox(height: max(80, height - 80), cornerRadius: 12)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      .frame(height: height)
    } else if points.count >= 2 {
      chartCanvas
        .frame(height: height)
        .padding(.horizontal, fullBleed ? -24 : 0)
    } else {
      VStack {
        Text(emptyText)
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textTertiary)
      }
      .frame(maxWidth: .infinity)
      .frame(height: height)
    }
  }

  private var chartCanvas: some View {
    GeometryReader { geo in
      let values = points.map(\.value)
      let minVal = values.min() ?? 0
      let maxVal = values.max() ?? 1
      let rawSpan = maxVal - minVal
      let pad = rawSpan > 1e-9 ? rawSpan * 0.08 : max(1.0, abs(maxVal) * 0.05)
      let low = minVal - pad
      let high = maxVal + pad
      let span = max(1e-9, high - low)
      let topPad: CGFloat = 24
      let bottomPad: CGFloat = 12
      let plotHeight = max(1, geo.size.height - topPad - bottomPad)

      ZStack(alignment: .topLeading) {
        Canvas { context, size in
          let count = points.count
          guard count >= 2 else { return }
          let stepX = size.width / CGFloat(count - 1)
          var linePath = Path()
          var fillPath = Path()

          for idx in 0..<count {
            let x = CGFloat(idx) * stepX
            let normY = (points[idx].value - low) / span
            let y = topPad + plotHeight * CGFloat(1.0 - normY)
            let pt = CGPoint(x: x, y: y)
            if idx == 0 {
              linePath.move(to: pt)
              fillPath.move(to: CGPoint(x: x, y: size.height))
              fillPath.addLine(to: pt)
            } else {
              linePath.addLine(to: pt)
              fillPath.addLine(to: pt)
            }
            if idx == count - 1 {
              fillPath.addLine(to: CGPoint(x: x, y: size.height))
              fillPath.closeSubpath()
            }
          }

          context.fill(
            fillPath,
            with: .linearGradient(
              Gradient(colors: [
                lineColor.opacity(0.16),
                lineColor.opacity(0.03),
                .clear,
              ]),
              startPoint: CGPoint(x: 0, y: topPad),
              endPoint: CGPoint(x: 0, y: size.height)
            )
          )

          context.stroke(
            linePath,
            with: .color(lineColor),
            style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round)
          )

          if let scrubIndex, scrubIndex >= 0, scrubIndex < count {
            let sx = CGFloat(scrubIndex) * stepX
            let normY = (points[scrubIndex].value - low) / span
            let sy = topPad + plotHeight * CGFloat(1.0 - normY)
            var guide = Path()
            guide.move(to: CGPoint(x: sx, y: topPad))
            guide.addLine(to: CGPoint(x: sx, y: size.height - bottomPad))
            context.stroke(
              guide,
              with: .color(FlareColors.borderStrong),
              style: StrokeStyle(lineWidth: 1, dash: [3, 3])
            )
            context.fill(
              Path(ellipseIn: CGRect(x: sx - 4, y: sy - 4, width: 8, height: 8)),
              with: .color(lineColor)
            )
          }
        }
        .contentShape(Rectangle())
        .gesture(
          DragGesture(minimumDistance: 0)
            .onChanged { value in
              let ratio = max(0, min(1, value.location.x / max(1, geo.size.width)))
              let idx = Int((ratio * CGFloat(points.count - 1)).rounded())
              if scrubIndex != idx {
                scrubIndex = idx
                FlareHaptics.selection()
              }
            }
            .onEnded { _ in
              scrubIndex = nil
            }
        )

        if let scrubIndex, scrubIndex >= 0, scrubIndex < points.count {
          Text(MarketsRepositoryKt.formatBalance(value: points[scrubIndex].value))
            .font(FlareTypography.labelMedium)
            .monospacedDigit()
            .foregroundStyle(FlareColors.textPrimary)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(FlareColors.elevated)
            .clipShape(Capsule())
            .padding(.leading, fullBleed ? 24 : 8)
        }
      }
    }
  }
}

struct PortfolioPerformanceChartView: View {
  let points: [SeriesPoint]
  let range: PortfolioChartRange
  let metric: PortfolioMetric
  let loading: Bool
  let error: String?
  let onRangeSelect: (PortfolioChartRange) -> Void
  let onMetricSelect: (PortfolioMetric) -> Void

  private var lineColor: Color {
    guard let first = points.first?.value, let last = points.last?.value else {
      return FlareColors.positive
    }
    return last >= first ? FlareColors.positive : FlareColors.negative
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      Menu {
        ForEach(PortfolioMetric.allCases, id: \.self) { option in
          Button(option.label) {
            onMetricSelect(option)
          }
        }
      } label: {
        HStack(spacing: 4) {
          Text(metric.label)
            .font(FlareTypography.labelLarge)
          Image(systemName: "chevron.down")
            .font(.system(size: 11, weight: .semibold))
        }
        .foregroundStyle(FlareColors.positive)
        .padding(.vertical, 4)
      }

      if let last = points.last {
        Text(MarketsRepositoryKt.formatBalance(value: last.value))
          .font(FlareTypography.displaySmall)
          .monospacedDigit()
          .foregroundStyle(FlareColors.textPrimary)
      }

      if error != nil && !points.isEmpty {
        Text("Last known value")
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textTertiary)
      }

      FlareLineChartView(
        points: points,
        lineColor: lineColor,
        loading: loading,
        error: error,
        emptyText: {
          if error != nil { return "History is temporarily unavailable" }
          if points.count == 1 { return "More history will appear as your account updates" }
          return "No history for this period"
        }()
      )

      TimeRangeSelector(
        options: PortfolioChartRange.allCases,
        selected: range,
        label: { $0.label },
        onSelect: onRangeSelect
      )

      Text(
        metric == .equity
          ? "Net deposits and realized P&L. Excludes unrealized P&L."
          : "Realized P&L from completed trades."
      )
      .font(FlareTypography.bodySmall)
      .foregroundStyle(FlareColors.textSecondary)
      .padding(.top, 12)
    }
  }
}
