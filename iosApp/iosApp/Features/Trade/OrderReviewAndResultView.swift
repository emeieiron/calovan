import SharedLogic
import SwiftUI

struct OrderReviewStatusView: View {
  let state: TradeUiState
  let side: OrderSide
  let venue: VenueDescriptor
  let minHeight: CGFloat

  var body: some View {
    if let quote = state.quote {
      let estimate = state.orderEstimate(side: side)
      let isSpot = quote.market.kind == .spot
      let exits =
        !isSpot
        && (!state.takeProfitInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
          || !state.stopLossInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)

      VStack(alignment: .leading, spacing: 20) {
        VStack(alignment: .leading, spacing: 4) {
          Text(TradePresentationKt.formatOrderSummaryTitle(state: state, side: side))
            .font(CalovanTypography.titleLarge)
            .foregroundStyle(side == .buy ? CalovanColors.positive : CalovanColors.negative)
          Text(TradePresentationKt.formatOrderSummarySubtitle(state: state, side: side))
            .font(CalovanTypography.bodyMedium)
            .foregroundStyle(CalovanColors.textSecondary)
        }

        VStack(spacing: 0) {
          DetailRow(
            label: state.orderType == .limit ? "Limit price" : "Estimated entry",
            value: estimate.map { MarketsRepositoryKt.formatPrice(value: $0.entryPrice) } ?? "—"
          )
          DetailRow(
            label: "Order value",
            value: estimate.map { MarketsRepositoryKt.formatBalance(value: $0.value) } ?? "—"
          )
          if !isSpot {
            DetailRow(
              label: "Estimated margin",
              value: estimate.map { MarketsRepositoryKt.formatBalance(value: $0.margin) } ?? "—"
            )
          }
          if state.orderType == .market {
            DetailRow(
              label: "Maximum entry slippage", value: "\(Double(state.slippageBps) / 100.0)%")
            if let bound = TradePresentationKt.orderMarketPriceBound(state: state) {
              DetailRow(
                label: side == .buy ? "Maximum buy price" : "Minimum sell price",
                value: Double(bound).map { MarketsRepositoryKt.formatPrice(value: $0) } ?? bound
              )
            }
          }
          if state.orderType == .twap {
            DetailRow(label: "TWAP duration", value: "\(state.twapDurationMinutesInput) min")
            if state.capabilities.twapInterval {
              DetailRow(label: "Slice interval", value: "\(state.twapFrequencyMinutesInput) min")
            }
          }
          if state.showsNetworkFees || state.feeReview != nil {
            DetailRow(
              label: "Fees",
              value: state.orderNetworkFeeText(chain: venue.chain),
              loading: state.feeReviewLoading
            )
          }

          let productFees = isSpot ? state.fees?.spot : state.fees?.perp
          if let productFees, let estimate {
            let takerFee = estimate.value * productFees.takerRate
            let makerFee = estimate.value * productFees.makerRate
            let feeText =
              state.orderType == .market
              ? MarketsRepositoryKt.formatBalance(value: takerFee)
              : "\(MarketsRepositoryKt.formatBalance(value: min(makerFee, takerFee)))–\(MarketsRepositoryKt.formatBalance(value: max(makerFee, takerFee)))"
            DetailRow(
              label: isSpot ? "Trading fee (USD estimate)" : "Estimated trading fee",
              value: feeText
            )
          } else {
            DetailRow(label: "Trading fee", value: "Unavailable")
          }

          if let builderAmount = estimate?.builderFeeAmount?.doubleValue, builderAmount > 0 {
            let bps = estimate?.builderFeeBps?.intValue ?? 5
            let amountText = MarketsRepositoryKt.formatBalance(value: builderAmount)
            DetailRow(
              label: "Builder fee (\(Double(bps) / 100.0)%)",
              value: amountText.hasPrefix("<") ? amountText : "+\(amountText)"
            )
          }
        }

        if exits {
          VStack(spacing: 0) {
            outcomeRow(
              label: "Take profit",
              price: state.takeProfitInput,
              pnl: estimate?.profit?.doubleValue,
              color: CalovanColors.positive
            )
            outcomeRow(
              label: "Stop loss",
              price: state.stopLossInput,
              pnl: estimate?.loss?.doubleValue,
              color: CalovanColors.negative
            )
          }
        }

        VStack(alignment: .leading, spacing: 8) {
          if let distance = TradePresentationKt.limitDistanceFromMark(state: state, side: side)?
            .doubleValue
          {
            let dir = distance < 0 ? "below" : "above"
            Text(
              "This limit price is \(MarketsRepositoryKt.formatPercent(value: distance * 100)) \(dir) the current price, so the order may rest unfilled."
            )
            .font(CalovanTypography.bodySmall)
            .foregroundStyle(CalovanColors.negative)
          }

          Text(
            isSpot
              ? "Fees are deducted from the asset you receive. Final fees depend on execution."
              : (exits
                ? "Estimates assume a full fill at the price shown. Exits place a limit order when triggered, so execution isn’t guaranteed."
                : "Estimates assume a full fill at the price shown, before fees and funding.")
          )
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(CalovanColors.textSecondary)
        }

        if let reviewError = state.feeReviewError {
          ActionNoticeView(message: reviewError, tone: .alert)
        } else if let paymentErr = state.orderFeePaymentError {
          ActionNoticeView(message: paymentErr, tone: .info)
        }

        if let orderError = state.orderError {
          ActionNoticeView(message: orderError, tone: .alert)
        }
      }
      .frame(minHeight: minHeight, alignment: .bottomLeading)
    }
  }

  @ViewBuilder
  private func outcomeRow(label: String, price: String, pnl: Double?, color: Color) -> some View {
    let trimmed = price.trimmingCharacters(in: .whitespacesAndNewlines)
    if !trimmed.isEmpty {
      HStack {
        VStack(alignment: .leading, spacing: 2) {
          Text(label)
            .font(CalovanTypography.bodyMedium)
            .foregroundStyle(CalovanColors.textPrimary)
          Text(
            "At \(Double(trimmed).map { MarketsRepositoryKt.formatPrice(value: $0) } ?? trimmed)"
          )
          .font(CalovanTypography.labelSmall)
          .monospacedDigit()
          .foregroundStyle(CalovanColors.textSecondary)
        }
        Spacer()
        Text(pnl.map { ($0 > 0 ? "+" : "") + MarketsRepositoryKt.formatBalance(value: $0) } ?? "—")
          .font(CalovanTypography.titleLarge)
          .monospacedDigit()
          .foregroundStyle(pnl == nil ? CalovanColors.textSecondary : color)
      }
      .padding(.vertical, 12)
    }
  }
}

struct OrderResultView: View {
  let state: TradeUiState
  let side: OrderSide
  let venue: VenueDescriptor
  let minHeight: CGFloat
  let onShareRecap: (() -> Void)?
  let onOpenActivity: (() -> Void)?
  let onViewTransaction: (() -> Void)?

  var body: some View {
    let committed = state.transaction as? ActionStateCommitted
    let message: String = {
      if let committed {
        if let detail = committed.detail, !detail.isEmpty {
          return "\(detail) Follow it in Activity."
        }
        return "Your order is confirmed on-chain. Follow its status and fills in Activity."
      }
      return "Follow its status and fills in Activity."
    }()
    let estimate = state.orderEstimate(side: side)

    VStack(alignment: .leading, spacing: 20) {
      CalovanOutcomeIconView(outcome: .success)

      VStack(alignment: .leading, spacing: 6) {
        Text("Order submitted")
          .font(CalovanTypography.headlineSmall)
          .foregroundStyle(CalovanColors.textPrimary)
        Text(message)
          .font(CalovanTypography.bodyMedium)
          .foregroundStyle(CalovanColors.textSecondary)
      }

      VStack(spacing: 0) {
        DetailRow(
          label: "Order",
          value: TradePresentationKt.formatOrderSummaryTitle(state: state, side: side))
        DetailRow(
          label: "Type",
          value: TradePresentationKt.formatOrderSummarySubtitle(state: state, side: side))
        if let estimate {
          DetailRow(
            label: "Order value", value: MarketsRepositoryKt.formatBalance(value: estimate.value))
        }
        DetailRow(
          label: "Fees",
          value: state.orderReceiptFeeText(chain: venue.chain),
          loading: state.transaction is ActionStatePending
        )
      }

      VStack(spacing: 4) {
        if let onShareRecap {
          ActionRow(title: "Share outcome card", action: onShareRecap)
        }
        if let onOpenActivity {
          ActionRow(title: "View Activity", action: onOpenActivity)
        }
        if let onViewTransaction {
          ActionRow(title: "View transaction", action: onViewTransaction)
        }
      }
    }
    .frame(minHeight: minHeight, alignment: .bottomLeading)
  }
}

struct OrderFailureView: View {
  let state: TradeUiState
  let side: OrderSide
  let minHeight: CGFloat
  let onEdit: () -> Void

  var body: some View {
    let estimate = state.orderEstimate(side: side)

    VStack(alignment: .leading, spacing: 20) {
      CalovanOutcomeIconView(outcome: .failure)

      VStack(alignment: .leading, spacing: 6) {
        Text("Order not placed")
          .font(CalovanTypography.headlineSmall)
          .foregroundStyle(CalovanColors.textPrimary)
        Text(state.orderError ?? "Your order wasn’t placed.")
          .font(CalovanTypography.bodyMedium)
          .foregroundStyle(CalovanColors.textSecondary)
      }

      VStack(spacing: 0) {
        DetailRow(
          label: "Order",
          value: TradePresentationKt.formatOrderSummaryTitle(state: state, side: side))
        DetailRow(
          label: "Type",
          value: TradePresentationKt.formatOrderSummarySubtitle(state: state, side: side))
        if let estimate {
          DetailRow(
            label: "Order value", value: MarketsRepositoryKt.formatBalance(value: estimate.value))
        }
      }

      ActionRow(title: "Edit order", action: onEdit)
    }
    .frame(minHeight: minHeight, alignment: .bottomLeading)
  }
}
