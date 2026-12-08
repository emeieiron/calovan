import SharedLogic
import SwiftUI

struct OrderEditorView: View {
  let state: TradeUiState
  let side: OrderSide
  let onSideChange: (OrderSide) -> Void
  let onIntent: (TradeIntent) -> Void
  @Binding var exitsOpen: Bool

  var body: some View {
    if let quote = state.quote {
      let isSpot = quote.market.kind == .spot
      let estimate = state.orderEstimate(side: side)
      let inputError = state.orderInputError(side: side)
      let hasExits =
        !state.takeProfitInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        || !state.stopLossInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
      let showNotices =
        (!state.sizeInput.isEmpty && inputError != nil) || state.orderError != nil
        || !state.tradingEnabled

      VStack(alignment: .leading, spacing: 18) {
        VStack(spacing: 10) {
          HStack(spacing: 8) {
            ForEach([OrderSide.buy, .sell], id: \.self) { value in
              let label =
                isSpot
                ? (value == .buy ? "Buy" : "Sell")
                : (value == .buy ? "Buy / Long" : "Sell / Short")
              CalovanChip(
                text: label,
                selected: side == value,
                semanticColor: value == .buy ? CalovanColors.positive : CalovanColors.negative,
                enabled: !state.orderBusy,
                action: { onSideChange(value) }
              )
              .frame(maxWidth: .infinity)
            }
          }

          let orderTypes: [OrderType] = isSpot ? [.market, .limit] : [.market, .limit, .twap]
          HStack(spacing: 8) {
            ForEach(orderTypes, id: \.self) { type in
              CalovanChip(
                text: orderTypeLabel(type),
                selected: state.orderType == type,
                enabled: !state.orderBusy,
                action: { onIntent(TradeIntentSetOrderType(type: type)) }
              )
              .frame(maxWidth: .infinity)
            }
          }
        }

        VStack(alignment: .leading, spacing: 6) {
          let sizeHint =
            "≈ "
            + (state.sizeInput.isEmpty
              ? MarketsRepositoryKt.formatBalance(value: 0)
              : (estimate.map { MarketsRepositoryKt.formatBalance(value: $0.value) } ?? "—"))

          CalovanAmountField(
            value: Binding(
              get: { state.sizeInput },
              set: { onIntent(TradeIntentSetSize(value: $0)) }
            ),
            label: "Size",
            unit: quote.market.symbol,
            enabled: !state.orderBusy,
            valueHint: sizeHint
          )

          HStack {
            Text(quote.market.rules.minimumSize.map { "Min \($0) \(quote.market.symbol)" } ?? "")
              .font(CalovanTypography.labelSmall)
              .foregroundStyle(CalovanColors.textSecondary)
              .lineLimit(1)
            Spacer()
            if let available = state.availableDisplay(side: side) {
              Text("Available \(available)")
                .font(CalovanTypography.labelSmall)
                .monospacedDigit()
                .foregroundStyle(CalovanColors.textSecondary)
                .lineLimit(1)
            }
          }

          if !isSpot,
            let entryStr = state.entryPrice(side: side),
            let entryVal = Double(entryStr),
            let stopVal = Double(state.stopLossInput),
            OrderEntryKt.computeRiskBasedSize(
              entryPrice: entryVal,
              stopPrice: stopVal,
              side: side,
              riskUsd: 10.0,
              sizeDecimals: quote.market.sizeDecimals,
              maxSize: nil
            ) != nil
          {
            RiskSizingRowView(
              hasAccountBalance: (state.quoteBalance?.doubleValue ?? 0) > 0,
              enabled: !state.orderBusy,
              onApplyPercent: { onIntent(TradeIntentApplyRiskPercent(side: side, percent: $0)) },
              onApplyUsd: { onIntent(TradeIntentApplyRiskUsd(side: side, riskUsd: $0)) }
            )
          }

          if state.orderType == .limit {
            CalovanAmountField(
              value: Binding(
                get: { state.limitPriceInput },
                set: { onIntent(TradeIntentSetLimitPrice(value: $0)) }
              ),
              label: "Limit price",
              unit: "USDC",
              enabled: !state.orderBusy
            )
            .padding(.top, 8)

            if let basisNote = state.appliedSetupBasisNote {
              HStack(spacing: 8) {
                Text(basisNote)
                  .font(CalovanTypography.labelSmall)
                  .foregroundStyle(CalovanColors.textSecondary)
                  .lineLimit(2)
                Spacer()
                Button {
                  onIntent(TradeIntentMatchSetupToMark.shared)
                } label: {
                  Text("Match mark")
                    .font(CalovanTypography.labelSmall)
                    .foregroundStyle(CalovanColors.indicatorCyan)
                    .padding(.horizontal, 9)
                    .padding(.vertical, 4)
                    .background(CalovanColors.indicatorCyan.opacity(0.14))
                    .clipShape(Capsule())
                    .overlay(
                      Capsule().stroke(CalovanColors.indicatorCyan.opacity(0.45), lineWidth: 1))
                }
                .buttonStyle(.calovanPress)
                .disabled(state.orderBusy)
              }
              .padding(.horizontal, 10)
              .padding(.vertical, 7)
              .background(CalovanColors.surface)
              .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.sm, style: .continuous))
              .overlay(
                RoundedRectangle(cornerRadius: CalovanRadius.sm, style: .continuous)
                  .stroke(CalovanColors.borderDefault, lineWidth: 1)
              )
              .padding(.top, 4)
            }
          }

          if state.orderType == .twap {
            HStack(spacing: 10) {
              CalovanAmountField(
                value: Binding(
                  get: { state.twapDurationMinutesInput },
                  set: { onIntent(TradeIntentSetTwapDurationMinutes(value: $0)) }
                ),
                label: "Duration",
                unit: "min",
                enabled: !state.orderBusy,
                compact: true
              )
              if state.capabilities.twapInterval {
                CalovanAmountField(
                  value: Binding(
                    get: { state.twapFrequencyMinutesInput },
                    set: { onIntent(TradeIntentSetTwapFrequencyMinutes(value: $0)) }
                  ),
                  label: "Interval",
                  unit: "min",
                  enabled: !state.orderBusy,
                  compact: true
                )
              }
            }
            .padding(.top, 8)

            Text("TWAP divides the order into regular slices across the duration.")
              .font(CalovanTypography.bodySmall)
              .foregroundStyle(CalovanColors.textSecondary)
              .padding(.top, 2)
          }
        }

        if !isSpot {
          LeverageControlView(
            state: state,
            margin: estimate?.margin,
            onChange: { onIntent(TradeIntentSetLeverage(value: $0)) }
          )
        }

        if !isSpot && state.orderType != .twap {
          VStack(alignment: .leading, spacing: 10) {
            Button {
              withAnimation(CalovanMotion.move) {
                exitsOpen.toggle()
              }
            } label: {
              HStack {
                Text(hasExits ? "Take profit & stop loss set" : "Take profit / Stop loss")
                  .font(CalovanTypography.bodyMedium)
                  .foregroundStyle(hasExits ? CalovanColors.textPrimary : CalovanColors.textSecondary)
                Spacer()
                Image(systemName: "chevron.down")
                  .font(.system(size: 13, weight: .semibold))
                  .foregroundStyle(CalovanColors.textSecondary)
                  .rotationEffect(.degrees(exitsOpen ? 180 : 0))
              }
              .frame(minHeight: 40)
              .contentShape(Rectangle())
            }
            .buttonStyle(.calovanPress)
            .disabled(state.orderBusy)

            if exitsOpen {
              OrderExitsSectionView(
                takeProfit: state.takeProfitInput,
                stopLoss: state.stopLossInput,
                onTakeProfitChange: { onIntent(TradeIntentSetTakeProfit(value: $0)) },
                onStopLossChange: { onIntent(TradeIntentSetStopLoss(value: $0)) },
                profit: estimate?.profit?.doubleValue,
                loss: estimate?.loss?.doubleValue,
                estLiquidation: estimate?.estLiquidationPrice?.doubleValue,
                enabled: !state.orderBusy
              )
            }
          }
        }

        if showNotices {
          VStack(alignment: .leading, spacing: 10) {
            if !state.sizeInput.isEmpty, let inputError {
              ActionNoticeView(message: inputError, tone: .alert)
            }
            if let orderError = state.orderError {
              ActionNoticeView(message: orderError, tone: .alert)
            }
            if !state.tradingEnabled && state.tradingKeyAddress != nil {
              ActionNoticeView(
                message: "Waiting for live market depth before placing an order.",
                tone: .info
              )
            }
          }
        }
      }
    }
  }

  private func orderTypeLabel(_ type: OrderType) -> String {
    switch type {
    case .twap: return "TWAP"
    case .limit: return "Limit"
    case .market: return "Market"
    }
  }
}
