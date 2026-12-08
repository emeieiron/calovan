import SharedLogic
import SwiftUI

private enum WithdrawStage {
  case form
  case review
  case sent(String)
  case failed(String)
}

struct WithdrawSheetView: View {
  let state: SettingsUiState
  let venue: VenueDescriptor
  let explorer: TransactionExplorer
  let activeAddress: String?
  let onIntent: (SettingsIntent) -> Void
  let onDismiss: () -> Void

  @State private var reviewVisible = false

  private var stage: WithdrawStage {
    if let tx = state.withdrawTransaction {
      if let committed = tx as? ActionStateCommitted {
        return .sent(committed.reference)
      }
      if let failed = tx as? ActionStateFailed {
        let msg = ActionFeedbackKt.actionFailure(
          raw: failed.failureMessage(feeToken: venue.chain.feeToken),
          outcome: "Your withdrawal didn’t go through."
        )
        return .failed(msg)
      }
      return .review
    }
    if let error = state.withdrawError, !error.isEmpty {
      return .failed(
        ActionFeedbackKt.actionFailure(raw: error, outcome: "Your withdrawal didn’t go through."))
    }
    if reviewVisible || state.withdrawNetworkFee != nil || state.withdrawFeeError != nil {
      return .review
    }
    return .form
  }

  private var sheetTitle: String {
    switch stage {
    case .form: return state.withdrawOnVenue ? "Send USDC" : "Withdraw"
    case .review: return "Review withdrawal"
    case .sent: return state.withdrawOnVenue ? "USDC sent" : "Withdrawal sent"
    case .failed: return "Withdrawal failed"
    }
  }

  var body: some View {
    let settling = state.withdrawTransaction?.settling == true || state.withdrawing

    CalovanSheetContainer(title: sheetTitle) {
      switch stage {
      case .form:
        formView
      case .review:
        reviewView(settling: settling)
      case .sent(let reference):
        TransactionReceiptView(
          message:
            "\(formattedWithdrawAmount) USDC sent to \(AddressFormatKt.shortAddress(address: state.withdrawDestination)).",
          hash: reference,
          explorer: explorer,
          enabled: !settling,
          onDone: close
        )
      case .failed(let message):
        failedView(message: message)
      }
    }
    .interactiveDismissDisabled(settling)
    .onChange(of: state.pendingWithdrawal) { _, pending in
      if pending != nil {
        reviewVisible = true
      }
    }
    .onAppear {
      if state.pendingWithdrawal != nil || state.withdrawTransaction != nil {
        reviewVisible = true
      }
    }
  }

  @ViewBuilder
  private var formView: some View {
    let withdrawalTerms = venue.withdrawal
    let withdrawableBalance = state.withdrawable?.doubleValue
    let feeUsdc = feeAmountUsdc
    let trimmedDest = state.withdrawDestination.trimmingCharacters(in: .whitespacesAndNewlines)
    let parsedAmount = Double(state.withdrawAmount)
    let isSameAccount =
      activeAddress != nil && !trimmedDest.isEmpty
      && trimmedDest.lowercased() == activeAddress!.lowercased()
    let exceedsBalance =
      parsedAmount != nil && withdrawableBalance != nil
      && parsedAmount! > withdrawableBalance! + 1e-9
    let belowFee = parsedAmount != nil && feeUsdc != nil && parsedAmount! <= feeUsdc!
    let canReview =
      state.pendingWithdrawal != nil
      || (!trimmedDest.isEmpty && !isSameAccount && parsedAmount != nil && parsedAmount! > 0
        && !exceedsBalance && !belowFee)

    ScrollView(showsIndicators: false) {
      VStack(alignment: .leading, spacing: CalovanSpacing.md) {
        if let terms = withdrawalTerms, terms.internalTransfers {
          CalovanSegmentedControl(
            options: [false, true],
            selected: state.withdrawOnVenue,
            label: { $0 ? "Same venue" : "External (\(terms.network))" },
            onSelect: { onVenue in
              onIntent(SettingsIntentSetWithdrawOnVenue(onVenue: onVenue))
            }
          )
        }

        CalovanAddressField(
          value: Binding(
            get: { state.withdrawDestination },
            set: { onIntent(SettingsIntentChangeWithdrawDestination(address: $0)) }
          ),
          label: state.withdrawOnVenue ? "Recipient trading account" : "Destination address",
          supportingText: isSameAccount ? "Choose a different account from the active one." : nil,
          isError: isSameAccount,
          enabled: state.pendingWithdrawal == nil && !state.withdrawing
        )

        CalovanAmountField(
          value: Binding(
            get: { state.withdrawAmount },
            set: { onIntent(SettingsIntentChangeWithdrawAmount(amount: $0, immediate: false)) }
          ),
          label: "Amount",
          unit: "USDC",
          availableText: withdrawableBalance.map {
            "Available: \(MarketsRepositoryKt.formatQuantity(value: $0, decimals: 6)) USDC"
          },
          onMaxClick: withdrawableBalance.map { balance in
            {
              let maxText = AutoTradingPresentationKt.maxUsdcInput(balance: balance)
              onIntent(SettingsIntentChangeWithdrawAmount(amount: maxText, immediate: true))
            }
          },
          supportingText: exceedsBalance
            ? "Exceeds available balance."
            : (belowFee
              ? "Amount must be larger than the \(MarketsRepositoryKt.formatQuantity(value: feeUsdc ?? 0, decimals: 2)) USDC fee."
              : nil),
          isError: exceedsBalance || belowFee,
          enabled: state.pendingWithdrawal == nil && !state.withdrawing
        )

        if let feeUsdc {
          HStack {
            Text("Bridge fee")
              .font(CalovanTypography.bodySmall)
              .foregroundStyle(CalovanColors.textSecondary)
            Spacer()
            Text("\(MarketsRepositoryKt.formatQuantity(value: feeUsdc, decimals: 2)) USDC")
              .font(CalovanTypography.labelSmall)
              .monospacedDigit()
              .foregroundStyle(CalovanColors.textPrimary)
          }
          .padding(.vertical, 2)
        }

        if state.pendingWithdrawal != nil {
          ActionNoticeView(
            message: "An interrupted withdrawal needs to finish before starting a new one.",
            tone: .info
          )
        }

        CalovanButton(
          text: "Review",
          action: {
            reviewVisible = true
            onIntent(
              SettingsIntentChangeWithdrawAmount(amount: state.withdrawAmount, immediate: true))
          },
          enabled: canReview && !state.withdrawing,
          working: state.withdrawing
        )
        .padding(.top, CalovanSpacing.sm)

        CalovanButton(
          text: "Cancel",
          action: close,
          style: .outline,
          enabled: !state.withdrawing
        )
      }
    }
  }

  @ViewBuilder
  private func reviewView(settling: Bool) -> some View {
    let feeUsdc = feeAmountUsdc
    let networkFeeText =
      state.withdrawNetworkFee.map {
        $0.covered ? "Covered by Calovan" : "≈ \(venue.chain.feeAmount(units: $0.estimate))"
      } ?? "Estimating…"

    VStack(alignment: .leading, spacing: CalovanSpacing.md) {
      VStack(alignment: .leading, spacing: CalovanSpacing.xs) {
        Text("Destination")
          .font(CalovanTypography.labelMedium)
          .foregroundStyle(CalovanColors.textSecondary)
        emphasizedAddressText(
          state.withdrawDestination.trimmingCharacters(in: .whitespacesAndNewlines)
        )
        .font(.system(size: 12, weight: .regular, design: .monospaced))
        .padding(CalovanSpacing.md)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(CalovanColors.elevated)
        .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.sm, style: .continuous))
      }

      DetailRow(label: "Amount", value: "\(formattedWithdrawAmount) USDC")
      if let feeUsdc {
        DetailRow(
          label: "Bridge fee",
          value: "\(MarketsRepositoryKt.formatQuantity(value: feeUsdc, decimals: 2)) USDC"
        )
      }
      if state.showsNetworkFees {
        DetailRow(
          label: "Network fee",
          value: networkFeeText,
          loading: state.withdrawNetworkFee == nil && state.withdrawFeeError == nil
        )
      }

      if let feeErr = state.withdrawFeeError {
        ActionNoticeView(
          message: ActionFeedbackKt.actionFailure(
            raw: feeErr, outcome: "Could not estimate network fee."),
          tone: .alert
        )
      }

      if settling {
        HStack(spacing: CalovanSpacing.sm) {
          ProgressView()
            .tint(CalovanColors.positive)
          Text("Waiting for confirmation…")
            .font(CalovanTypography.bodySmall)
            .foregroundStyle(CalovanColors.textSecondary)
        }
        .padding(.top, CalovanSpacing.xs)
      }

      CalovanButton(
        text: state.withdrawOnVenue ? "Confirm send" : "Confirm withdrawal",
        action: { onIntent(SettingsIntentSubmitWithdraw.shared) },
        enabled: !settling && state.withdrawFeeError == nil
          && (!state.showsNetworkFees || state.withdrawNetworkFee != nil),
        working: settling
      )
      .padding(.top, CalovanSpacing.sm)

      CalovanButton(
        text: "Edit",
        action: {
          reviewVisible = false
          onIntent(SettingsIntentEditWithdraw.shared)
        },
        style: .outline,
        enabled: !settling && state.pendingWithdrawal == nil
      )
    }
  }

  @ViewBuilder
  private func failedView(message: String) -> some View {
    VStack(spacing: CalovanSpacing.md) {
      CalovanOutcomeIconView(outcome: .failure)
        .frame(width: 72, height: 72)

      ActionNoticeView(message: message, tone: .alert)

      CalovanButton(
        text: "Try again",
        action: {
          reviewVisible = state.pendingWithdrawal != nil
          onIntent(SettingsIntentEditWithdraw.shared)
        }
      )

      CalovanButton(
        text: "Dismiss",
        action: close,
        style: .outline
      )
    }
  }

  private var feeAmountUsdc: Double? {
    guard !state.withdrawOnVenue,
      let raw = venue.withdrawal?.feeUsdc,
      let value = Double(raw),
      value > 0
    else {
      return nil
    }
    return value
  }

  private var formattedWithdrawAmount: String {
    if let parsed = Double(state.withdrawAmount) {
      return MarketsRepositoryKt.formatQuantity(value: parsed, decimals: 6)
    }
    return state.withdrawAmount
  }

  private func close() {
    reviewVisible = false
    onIntent(SettingsIntentDismissWithdraw.shared)
    onDismiss()
  }
}
