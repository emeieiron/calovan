import SharedLogic
import SwiftUI

struct PredictionTradeSheetView: View {
  let state: PredictionDetailUiState
  let onIntent: (PredictionDetailIntent) -> Void
  let onOpenSetup: () -> Void
  let onFinishSetup: (SetupNeed) -> Void

  var body: some View {
    if let market = state.selectedMarket {
      let title = state.receipt != nil ? "Order submitted" : (market.outcomeLabel ?? market.title)
      CalovanSheetContainer(title: title) {
        if let receipt = state.receipt {
          receiptContent(receipt)
        } else {
          orderFormContent(market)
        }
      }
      .interactiveDismissDisabled(state.submitting)
    }
  }

  private func receiptContent(_ receipt: PredictionOrderReceipt) -> some View {
    VStack(alignment: .leading, spacing: 14) {
      DetailRow(label: "Outcome", value: receipt.side.label)
      DetailRow(
        label: "Shares",
        value: MarketsRepositoryKt.formatQuantity(value: receipt.estimatedContracts, decimals: 8))
      DetailRow(
        label: "Cost", value: MarketsRepositoryKt.formatBalance(value: receipt.orderCostUsd))
      if receipt.estimatedFeeUsd > 0 {
        DetailRow(
          label: "Estimated fee",
          value: MarketsRepositoryKt.formatBalance(value: receipt.estimatedFeeUsd))
      }
      CalovanButton(
        text: "Done",
        action: { onIntent(PredictionDetailIntentDismissReceipt.shared) }
      )
      .padding(.top, 8)
    }
  }

  private func orderFormContent(_ market: PredictionMarketOption) -> some View {
    VStack(alignment: .leading, spacing: 14) {
      if state.isBuy {
        CalovanSegmentedControl(
          options: [PredictionOutcomeSide.yes, PredictionOutcomeSide.no],
          selected: state.selectedSide,
          label: { side in
            let price = side == .yes ? market.yesPriceUsd : market.noPriceUsd
            return "\(side.label) · \(PredictionModelsKt.formatPredictionCents(priceUsd: price))"
          },
          onSelect: { side in
            onIntent(PredictionDetailIntentSelectSide(side: side))
          }
        )
      }

      CalovanTextField(
        text: Binding(
          get: { state.stakeInput },
          set: { onIntent(PredictionDetailIntentChangeStake(value: $0)) }
        ),
        label: state.isBuy ? "Amount (USD)" : "Target proceeds (USD)",
        placeholder: "5.00",
        isError: state.belowMinimumStake || state.exceedsBalance,
        enabled: !state.submitting,
        keyboardType: .decimalPad
      )

      if state.isBuy {
        HStack(spacing: 8) {
          ForEach([10.0, 25.0, 50.0, 100.0], id: \.self) { preset in
            Button {
              onIntent(PredictionDetailIntentPresetStake(amountUsd: preset))
            } label: {
              Text("$\(Int(preset))")
                .font(CalovanTypography.labelLarge)
                .monospacedDigit()
                .foregroundStyle(CalovanColors.textPrimary)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 10)
                .background(CalovanColors.elevated)
                .clipShape(Capsule())
            }
            .buttonStyle(.calovanPress)
            .disabled(state.submitting)
          }
        }
      }

      VStack(spacing: 6) {
        DetailRow(
          label: "Share price",
          value: PredictionModelsKt.formatPredictionCents(priceUsd: state.sharePriceUsd)
        )
        DetailRow(
          label: "Estimated shares",
          value: MarketsRepositoryKt.formatQuantity(value: state.estimatedContracts, decimals: 8)
        )
        DetailRow(
          label: "Max payout if \(state.selectedSide.label)",
          value: MarketsRepositoryKt.formatBalance(value: state.estimatedMaxPayoutUsd)
        )
      }
      .padding(14)
      .background(CalovanColors.elevated)
      .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))

      if state.belowMinimumStake {
        ActionNoticeView(message: "Minimum buy order is $5.00.", tone: .alert)
      } else if state.exceedsBalance {
        ActionNoticeView(
          message:
            "Amount exceeds available USDC (\(MarketsRepositoryKt.formatBalance(value: state.availableUsd))).",
          tone: .alert
        )
      } else if let tradeError = state.tradeError {
        ActionNoticeView(message: tradeError, tone: .alert)
      }

      let actionLabel =
        state.submitting
        ? "Submitting…"
        : "\(state.isBuy ? "Buy" : "Sell") \(state.selectedSide.label)"
      let buttonStyle: CalovanButtonStyleKind = {
        if !state.isBuy { return .primary }
        return state.selectedSide == .yes ? .buy : .sell
      }()
      CalovanButton(
        text: actionLabel,
        action: {
          if let need = state.setupNeed {
            onIntent(PredictionDetailIntentCloseTradeSheet.shared)
            onFinishSetup(need)
          } else if !state.hasWallet {
            onIntent(PredictionDetailIntentCloseTradeSheet.shared)
            onOpenSetup()
          } else {
            onIntent(PredictionDetailIntentSubmitOrder.shared)
          }
        },
        style: buttonStyle,
        enabled: state.needsSetup ? (!state.submitting && state.canTradeSelectedMarket) : state.canSubmit,
        working: state.submitting
      )
    }
  }
}
