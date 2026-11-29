import SharedLogic
import SwiftUI

struct StrategiesSheetView: View {
  let runtime: IosFlareRuntime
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
    FlareSheetContainer(title: "Strategies · \(market.symbol)") {
      if let state, let vm = holder?.viewModel {
        content(state: state, onIntent: vm.onIntent)
      } else {
        VStack(spacing: FlareSpacing.sm) {
          ProgressView().tint(FlareColors.positive)
          Text("Evaluating signals…")
            .font(FlareTypography.bodySmall)
            .foregroundStyle(FlareColors.textSecondary)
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
      VStack(alignment: .leading, spacing: FlareSpacing.md) {
        ScrollView(.horizontal, showsIndicators: false) {
          HStack(spacing: FlareSpacing.xs) {
            ForEach(Self.supportedStrategies, id: \.self) { kind in
              FlareChip(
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
          VStack(alignment: .leading, spacing: FlareSpacing.xs) {
            HStack {
              Text(signalDirectionLabel(signal.direction))
                .font(FlareTypography.titleMedium)
                .foregroundStyle(signalDirectionColor(signal.direction))
              Spacer()
              if let closedAt = state.baseline?.closedAtMs?.int64Value {
                Text(
                  AutoTradingPresentationKt.formatLocalClock(
                    unixMs: closedAt, includeSeconds: false)
                )
                .font(FlareTypography.labelSmall)
                .monospacedDigit()
                .foregroundStyle(FlareColors.textTertiary)
              }
            }
            Text(signal.reason)
              .font(FlareTypography.bodySmall)
              .foregroundStyle(FlareColors.textSecondary)
          }
          .padding(FlareSpacing.md)
          .background(FlareColors.elevated)
          .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))
        }

        if let confluence = state.confluence {
          VStack(alignment: .leading, spacing: FlareSpacing.xs) {
            DetailRow(
              label: "Jev verdict",
              value:
                "\(signalDirectionLabel(confluence.direction)) · \(Int((confluence.confidence * 100).rounded()))%"
            )
          }
          .padding(FlareSpacing.md)
          .background(FlareColors.elevated)
          .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))
        } else if let confErr = state.confluenceError {
          ActionNoticeView(message: confErr, tone: .info)
        }

        if let error = state.error {
          ActionNoticeView(message: error, tone: .alert)
        }

        HStack(spacing: FlareSpacing.sm) {
          FlareButton(
            text: "Evaluate now",
            action: { onIntent(StrategiesIntentEvaluate.shared) },
            style: .outline,
            enabled: !state.working,
            working: state.working
          )

          FlareButton(
            text: state.active ? "Pause" : "Resume",
            action: {
              onIntent(state.active ? StrategiesIntentPause.shared : StrategiesIntentResume.shared)
            },
            style: .outline
          )
        }

        FlareButton(
          text: "Open Auto-Trading",
          action: {
            onDismiss()
            onOpenAutoTrading()
          }
        )

        FlareButton(text: "Close", action: onDismiss, style: .outline)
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
    case .buy: return FlareColors.positive
    case .sell: return FlareColors.negative
    default: return FlareColors.textSecondary
    }
  }
}
