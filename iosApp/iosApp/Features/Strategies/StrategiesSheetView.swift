import SharedLogic
import SwiftUI

struct StrategiesSheetView: View {
  let runtime: IosCalovanRuntime
  let market: Market
  let timeframe: ChartTimeframe
  let account: String?
  let onOpenAutoTrading: () -> Void
  let onDismiss: () -> Void

  @State private var holder: ScopedViewModelHolder<StrategiesViewModel>? = nil
  @State private var state: StrategiesUiState? = nil

  private static let supportedStrategies: [StrategiesStrategyKind] = [
    .macdCrossover,
    .rsiReversal,
    .momentumPullback,
  ]

  var body: some View {
    CalovanSheetContainer(title: "Strategies · \(market.symbol)") {
      if let state, let vm = holder?.viewModel {
        content(state: state, onIntent: vm.onIntent)
      } else {
        VStack(spacing: CalovanSpacing.sm) {
          ProgressView().tint(CalovanColors.positive)
          Text("Evaluating signals…")
            .font(CalovanTypography.bodySmall)
            .foregroundStyle(CalovanColors.textSecondary)
        }
        .frame(maxWidth: .infinity, minHeight: 200)
      }
    }
    .task(id: "\(market.id)|\(timeframe.durationMs)|\(account ?? "")") {
      let scoped = holder ?? ScopedViewModelHolder(runtime: runtime) { $0.strategiesViewModel() }
      holder = scoped
      let vm = scoped.viewModel
      vm.onIntent(
        intent: StrategiesIntentBind(
          marketId: market.id, timeframeMs: timeframe.durationMs, account: account))
      await collectStateFlow(vm.uiState) { newState in
        state = newState
      }
    }
    .onDisappear {
      holder = nil
    }
  }

  @ViewBuilder
  private func content(state: StrategiesUiState, onIntent: @escaping (StrategiesIntent) -> Void)
    -> some View
  {
    ScrollView(showsIndicators: false) {
      VStack(alignment: .leading, spacing: CalovanSpacing.md) {
        ScrollView(.horizontal, showsIndicators: false) {
          HStack(spacing: CalovanSpacing.xs) {
            ForEach(Self.supportedStrategies, id: \.self) { kind in
              CalovanChip(
                text: strategyName(kind),
                selected: state.selected == kind,
                action: { onIntent(StrategiesIntentSelect(strategy: kind)) }
              )
            }
          }
        }

        SwitchRow(
          title: "Jev confluence",
          subtitle: state.keyConfigured
            ? "Evaluate candidate signals against Jev probabilities."
            : "Save a Jev API key in Settings to use confluence.",
          isOn: Binding(
            get: { state.useJev },
            set: { onIntent(StrategiesIntentUseJev(enabled: $0)) }
          ),
          enabled: state.keyConfigured
        )

        if let signal = state.signal {
          VStack(alignment: .leading, spacing: CalovanSpacing.xs) {
            HStack {
              Text(signalDirectionLabel(signal.direction))
                .font(CalovanTypography.titleMedium)
                .foregroundStyle(signalDirectionColor(signal.direction))
              Spacer()
              if let closedAt = state.baseline?.closedAtMs?.int64Value {
                Text(
                  AutoTradingPresentationKt.formatLocalClock(
                    unixMs: closedAt, includeSeconds: false)
                )
                .font(CalovanTypography.labelSmall)
                .monospacedDigit()
                .foregroundStyle(CalovanColors.textTertiary)
              }
            }
            Text(signal.reason)
              .font(CalovanTypography.bodySmall)
              .foregroundStyle(CalovanColors.textSecondary)
          }
          .padding(CalovanSpacing.md)
          .background(CalovanColors.elevated)
          .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
        }

        if let confluence = state.confluence {
          VStack(alignment: .leading, spacing: CalovanSpacing.xs) {
            DetailRow(
              label: "Jev verdict",
              value:
                "\(signalDirectionLabel(confluence.direction)) · \(Int((confluence.confidence * 100).rounded()))%"
            )
          }
          .padding(CalovanSpacing.md)
          .background(CalovanColors.elevated)
          .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
        } else if let confErr = state.confluenceError {
          ActionNoticeView(message: confErr, tone: .info)
        }

        if let error = state.error {
          ActionNoticeView(message: error, tone: .alert)
        }

        HStack(spacing: CalovanSpacing.sm) {
          CalovanButton(
            text: "Evaluate now",
            action: { onIntent(StrategiesIntentEvaluate.shared) },
            style: .outline,
            enabled: !state.working,
            working: state.working
          )

          CalovanButton(
            text: state.active ? "Pause" : "Resume",
            action: {
              onIntent(state.active ? StrategiesIntentPause.shared : StrategiesIntentResume.shared)
            },
            style: .outline
          )
        }

        CalovanButton(
          text: "Open Auto-Trading",
          action: {
            onDismiss()
            onOpenAutoTrading()
          }
        )

        CalovanButton(text: "Close", action: onDismiss, style: .outline)
      }
    }
  }

  private func strategyName(_ kind: StrategiesStrategyKind) -> String {
    switch kind {
    case .macdCrossover: return "MACD"
    case .rsiReversal: return "RSI"
    case .momentumPullback: return "Momentum"
    default: return kind.name
    }
  }

  private func signalDirectionLabel(_ direction: StrategiesStrategyDirection) -> String {
    switch direction {
    case .buy: return "Buy"
    case .sell: return "Sell"
    default: return "Wait"
    }
  }

  private func signalDirectionColor(_ direction: StrategiesStrategyDirection) -> Color {
    switch direction {
    case .buy: return CalovanColors.positive
    case .sell: return CalovanColors.negative
    default: return CalovanColors.textSecondary
    }
  }
}
