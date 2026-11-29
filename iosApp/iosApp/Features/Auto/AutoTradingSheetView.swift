import SharedLogic
import SwiftUI

struct AutoTradingSheetView: View {
  let runtime: IosFlareRuntime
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
    FlareSheetContainer(title: "Auto-Trading · \(market.symbol)") {
      if let state, let vm = holder?.viewModel {
        content(state: state, onIntent: vm.onIntent)
      } else {
        VStack(spacing: FlareSpacing.sm) {
          ProgressView().tint(FlareColors.positive)
          Text("Loading auto-trading…")
            .font(FlareTypography.bodySmall)
            .foregroundStyle(FlareColors.textSecondary)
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
      VStack(alignment: .leading, spacing: FlareSpacing.md) {
        FlareSegmentedControl(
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
          HStack(spacing: FlareSpacing.xs) {
            ForEach(Self.supportedStrategies, id: \.self) { kind in
              FlareChip(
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

        HStack(spacing: FlareSpacing.sm) {
          if state.active {
            FlareButton(
              text: "Pause",
              action: { onIntent(AutoTradingIntentPause.shared) },
              style: .sell
            )
          } else {
            FlareButton(
              text: cfg.mode == .real ? "Review & start real" : "Start simulation",
              action: { onIntent(AutoTradingIntentReviewStart.shared) },
              enabled: !state.starting
                && (cfg.mode == .simulation || state.realUnavailableReason == nil),
              working: state.starting
            )
          }

          if state.needsReset && !state.active {
            FlareButton(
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
          VStack(alignment: .leading, spacing: FlareSpacing.xs) {
            Text("Recent activity")
              .font(FlareTypography.labelLarge)
              .foregroundStyle(FlareColors.textSecondary)

            ForEach(Array(state.activity.prefix(12).enumerated()), id: \.offset) { _, event in
              activityRow(event)
            }
          }
        }

        Text(
          "Automated strategies execute locally based on closed candle signals. Real mode places signed on-chain orders within your configured limits."
        )
        .font(FlareTypography.labelSmall)
        .foregroundStyle(FlareColors.textTertiary)
        .padding(.top, FlareSpacing.xs)

        FlareButton(text: "Close", action: onDismiss, style: .outline)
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
        .presentationBackground(FlareColors.surface)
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
          .presentationBackground(FlareColors.surface)
      }
    }
  }

  private func heroCard(state: AutoTradingUiState, symbol: String, quote: String) -> some View {
    let totalPnl = AutoTradingPresentationKt.totalAutoPnl(
      realized: state.realizedPnl, unrealized: state.unrealizedPnl)?.doubleValue
    let pnlColor: Color = {
      guard let totalPnl else { return FlareColors.textPrimary }
      if totalPnl > 0 { return FlareColors.positive }
      if totalPnl < 0 { return FlareColors.negative }
      return FlareColors.textPrimary
    }()

    return VStack(alignment: .leading, spacing: FlareSpacing.sm) {
      HStack {
        Text(state.status)
          .font(FlareTypography.labelLarge)
          .foregroundStyle(state.active ? FlareColors.positive : FlareColors.textSecondary)
        Spacer()
        Text(timeframe.label)
          .font(FlareTypography.labelSmall)
          .monospacedDigit()
          .foregroundStyle(FlareColors.textTertiary)
      }

      if let totalPnl {
        Text(AutoTradingPresentationKt.signedAutoMoney(value: totalPnl, quote: quote))
          .font(FlareTypography.headlineMedium)
          .monospacedDigit()
          .foregroundStyle(pnlColor)
      } else {
        Text(state.markPrice.map { MarketsRepositoryKt.formatPrice(value: Double($0) ?? 0) } ?? "—")
          .font(FlareTypography.headlineMedium)
          .monospacedDigit()
          .foregroundStyle(FlareColors.textPrimary)
      }

      if let decision = state.decision {
        HStack(spacing: FlareSpacing.xs) {
          Text(decisionHeadline(decision))
            .font(FlareTypography.labelMedium)
            .foregroundStyle(decisionColor(decision.outcome))
          Spacer()
          Text(
            AutoTradingPresentationKt.formatLocalClock(
              unixMs: decision.closedAtMs, includeSeconds: false)
          )
          .font(FlareTypography.labelSmall)
          .monospacedDigit()
          .foregroundStyle(FlareColors.textTertiary)
        }
      }
    }
    .padding(FlareSpacing.md)
    .background(FlareColors.elevated)
    .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))
    .overlay(
      RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
        .stroke(FlareColors.borderSubtle, lineWidth: 1)
    )
  }

  private func confluenceCard(confluence: StrategiesConfluenceEvaluation) -> some View {
    let directions: [StrategiesStrategyDirection] = [.buy, .sell, .wait]

    return VStack(alignment: .leading, spacing: FlareSpacing.sm) {
      HStack {
        Text("Jev confluence")
          .font(FlareTypography.titleMedium)
          .foregroundStyle(FlareColors.textPrimary)
        Spacer()
        Text("\(Int((confluence.confidence * 100).rounded()))% conf")
          .font(FlareTypography.labelSmall)
          .monospacedDigit()
          .foregroundStyle(directionColor(confluence.direction))
      }

      ForEach(directions, id: \.self) { dir in
        let prob = confluence.probabilities[dir]?.doubleValue ?? 0
        HStack(spacing: FlareSpacing.sm) {
          Text(directionLabel(dir))
            .font(FlareTypography.labelSmall)
            .foregroundStyle(FlareColors.textSecondary)
            .frame(width: 40, alignment: .leading)

          GeometryReader { geo in
            ZStack(alignment: .leading) {
              RoundedRectangle(cornerRadius: 3)
                .fill(FlareColors.surface)
              RoundedRectangle(cornerRadius: 3)
                .fill(directionColor(dir))
                .frame(width: max(0, min(1, prob)) * geo.size.width)
            }
          }
          .frame(height: 6)

          Text("\(Int((prob * 100).rounded()))%")
            .font(FlareTypography.labelSmall)
            .monospacedDigit()
            .foregroundStyle(FlareColors.textPrimary)
            .frame(width: 38, alignment: .trailing)
        }
      }
    }
    .padding(FlareSpacing.md)
    .background(FlareColors.elevated)
    .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))
  }

  private func metricsGrid(state: AutoTradingUiState, symbol: String, quote: String) -> some View {
    LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: FlareSpacing.sm) {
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
        .font(FlareTypography.labelSmall)
        .foregroundStyle(FlareColors.textSecondary)
      Text(value)
        .font(FlareTypography.labelSmall)
        .monospacedDigit()
        .foregroundStyle(FlareColors.textPrimary)
    }
    .padding(FlareSpacing.sm)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(FlareColors.elevated)
    .clipShape(RoundedRectangle(cornerRadius: FlareRadius.sm, style: .continuous))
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
            .font(FlareTypography.titleMedium)
            .foregroundStyle(FlareColors.textPrimary)
          Text(
            "\(config.orderSize) \(symbol) / order · max \(config.maxTotalNotional) USDC · \(config.durationMinutes)m"
          )
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textSecondary)
        }
        Spacer()
        Text(active ? "View" : "Edit")
          .font(FlareTypography.labelLarge)
          .foregroundStyle(FlareColors.positive)
      }
      .padding(FlareSpacing.md)
      .background(FlareColors.elevated)
      .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))
    }
    .buttonStyle(.flarePress)
  }

  private func activityRow(_ event: AutoActivity) -> some View {
    HStack(alignment: .top, spacing: FlareSpacing.sm) {
      Text(activityTag(event.outcome))
        .font(FlareTypography.labelSmall)
        .foregroundStyle(decisionColor(event.outcome))
        .padding(.horizontal, 6)
        .padding(.vertical, 2)
        .background(decisionColor(event.outcome).opacity(0.14))
        .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))

      VStack(alignment: .leading, spacing: 2) {
        Text(event.message)
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textPrimary)
        Text(AutoTradingPresentationKt.formatLocalClock(unixMs: event.atMs, includeSeconds: true))
          .font(FlareTypography.labelSmall)
          .monospacedDigit()
          .foregroundStyle(FlareColors.textTertiary)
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
      context.stroke(path, with: .color(FlareColors.positive), lineWidth: 1.8)

      let markerByTime = Dictionary(grouping: markers, by: \.closedAtMs)
      for (index, candle) in candles.enumerated() {
        guard let hit = markerByTime[candle.closeTimeMs]?.last else { continue }
        let x = CGFloat(index) / CGFloat(candles.count - 1) * size.width
        let normY = (candle.close - minPrice) / span
        let y = size.height - CGFloat(normY) * (size.height - 16) - 8
        let dotRect = CGRect(x: x - 4, y: y - 4, width: 8, height: 8)
        let color = hit.direction == .sell ? FlareColors.negative : FlareColors.positive
        context.fill(Path(ellipseIn: dotRect), with: .color(color))
      }
    }
    .frame(height: 112)
    .padding(FlareSpacing.sm)
    .background(FlareColors.elevated)
    .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))
  }
}

private struct AutoRealReviewSheetView: View {
  let state: AutoTradingUiState
  let symbol: String
  let onIntent: (AutoTradingIntent) -> Void

  var body: some View {
    let cfg = state.config
    FlareSheetContainer(title: "Start real auto-trading?") {
      VStack(alignment: .leading, spacing: FlareSpacing.md) {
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

        FlareButton(
          text: "Start real run",
          action: { onIntent(AutoTradingIntentConfirmStart.shared) },
          enabled: !state.starting,
          working: state.starting
        )

        FlareButton(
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
  case .buy: return FlareColors.positive
  case .sell: return FlareColors.negative
  default: return FlareColors.textSecondary
  }
}

private func decisionColor(_ outcome: AutoOutcome) -> Color {
  switch outcome {
  case .acted: return FlareColors.positive
  case .vetoed: return FlareColors.negative
  case .waiting, .late, .skipped: return FlareColors.textSecondary
  default: return FlareColors.textSecondary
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
