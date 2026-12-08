import SharedLogic
import SwiftUI

struct AutoTradingSheetView: View {
  let runtime: IosCalovanRuntime
  let market: Market
  let timeframe: ChartTimeframe
  let account: String?
  let onDismiss: () -> Void

  @State private var holder: ScopedViewModelHolder<AutoTradingViewModel>? = nil
  @State private var state: AutoTradingUiState? = nil
  @State private var showLimitsSheet = false

  private static let supportedStrategies: [StrategiesStrategyKind] = [
    .macdCrossover,
    .rsiReversal,
    .momentumPullback,
  ]

  var body: some View {
    CalovanSheetContainer(title: "Auto-Trading · \(market.symbol)") {
      if let state, let vm = holder?.viewModel {
        content(state: state, onIntent: vm.onIntent)
      } else {
        VStack(spacing: CalovanSpacing.sm) {
          ProgressView().tint(CalovanColors.positive)
          Text("Loading auto-trading…")
            .font(CalovanTypography.bodySmall)
            .foregroundStyle(CalovanColors.textSecondary)
        }
        .frame(maxWidth: .infinity, minHeight: 220)
      }
    }
    .task(id: "\(market.id)|\(timeframe.durationMs)|\(account ?? "")") {
      let scoped = holder ?? ScopedViewModelHolder(runtime: runtime) { $0.autoTradingViewModel() }
      holder = scoped
      let vm = scoped.viewModel
      vm.onIntent(
        intent: AutoTradingIntentBind(
          market: market, timeframeMs: timeframe.durationMs, account: account))
      await collectStateFlow(vm.uiState) { newState in
        state = newState
      }
    }
    .onDisappear {
      holder = nil
    }
  }

  @ViewBuilder
  private func content(state: AutoTradingUiState, onIntent: @escaping (AutoTradingIntent) -> Void)
    -> some View
  {
    let cfg = state.config
    let symbol = market.symbol
    let quote = market.quoteAsset ?? "USDC"

    ScrollView(showsIndicators: false) {
      VStack(alignment: .leading, spacing: CalovanSpacing.md) {
        CalovanSegmentedControl(
          options: [StrategiesAutoRunMode.simulation, .real],
          selected: cfg.mode,
          label: { $0 == .simulation ? "Simulation" : "Real" },
          onSelect: { nextMode in
            onIntent(
              AutoTradingIntentConfigure(
                config: AutoTradingPresentationKt.createAutoRunConfig(
                  strategy: cfg.strategy,
                  mode: nextMode,
                  orderSize: cfg.orderSize,
                  maxPositionSize: cfg.maxPositionSize,
                  maxTotalNotional: cfg.maxTotalNotional,
                  maxOrders: cfg.maxOrders,
                  durationMinutes: cfg.durationMinutes,
                  cooldownSeconds: cfg.cooldownSeconds,
                  slippageBps: cfg.slippageBps,
                  leverage: nextMode == .simulation ? 1 : cfg.leverage,
                  minConfidence: cfg.minConfidence
                )))
          }
        )
        .disabled(state.active || state.starting)

        ScrollView(.horizontal, showsIndicators: false) {
          HStack(spacing: CalovanSpacing.xs) {
            ForEach(Self.supportedStrategies, id: \.self) { kind in
              CalovanChip(
                text: strategyLabel(kind),
                selected: cfg.strategy == kind,
                enabled: !state.active && !state.starting,
                action: {
                  onIntent(
                    AutoTradingIntentConfigure(
                      config: AutoTradingPresentationKt.createAutoRunConfig(
                        strategy: kind,
                        mode: cfg.mode,
                        orderSize: cfg.orderSize,
                        maxPositionSize: cfg.maxPositionSize,
                        maxTotalNotional: cfg.maxTotalNotional,
                        maxOrders: cfg.maxOrders,
                        durationMinutes: cfg.durationMinutes,
                        cooldownSeconds: cfg.cooldownSeconds,
                        slippageBps: cfg.slippageBps,
                        leverage: cfg.leverage,
                        minConfidence: cfg.minConfidence
                      )))
                }
              )
            }
          }
        }

        heroCard(state: state, symbol: symbol, quote: quote)

        if cfg.mode == .real, let unavailable = state.realUnavailableReason, !state.active {
          ActionNoticeView(message: unavailable, tone: .info)
        }

        if let error = state.error {
          ActionNoticeView(message: error, tone: .alert)
        } else if let notice = state.notice {
          ActionNoticeView(message: notice, tone: .info)
        }

        HStack(spacing: CalovanSpacing.sm) {
          if state.active {
            CalovanButton(
              text: "Pause",
              action: { onIntent(AutoTradingIntentPause.shared) },
              style: .sell
            )
          } else {
            CalovanButton(
              text: cfg.mode == .real ? "Review & start real" : "Start simulation",
              action: { onIntent(AutoTradingIntentReviewStart.shared) },
              enabled: !state.starting
                && (cfg.mode == .simulation || state.realUnavailableReason == nil),
              working: state.starting
            )
          }

          if state.needsReset && !state.active {
            CalovanButton(
              text: "Reset",
              action: { onIntent(AutoTradingIntentReset.shared) },
              style: .outline
            )
          }
        }

        if !state.candles.isEmpty {
          AutoChartCanvasView(candles: state.candles, markers: state.markers)
        }

        if let confluence = state.confluence {
          confluenceCard(confluence: confluence)
        }

        metricsGrid(state: state, symbol: symbol, quote: quote)

        limitsSummaryCard(config: cfg, symbol: symbol, active: state.active) {
          showLimitsSheet = true
        }

        if !state.activity.isEmpty {
          VStack(alignment: .leading, spacing: CalovanSpacing.xs) {
            Text("Recent activity")
              .font(CalovanTypography.labelLarge)
              .foregroundStyle(CalovanColors.textSecondary)

            ForEach(Array(state.activity.prefix(12).enumerated()), id: \.offset) { _, event in
              activityRow(event)
            }
          }
        }

        Text(
          "Automated strategies execute locally based on closed candle signals. Real mode places signed on-chain orders within your configured limits."
        )
        .font(CalovanTypography.labelSmall)
        .foregroundStyle(CalovanColors.textTertiary)
        .padding(.top, CalovanSpacing.xs)

        CalovanButton(text: "Close", action: onDismiss, style: .outline)
      }
    }
    .background {
      Color.clear.sheet(isPresented: $showLimitsSheet) {
        AutoLimitsSheetView(
          config: cfg,
          symbol: symbol,
          active: state.active,
          onSave: { newConfig in
            onIntent(AutoTradingIntentConfigure(config: newConfig))
          },
          onDismiss: { showLimitsSheet = false }
        )
        .presentationDetents([.large])
        .presentationBackground(CalovanColors.surface)
      }
    }
    .background {
      Color.clear.sheet(
        isPresented: Binding(
          get: { state.reviewOpen },
          set: { open in
            if !open { onIntent(AutoTradingIntentDismissReview.shared) }
          }
        )
      ) {
        AutoRealReviewSheetView(state: state, symbol: symbol, onIntent: onIntent)
          .presentationDetents([.medium, .large])
          .presentationBackground(CalovanColors.surface)
      }
    }
  }

  private func heroCard(state: AutoTradingUiState, symbol: String, quote: String) -> some View {
    let totalPnl = AutoTradingPresentationKt.totalAutoPnl(
      realized: state.realizedPnl, unrealized: state.unrealizedPnl)?.doubleValue
    let pnlColor: Color = {
      guard let totalPnl else { return CalovanColors.textPrimary }
      if totalPnl > 0 { return CalovanColors.positive }
      if totalPnl < 0 { return CalovanColors.negative }
      return CalovanColors.textPrimary
    }()

    return VStack(alignment: .leading, spacing: CalovanSpacing.sm) {
      HStack {
        Text(state.status)
          .font(CalovanTypography.labelLarge)
          .foregroundStyle(state.active ? CalovanColors.positive : CalovanColors.textSecondary)
        Spacer()
        Text(timeframe.label)
          .font(CalovanTypography.labelSmall)
          .monospacedDigit()
          .foregroundStyle(CalovanColors.textTertiary)
      }

      if let totalPnl {
        Text(AutoTradingPresentationKt.signedAutoMoney(value: totalPnl, quote: quote))
          .font(CalovanTypography.headlineMedium)
          .monospacedDigit()
          .foregroundStyle(pnlColor)
      } else {
        Text(state.markPrice.map { MarketsRepositoryKt.formatPrice(value: Double($0) ?? 0) } ?? "—")
          .font(CalovanTypography.headlineMedium)
          .monospacedDigit()
          .foregroundStyle(CalovanColors.textPrimary)
      }

      if let decision = state.decision {
        HStack(spacing: CalovanSpacing.xs) {
          Text(decisionHeadline(decision))
            .font(CalovanTypography.labelMedium)
            .foregroundStyle(decisionColor(decision.outcome))
          Spacer()
          Text(
            AutoTradingPresentationKt.formatLocalClock(
              unixMs: decision.closedAtMs, includeSeconds: false)
          )
          .font(CalovanTypography.labelSmall)
          .monospacedDigit()
          .foregroundStyle(CalovanColors.textTertiary)
        }
      }
    }
    .padding(CalovanSpacing.md)
    .background(CalovanColors.elevated)
    .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
    .overlay(
      RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
        .stroke(CalovanColors.borderSubtle, lineWidth: 1)
    )
  }

  private func confluenceCard(confluence: StrategiesConfluenceEvaluation) -> some View {
    let directions: [StrategiesStrategyDirection] = [.buy, .sell, .wait]

    return VStack(alignment: .leading, spacing: CalovanSpacing.sm) {
      HStack {
        Text("Jev confluence")
          .font(CalovanTypography.titleMedium)
          .foregroundStyle(CalovanColors.textPrimary)
        Spacer()
        Text("\(Int((confluence.confidence * 100).rounded()))% conf")
          .font(CalovanTypography.labelSmall)
          .monospacedDigit()
          .foregroundStyle(directionColor(confluence.direction))
      }

      ForEach(directions, id: \.self) { dir in
        let prob = confluence.probabilities[dir]?.doubleValue ?? 0
        HStack(spacing: CalovanSpacing.sm) {
          Text(directionLabel(dir))
            .font(CalovanTypography.labelSmall)
            .foregroundStyle(CalovanColors.textSecondary)
            .frame(width: 40, alignment: .leading)

          GeometryReader { geo in
            ZStack(alignment: .leading) {
              RoundedRectangle(cornerRadius: 3)
                .fill(CalovanColors.surface)
              RoundedRectangle(cornerRadius: 3)
                .fill(directionColor(dir))
                .frame(width: max(0, min(1, prob)) * geo.size.width)
            }
          }
          .frame(height: 6)

          Text("\(Int((prob * 100).rounded()))%")
            .font(CalovanTypography.labelSmall)
            .monospacedDigit()
            .foregroundStyle(CalovanColors.textPrimary)
            .frame(width: 38, alignment: .trailing)
        }
      }
    }
    .padding(CalovanSpacing.md)
    .background(CalovanColors.elevated)
    .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
  }

  private func metricsGrid(state: AutoTradingUiState, symbol: String, quote: String) -> some View {
    LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: CalovanSpacing.sm) {
      metricTile(label: "Orders", value: "\(state.orders) / \(state.config.maxOrders)")
      metricTile(
        label: "Notional",
        value:
          "\(AutoTradingPresentationKt.formatAutoAmount(value: state.consumedNotional)) \(quote)")
      metricTile(label: "Position", value: "\(state.positionSize) \(symbol)")
      metricTile(
        label: "Model calls",
        value: state.modelLatencyMs.map { "\(state.modelCalls) · \($0.int64Value)ms" }
          ?? "\(state.modelCalls)"
      )
    }
  }

  private func metricTile(label: String, value: String) -> some View {
    VStack(alignment: .leading, spacing: 2) {
      Text(label)
        .font(CalovanTypography.labelSmall)
        .foregroundStyle(CalovanColors.textSecondary)
      Text(value)
        .font(CalovanTypography.labelSmall)
        .monospacedDigit()
        .foregroundStyle(CalovanColors.textPrimary)
    }
    .padding(CalovanSpacing.sm)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(CalovanColors.elevated)
    .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.sm, style: .continuous))
  }

  private func limitsSummaryCard(
    config: StrategiesAutoRunConfig,
    symbol: String,
    active: Bool,
    onEdit: @escaping () -> Void
  ) -> some View {
    Button(action: onEdit) {
      HStack {
        VStack(alignment: .leading, spacing: 2) {
          Text("Run limits")
            .font(CalovanTypography.titleMedium)
            .foregroundStyle(CalovanColors.textPrimary)
          Text(
            "\(config.orderSize) \(symbol) / order · max \(config.maxTotalNotional) USDC · \(config.durationMinutes)m"
          )
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(CalovanColors.textSecondary)
        }
        Spacer()
        Text(active ? "View" : "Edit")
          .font(CalovanTypography.labelLarge)
          .foregroundStyle(CalovanColors.positive)
      }
      .padding(CalovanSpacing.md)
      .background(CalovanColors.elevated)
      .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
    }
    .buttonStyle(.calovanPress)
  }

  private func activityRow(_ event: AutoActivity) -> some View {
    HStack(alignment: .top, spacing: CalovanSpacing.sm) {
      Text(activityTag(event.outcome))
        .font(CalovanTypography.labelSmall)
        .foregroundStyle(decisionColor(event.outcome))
        .padding(.horizontal, 6)
        .padding(.vertical, 2)
        .background(decisionColor(event.outcome).opacity(0.14))
        .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))

      VStack(alignment: .leading, spacing: 2) {
        Text(event.message)
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(CalovanColors.textPrimary)
        Text(AutoTradingPresentationKt.formatLocalClock(unixMs: event.atMs, includeSeconds: true))
          .font(CalovanTypography.labelSmall)
          .monospacedDigit()
          .foregroundStyle(CalovanColors.textTertiary)
      }
      Spacer()
    }
    .padding(.vertical, 4)
  }
}

private struct AutoChartCanvasView: View {
  let candles: [StrategiesStrategyCandle]
  let markers: [AutoMarker]

  var body: some View {
    Canvas { context, size in
      guard candles.count >= 2 else { return }
      let closes = candles.map(\.close)
      let minPrice = closes.min() ?? 0
      let maxPrice = closes.max() ?? 1
      let span = max(maxPrice - minPrice, 1e-9)

      var path = Path()
      for (index, candle) in candles.enumerated() {
        let x = CGFloat(index) / CGFloat(candles.count - 1) * size.width
        let normY = (candle.close - minPrice) / span
        let y = size.height - CGFloat(normY) * (size.height - 16) - 8
        if index == 0 {
          path.move(to: CGPoint(x: x, y: y))
        } else {
          path.addLine(to: CGPoint(x: x, y: y))
        }
      }
      context.stroke(path, with: .color(CalovanColors.positive), lineWidth: 1.8)

      let markerByTime = Dictionary(grouping: markers, by: \.closedAtMs)
      for (index, candle) in candles.enumerated() {
        guard let hit = markerByTime[candle.closeTimeMs]?.last else { continue }
        let x = CGFloat(index) / CGFloat(candles.count - 1) * size.width
        let normY = (candle.close - minPrice) / span
        let y = size.height - CGFloat(normY) * (size.height - 16) - 8
        let dotRect = CGRect(x: x - 4, y: y - 4, width: 8, height: 8)
        let color = hit.direction == .sell ? CalovanColors.negative : CalovanColors.positive
        context.fill(Path(ellipseIn: dotRect), with: .color(color))
      }
    }
    .frame(height: 112)
    .padding(CalovanSpacing.sm)
    .background(CalovanColors.elevated)
    .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
  }
}

private struct AutoRealReviewSheetView: View {
  let state: AutoTradingUiState
  let symbol: String
  let onIntent: (AutoTradingIntent) -> Void

  var body: some View {
    let cfg = state.config
    CalovanSheetContainer(title: "Start real auto-trading?") {
      VStack(alignment: .leading, spacing: CalovanSpacing.md) {
        ActionNoticeView(
          message:
            "Real mode submits signed orders using your active trading account within the caps below.",
          tone: .info
        )

        DetailRow(label: "Strategy", value: strategyLabel(cfg.strategy))
        DetailRow(label: "Order size", value: "\(cfg.orderSize) \(symbol)")
        DetailRow(label: "Max position", value: "\(cfg.maxPositionSize) \(symbol)")
        DetailRow(label: "Max notional", value: "\(cfg.maxTotalNotional) USDC")
        DetailRow(label: "Max orders", value: "\(cfg.maxOrders)")
        DetailRow(label: "Leverage", value: "\(cfg.leverage)x")

        CalovanButton(
          text: "Start real run",
          action: { onIntent(AutoTradingIntentConfirmStart.shared) },
          enabled: !state.starting,
          working: state.starting
        )

        CalovanButton(
          text: "Cancel",
          action: { onIntent(AutoTradingIntentDismissReview.shared) },
          style: .outline,
          enabled: !state.starting
        )
      }
    }
  }
}

private func strategyLabel(_ kind: StrategiesStrategyKind) -> String {
  switch kind {
  case .macdCrossover: return "MACD"
  case .rsiReversal: return "RSI"
  case .momentumPullback: return "Momentum"
  default: return kind.name
  }
}

private func directionLabel(_ direction: StrategiesStrategyDirection) -> String {
  switch direction {
  case .buy: return "Buy"
  case .sell: return "Sell"
  default: return "Wait"
  }
}

private func directionColor(_ direction: StrategiesStrategyDirection) -> Color {
  switch direction {
  case .buy: return CalovanColors.positive
  case .sell: return CalovanColors.negative
  default: return CalovanColors.textSecondary
  }
}

private func decisionColor(_ outcome: AutoOutcome) -> Color {
  switch outcome {
  case .acted: return CalovanColors.positive
  case .vetoed: return CalovanColors.negative
  case .waiting, .late, .skipped: return CalovanColors.textSecondary
  default: return CalovanColors.textSecondary
  }
}

private func decisionHeadline(_ decision: AutoDecision) -> String {
  switch decision.outcome {
  case .acted: return "Acted · \(directionLabel(decision.direction))"
  case .vetoed: return "Vetoed · \(directionLabel(decision.direction))"
  case .late: return "Skipped late candle"
  case .skipped: return "Skipped by risk check"
  default: return "Waiting for signal"
  }
}

private func activityTag(_ outcome: AutoOutcome) -> String {
  switch outcome {
  case .acted: return "ACT"
  case .vetoed: return "VETO"
  case .late: return "LATE"
  case .skipped: return "SKIP"
  default: return "WAIT"
  }
}
