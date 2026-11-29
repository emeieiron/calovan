import SharedLogic
import SwiftUI

struct LeverageControlView: View {
  let state: TradeUiState
  let margin: Double?
  let onChange: (Int32) -> Void

  @State private var scaleOpen = false

  var body: some View {
    let maximum = min(100, max(1, state.quote?.market.maxLeverage ?? 1))
    let adjustable = state.positionLeverage == nil && maximum > 1
    let enabled = adjustable && !state.orderBusy

    VStack(alignment: .leading, spacing: 6) {
      HStack(spacing: 12) {
        Text("Leverage")
          .font(FlareTypography.bodyMedium)
          .foregroundStyle(FlareColors.textSecondary)

        if adjustable {
          HStack(spacing: 0) {
            stepperButton(
              systemName: "minus",
              label: "Decrease leverage",
              enabled: enabled && state.leverage > 1
            ) {
              FlareHaptics.selection()
              onChange(max(1, state.leverage - 1))
            }

            Button {
              withAnimation(FlareMotion.move) {
                scaleOpen.toggle()
              }
            } label: {
              Text("\(state.leverage)×")
                .font(FlareTypography.titleMedium)
                .monospacedDigit()
                .foregroundStyle(enabled ? FlareColors.positive : FlareColors.textDisabled)
                .frame(minWidth: 40, minHeight: 32)
            }
            .buttonStyle(.flarePress)
            .disabled(!enabled)
            .accessibilityLabel("\(state.leverage)x leverage, toggle slider")

            stepperButton(
              systemName: "plus",
              label: "Increase leverage",
              enabled: enabled && state.leverage < maximum
            ) {
              FlareHaptics.selection()
              onChange(min(maximum, state.leverage + 1))
            }
          }
          .padding(.horizontal, 4)
          .background(FlareColors.surface)
          .clipShape(Capsule())
        } else {
          Text("\(state.leverage)×")
            .font(FlareTypography.titleMedium)
            .monospacedDigit()
            .foregroundStyle(FlareColors.positive)
        }

        Spacer()

        VStack(alignment: .trailing, spacing: 1) {
          Text("Est. margin")
            .font(FlareTypography.labelSmall)
            .foregroundStyle(FlareColors.textSecondary)
          Text(
            margin.map { MarketsRepositoryKt.formatBalance(value: $0) }
              ?? (state.sizeInput.isEmpty ? MarketsRepositoryKt.formatBalance(value: 0) : "—")
          )
          .font(FlareTypography.titleMedium)
          .monospacedDigit()
          .foregroundStyle(margin != nil ? FlareColors.textPrimary : FlareColors.textTertiary)
        }
      }

      if scaleOpen && adjustable {
        LeverageScaleView(
          value: state.leverage,
          maximum: maximum,
          enabled: enabled,
          onChange: onChange
        )
      }

      if state.positionLeverage != nil {
        Text("Close your \(state.quote?.market.symbol ?? "") position to change leverage.")
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textSecondary)
      }
    }
  }

  private func stepperButton(
    systemName: String,
    label: String,
    enabled: Bool,
    action: @escaping () -> Void
  ) -> some View {
    Button(action: action) {
      Image(systemName: systemName)
        .font(.system(size: 13, weight: .semibold))
        .foregroundStyle(enabled ? FlareColors.textSecondary : FlareColors.textDisabled)
        .frame(width: 34, height: 34)
        .contentShape(Rectangle())
    }
    .buttonStyle(.flarePress)
    .disabled(!enabled)
    .accessibilityLabel(label)
  }
}

private struct LeverageScaleView: View {
  let value: Int32
  let maximum: Int32
  let enabled: Bool
  let onChange: (Int32) -> Void

  var body: some View {
    let stops = TradePresentationKt.leverageStopsList(maximum: maximum).map(\.int32Value)
    VStack(spacing: 4) {
      Slider(
        value: Binding(
          get: { Double(value) },
          set: { next in
            let rounded = Int32(next.rounded())
            if rounded != value {
              FlareHaptics.selection()
              onChange(rounded)
            }
          }
        ),
        in: 1...Double(max(1, maximum)),
        step: 1
      )
      .tint(enabled ? FlareColors.positive : FlareColors.textDisabled)
      .disabled(!enabled)

      HStack {
        ForEach(Array(stops.enumerated()), id: \.offset) { idx, stop in
          if idx > 0 { Spacer() }
          Button {
            if stop != value {
              FlareHaptics.selection()
              onChange(stop)
            }
          } label: {
            Text("\(stop)×")
              .font(FlareTypography.labelSmall)
              .monospacedDigit()
              .foregroundStyle(stop == value ? FlareColors.positive : FlareColors.textTertiary)
          }
          .buttonStyle(.flarePress)
          .disabled(!enabled)
        }
      }
    }
    .padding(.top, 4)
  }
}

struct RiskSizingRowView: View {
  let hasAccountBalance: Bool
  let enabled: Bool
  let onApplyPercent: (Double) -> Void
  let onApplyUsd: (Double) -> Void

  private static let percentPresets: [Double] = [0.5, 1.0, 2.0]
  private static let usdPresets: [Double] = [25.0, 50.0, 100.0]

  var body: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 6) {
        Text("Size by risk")
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.textSecondary)

        if hasAccountBalance {
          ForEach(Self.percentPresets, id: \.self) { pct in
            presetPill(label: "\(String(format: pct == floor(pct) ? "%.0f" : "%.1f", pct))%") {
              onApplyPercent(pct)
            }
          }
        } else {
          ForEach(Self.usdPresets, id: \.self) { usd in
            presetPill(label: "$\(Int(usd))") {
              onApplyUsd(usd)
            }
          }
        }
      }
      .padding(.top, 6)
    }
  }

  private func presetPill(label: String, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      Text(label)
        .font(FlareTypography.labelSmall)
        .monospacedDigit()
        .foregroundStyle(enabled ? FlareColors.textPrimary : FlareColors.textDisabled)
        .padding(.horizontal, 10)
        .padding(.vertical, 5)
        .background(FlareColors.elevated)
        .clipShape(Capsule())
        .overlay(Capsule().stroke(FlareColors.borderSubtle, lineWidth: 1))
    }
    .buttonStyle(.flarePress)
    .disabled(!enabled)
  }
}

struct OrderExitsSectionView: View {
  let takeProfit: String
  let stopLoss: String
  let onTakeProfitChange: (String) -> Void
  let onStopLossChange: (String) -> Void
  let profit: Double?
  let loss: Double?
  let estLiquidation: Double?
  let enabled: Bool

  var body: some View {
    VStack(alignment: .leading, spacing: 8) {
      ExitPriceFieldsView(
        takeProfit: Binding(get: { takeProfit }, set: onTakeProfitChange),
        stopLoss: Binding(get: { stopLoss }, set: onStopLossChange),
        enabled: enabled
      )

      if profit != nil || loss != nil || estLiquidation != nil {
        HStack(spacing: 12) {
          if let profit {
            Text("Est. profit \(MarketsRepositoryKt.formatSignedBalance(value: profit))")
              .font(FlareTypography.labelSmall)
              .monospacedDigit()
              .foregroundStyle(FlareColors.positive)
          }
          if let loss {
            Text("Est. risk \(MarketsRepositoryKt.formatSignedBalance(value: -abs(loss)))")
              .font(FlareTypography.labelSmall)
              .monospacedDigit()
              .foregroundStyle(FlareColors.negative)
          }
          if let estLiquidation {
            Text("Liq \(MarketsRepositoryKt.formatPrice(value: estLiquidation))")
              .font(FlareTypography.labelSmall)
              .monospacedDigit()
              .foregroundStyle(FlareColors.indicatorOrange)
          }
        }
      }
    }
  }
}
