import SharedLogic
import SwiftUI

private let fundingEpsilon = 1e-6

struct FundingSheetView: View {
  let state: PortfolioUiState
  let venue: VenueDescriptor
  let explorer: TransactionExplorer
  let onIntent: (PortfolioIntent) -> Void

  var body: some View {
    if let mode = state.fundingMode {
      let committed = committedTransaction(state.fundingTransaction)
      let swap = state.fundingSwap
      let title: String? = {
        if swap.step != nil { return nil }
        if committed != nil { return "Transfer complete" }
        return "Transfer"
      }()

      CalovanSheetContainer(title: title) {
        if swap.step != nil {
          FundingSwapContentView(
            state: swap,
            chain: venue.chain,
            explorer: explorer,
            onIntent: onIntent
          )
        } else if let committed {
          receiptContent(mode: mode, committed: committed)
        } else {
          transferFormContent(mode: mode)
        }
      }
      .interactiveDismissDisabled(state.busy || swap.working)
    }
  }

  private func receiptContent(mode: FundingMode, committed: ActionStateCommitted) -> some View {
    let withdrawal = venue.withdrawal
    let message: String =
      switch mode {
      case .deposit: "Your USDC is now in your trading account."
      case .toSpot: "Your USDC is now in spot."
      case .toPerps: "Your USDC is now in perps."
      case .withdraw:
        withdrawal.map { "Your USDC is on its way to your wallet on \($0.network)." }
          ?? "Your USDC is now in your wallet."
      }

    return VStack(alignment: .leading, spacing: 0) {
      if let fee = state.fundingNetworkFee {
        DetailRow(
          label: "Fees",
          value: fee.covered
            ? "Covered by Calovan" : "≈ \(venue.chain.feeAmount(units: fee.estimate))"
        )
      }
      TransactionReceiptView(
        message: message,
        hash: committed.reference,
        explorer: explorer,
        enabled: !state.busy,
        onDone: { onIntent(PortfolioIntentCloseFunding.shared) }
      )
    }
  }

  private func transferFormContent(mode: FundingMode) -> some View {
    let isDeposit = mode == .deposit
    let account = state.account.account ?? ""
    let owner = state.profile.ownerAddress ?? ""
    let withdrawal = venue.withdrawal
    let walletLabel = withdrawal.map { "Wallet on \($0.network)" } ?? "Wallet"
    let (fromLabel, fromAddress): (String, String) =
      switch mode {
      case .deposit: ("Wallet", owner)
      case .withdraw: ("Trading account", account)
      case .toSpot: ("Perps", account)
      case .toPerps: ("Spot", account)
      }
    let (toLabel, toAddress): (String, String) =
      switch mode {
      case .deposit: ("Trading account", account)
      case .withdraw: (walletLabel, owner)
      case .toSpot: ("Spot", account)
      case .toPerps: ("Perps", account)
      }

    let swap = state.fundingSwap
    let availableUsdc = state.fundingAvailable(mode: mode)
    let walletKnown =
      !isDeposit || !swap.supported
      || (swap.balanceCurrent && swap.capacity != nil && swap.balanceError == nil)
    let capacity = swap.capacity
    let inputSymbol = capacity?.inputSymbol ?? venue.chain.feeToken
    let outputSymbol = capacity?.outputSymbol ?? "USDC"
    let outputDecimals = capacity?.output.decimals ?? 6

    let availableText: String = {
      if !walletKnown { return "Available: —" }
      if isDeposit, let capacity {
        let text = PortfolioFormattingKt.formatDecimalUnits(
          units: capacity.outputBalance, decimals: outputDecimals)
        return "Available: \(BalanceFormattingKt.formatTokenBalance(amount: text)) \(outputSymbol)"
      }
      return
        "Available: \(BalanceFormattingKt.formatTokenBalance(amount: availableUsdc)) \(outputSymbol)"
    }()

    let amount = Double(state.fundingAmount)
    let fee =
      (mode == .withdraw)
      ? withdrawal?.feeUsdc.flatMap(Double.init).flatMap { $0 > 0 ? $0 : nil } : nil
    let units = PortfolioFormattingKt.parseDecimalUnitsOrNull(
      raw: state.fundingAmount,
      label: "\(outputSymbol) amount",
      decimals: outputDecimals
    )?.uint64Value
    let exceedsAvailable =
      isDeposit && capacity != nil
      ? (units.map { $0 > capacity!.outputBalance } ?? false)
      : (amount.map { $0 > availableUsdc + fundingEpsilon } ?? false)
    let belowFee = fee != nil && amount != nil && amount! > 0 && amount! <= fee!
    let transferPending = isPendingOrUncertain(state.fundingTransaction)
    let canTransfer =
      units != nil && units! > 0 && walletKnown && !exceedsAvailable && !belowFee
      && !transferPending && (!state.showsNetworkFees || state.fundingNetworkFee != nil)
    let shortfallUnits = swap.shortfall(fundingAmount: state.fundingAmount)?.uint64Value
    let needsUsdc = isDeposit && (capacity?.outputBalance == 0 || (shortfallUnits ?? 0) > 0)
    let offerSwap = needsUsdc && walletKnown && swap.canSwap && !transferPending

    let maxClick: (() -> Void)? =
      (availableUsdc > 0 && walletKnown)
      ? {
        let maxStr: String = {
          if isDeposit, let capacity {
            return PortfolioFormattingKt.formatDecimalUnits(
              units: capacity.outputBalance, decimals: outputDecimals)
          } else if availableUsdc.truncatingRemainder(dividingBy: 1) == 0 {
            return "\(Int64(availableUsdc))"
          } else {
            return MarketsRepositoryKt.formatQuantity(
              value: availableUsdc, decimals: outputDecimals)
          }
        }()
        onIntent(PortfolioIntentChangeFundingAmount(value: maxStr, immediate: true))
      } : nil

    return ScrollView(showsIndicators: false) {
      VStack(alignment: .leading, spacing: 0) {
        if state.canMovePerpSpot && !isDeposit {
          CalovanSegmentedControl(
            options: [FundingMode.withdraw, FundingMode.toSpot, FundingMode.toPerps],
            selected: mode,
            label: { option in
              switch option {
              case .toSpot: "To spot"
              case .toPerps: "To perps"
              default: "Withdraw"
              }
            },
            onSelect: { selected in
              if !state.busy {
                onIntent(PortfolioIntentSelectFundingMode(mode: selected))
              }
            }
          )
          .padding(.bottom, 16)
        }

        directionCard(
          fromLabel: fromLabel,
          fromAddress: fromAddress,
          toLabel: toLabel,
          toAddress: toAddress,
          canSwitchDirection: state.capabilities.inAppDeposit,
          isDeposit: isDeposit
        )

        let supporting: String? = {
          if walletKnown && exceedsAvailable && !offerSwap {
            let availStr =
              (isDeposit && capacity != nil)
              ? BalanceFormattingKt.formatTokenBalance(
                amount: PortfolioFormattingKt.formatDecimalUnits(
                  units: capacity!.outputBalance, decimals: outputDecimals)
              )
              : BalanceFormattingKt.formatTokenBalance(amount: availableUsdc)
            return "Available: \(availStr) \(outputSymbol)."
          }
          if let fee {
            return
              "\(MarketsRepositoryKt.formatQuantity(value: fee, decimals: outputDecimals)) \(outputSymbol) of it pays the withdrawal fee."
          }
          return nil
        }()

        CalovanAmountField(
          value: Binding(
            get: { state.fundingAmount },
            set: { onIntent(PortfolioIntentChangeFundingAmount(value: $0, immediate: false)) }
          ),
          label: "Amount",
          unit: outputSymbol,
          availableText: availableText,
          onMaxClick: maxClick,
          placeholder: "0.00",
          supportingText: supporting,
          isError: (walletKnown && exceedsAvailable && !offerSwap) || belowFee,
          enabled: !state.busy && state.pendingWithdrawal == nil && !transferPending
        )
        .padding(.top, 16)

        if offerSwap, let capacity {
          let maxInputText = PortfolioFormattingKt.formatDecimalUnits(
            units: capacity.maximumInput,
            decimals: capacity.input.decimals
          )
          let text: String = {
            if let shortfall = shortfallUnits, shortfall > 0 {
              let needText = PortfolioFormattingKt.formatDecimalUnits(
                units: shortfall, decimals: outputDecimals)
              return "\(needText) \(outputSymbol) needed"
            }
            return
              "\(BalanceFormattingKt.formatTokenBalance(amount: maxInputText)) \(inputSymbol) available to swap"
          }()
          Text(text)
            .font(CalovanTypography.bodySmall)
            .foregroundStyle(CalovanColors.textSecondary)
            .padding(.top, 12)
        } else if needsUsdc, walletKnown, let capacity, !swap.canSwap {
          let maxInputText = PortfolioFormattingKt.formatDecimalUnits(
            units: capacity.maximumInput,
            decimals: capacity.input.decimals
          )
          ActionNoticeView(
            message:
              "Available to swap: \(BalanceFormattingKt.formatTokenBalance(amount: maxInputText)) \(inputSymbol) after fees."
          )
          .padding(.top, 12)
        } else if isDeposit && walletKnown && swap.canSwap && !transferPending {
          Button("Swap \(inputSymbol) for \(outputSymbol)") {
            onIntent(PortfolioIntentBeginFundingSwap.shared)
          }
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(CalovanColors.positive)
          .padding(.vertical, 16)
          .disabled(state.busy)
        }

        if transferPending {
          ActionNoticeView(message: "Transfer pending")
            .padding(.top, 12)
        }
        if let err = swap.balanceError {
          ActionNoticeView(message: err, tone: .alert)
            .padding(.top, 12)
        }
        if let err = swap.error {
          ActionNoticeView(message: err, tone: .alert)
            .padding(.top, 12)
        }
        if let err = state.actionError ?? state.fundingFeeError {
          ActionNoticeView(message: err, tone: .alert)
            .padding(.top, 12)
        }

        if state.showsNetworkFees && !offerSwap, let units, units > 0 {
          DetailRow(
            label: "Fees",
            value: state.fundingNetworkFee.map { fee in
              fee.covered ? "Covered by Calovan" : "≈ \(venue.chain.feeAmount(units: fee.estimate))"
            } ?? "—"
          )
        }

        let submitText: String = {
          if state.busy { return "Transferring…" }
          if offerSwap { return "Swap \(inputSymbol) for \(outputSymbol)" }
          if transferPending { return "Transfer pending" }
          switch mode {
          case .deposit: return "Transfer to trading account"
          case .toSpot: return "Move to spot"
          case .toPerps: return "Move to perps"
          case .withdraw: return "Transfer to wallet"
          }
        }()

        CalovanButton(
          text: submitText,
          action: {
            if offerSwap {
              onIntent(PortfolioIntentBeginFundingSwap.shared)
            } else {
              onIntent(PortfolioIntentSubmitFunding.shared)
            }
          },
          enabled: !state.busy && (offerSwap || canTransfer),
          working: state.busy
        )
        .padding(.top, 14)
      }
    }
    .frame(maxHeight: 540)
  }

  private func directionCard(
    fromLabel: String,
    fromAddress: String,
    toLabel: String,
    toAddress: String,
    canSwitchDirection: Bool,
    isDeposit: Bool
  ) -> some View {
    VStack(alignment: .leading, spacing: 0) {
      Text("From")
        .font(CalovanTypography.labelSmall)
        .foregroundStyle(CalovanColors.textSecondary)
      Spacer().frame(height: 4)
      HStack {
        Text(fromLabel)
          .font(CalovanTypography.titleMedium)
          .foregroundStyle(CalovanColors.textPrimary)
        Spacer()
        Text(AddressFormatKt.shortAddress(address: fromAddress))
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(CalovanColors.textTertiary)
      }

      ZStack {
        Divider().overlay(CalovanColors.borderSubtle)
        if canSwitchDirection {
          Button {
            onIntent(PortfolioIntentOpenFunding(mode: isDeposit ? .withdraw : .deposit))
          } label: {
            Image(systemName: "arrow.up.arrow.down")
              .font(.system(size: 16, weight: .semibold))
              .foregroundStyle(CalovanColors.positive)
              .frame(width: 40, height: 40)
              .background(CalovanColors.surface)
              .clipShape(Circle())
              .overlay(Circle().stroke(CalovanColors.borderDefault, lineWidth: 1))
          }
          .buttonStyle(.calovanPress)
          .disabled(state.busy)
          .accessibilityLabel("Switch transfer direction")
        }
      }
      .padding(.vertical, 10)

      Text("To")
        .font(CalovanTypography.labelSmall)
        .foregroundStyle(CalovanColors.textSecondary)
      Spacer().frame(height: 4)
      HStack {
        Text(toLabel)
          .font(CalovanTypography.titleMedium)
          .foregroundStyle(CalovanColors.textPrimary)
        Spacer()
        Text(AddressFormatKt.shortAddress(address: toAddress))
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(CalovanColors.textTertiary)
      }
    }
    .padding(.horizontal, 16)
    .padding(.vertical, 14)
    .background(CalovanColors.elevated)
    .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
  }

  private func committedTransaction(_ tx: ActionState?) -> ActionStateCommitted? {
    guard let tx else { return nil }
    if case .committed(let committed) = onEnum(of: tx) {
      return committed
    }
    return nil
  }

  private func isPendingOrUncertain(_ tx: ActionState?) -> Bool {
    guard let tx else { return false }
    switch onEnum(of: tx) {
    case .pending:
      return true
    case .failed(let failed):
      return failed.reference != nil && !failed.committed && !failed.definitelyNotSubmitted
    default:
      return false
    }
  }
}

private struct FundingSwapContentView: View {
  let state: FundingSwapState
  let chain: VenueChain
  let explorer: TransactionExplorer
  let onIntent: (PortfolioIntent) -> Void

  @Environment(\.openURL) private var openURL

  var body: some View {
    let capacity = state.capacity
    let quote = state.quote
    let pending = state.step == .pending
    let exactInput = state.amountKind == .exactInput
    let inputSymbol = capacity?.inputSymbol ?? chain.feeToken
    let outputSymbol = capacity?.outputSymbol ?? "USDC"
    let inputDecimals = capacity?.input.decimals ?? chain.feeTokenDecimals
    let outputDecimals = capacity?.output.decimals ?? 6
    let decimals = exactInput ? inputDecimals : outputDecimals

    let pay =
      exactInput
      ? state.inputAmount
      : (quote.map {
        PortfolioFormattingKt.formatDecimalStringUnits(
          raw: $0.expectedInput, decimals: inputDecimals)
      } ?? "")
    let receive =
      !exactInput
      ? state.inputAmount
      : (quote.map {
        PortfolioFormattingKt.formatDecimalStringUnits(
          raw: $0.expectedOutput, decimals: outputDecimals)
      } ?? "")

    let units = PortfolioFormattingKt.parseDecimalUnitsOrNull(
      raw: state.inputAmount,
      label: "Amount",
      decimals: decimals
    )?.uint64Value
    let tooMuch = exactInput && capacity != nil && units != nil && units! > capacity!.maximumInput
    let invalid =
      !state.inputAmount.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && units == nil

    VStack(alignment: .leading, spacing: 0) {
      BackBar(title: pending ? "Swap pending" : "Swap for \(outputSymbol)") {
        if !state.working {
          onIntent(
            pending ? PortfolioIntentCloseFunding.shared : PortfolioIntentBackFromSwap.shared)
        }
      }
      .padding(.bottom, 12)

      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: 8) {
          if pending {
            if let reference = state.pending?.reference,
              let urlString = explorer.url(hash: reference),
              let url = URL(string: urlString)
            {
              ActionRow(title: explorer.label) {
                openURL(url)
              }
            }
          } else {
            let maxText = capacity.map {
              let s = PortfolioFormattingKt.formatDecimalUnits(
                units: $0.maximumInput, decimals: inputDecimals)
              return BalanceFormattingKt.formatTokenBalance(amount: s)
            }
            CalovanAmountField(
              value: Binding(
                get: { pay },
                set: { onIntent(PortfolioIntentChangeSwapAmount(value: $0, kind: .exactInput)) }
              ),
              label: "You pay",
              unit: inputSymbol,
              availableText: maxText.map { "Available: \($0) \(inputSymbol)" } ?? "Available: —",
              onMaxClick: state.canSwap ? { onIntent(PortfolioIntentUseMaximumSwap.shared) } : nil,
              placeholder: "0.00",
              supportingText: tooMuch
                ? "Available to swap: \(maxText ?? "0") \(inputSymbol) after fees."
                : ((exactInput && invalid) ? "Use up to \(inputDecimals) decimal places." : nil),
              isError: tooMuch || (exactInput && invalid),
              enabled: !state.working,
              loading: !exactInput && state.quoting
            )

            CalovanAmountField(
              value: Binding(
                get: { receive },
                set: { onIntent(PortfolioIntentChangeSwapAmount(value: $0, kind: .exactOutput)) }
              ),
              label: "You receive",
              unit: outputSymbol,
              placeholder: "0.00",
              supportingText: (!exactInput && invalid)
                ? "Use up to \(outputDecimals) decimal places." : nil,
              isError: !exactInput && invalid,
              enabled: !state.working,
              loading: exactInput && state.quoting
            )

            if exactInput {
              DetailRow(
                label: "Receive at least",
                value: quote.map {
                  "\(PortfolioFormattingKt.formatDecimalStringUnits(raw: $0.minimumOutput, decimals: outputDecimals)) \(outputSymbol)"
                } ?? "—",
                loading: state.quoting
              )
            } else {
              DetailRow(
                label: "Pay up to",
                value: quote.map {
                  "\(PortfolioFormattingKt.formatDecimalStringUnits(raw: $0.maximumInput, decimals: inputDecimals)) \(inputSymbol)"
                } ?? "—",
                loading: state.quoting
              )
            }

            let slippage = UInt64(quote?.request.slippageBps ?? 50)
            DetailRow(
              label: "Slippage",
              value: "\(PortfolioFormattingKt.formatDecimalUnits(units: slippage, decimals: 2))%"
            )

            if let selfPayOffer = state.selfPayOffer {
              DetailRow(
                label: "Fees · paid by you",
                value: "≈ \(chain.feeAmount(units: selfPayOffer.estimate))"
              )
            } else {
              let feeText: String? = quote?.networkFee.map { fee in
                fee.payment == .sponsored
                  ? "Covered by Calovan"
                  : "≈ \(chain.feeAmount(units: fee.estimate))"
              }
              DetailRow(
                label: "Fees",
                value: feeText ?? "—",
                loading: state.quoting
              )
            }
          }

          if let error = state.error {
            ActionNoticeView(message: error, tone: .alert)
              .padding(.top, 12)
          }
        }
      }
      .frame(maxHeight: 390)

      if !pending {
        Spacer().frame(height: 16)
        let buttonLabel: String = {
          if state.working, let tx = state.transaction {
            switch onEnum(of: tx) {
            case .simulating: return "Checking…"
            case .awaitingAuthorization: return "Confirm swap…"
            case .submitting: return "Swapping…"
            case .pending: return "Confirming…"
            default: return "Checking…"
            }
          } else if state.working {
            return "Checking…"
          } else if state.selfPay {
            return "Pay fees and swap"
          }
          return "Swap"
        }()

        let canSubmit =
          !state.working && capacity != nil && state.balanceError == nil && quote?.networkFee != nil
          && !state.quoting && !state.quoteExpired && !tooMuch && !invalid

        CalovanButton(
          text: buttonLabel,
          action: {
            if state.selfPay {
              onIntent(PortfolioIntentConfirmSwapSelfPay.shared)
            } else {
              onIntent(PortfolioIntentConfirmSwap.shared)
            }
          },
          enabled: canSubmit,
          working: state.working
        )
      }
    }
  }
}
