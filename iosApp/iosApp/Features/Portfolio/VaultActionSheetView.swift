import SharedLogic
import SwiftUI

struct VaultActionSheetView: View {
  let state: PortfolioUiState
  let venue: VenueDescriptor
  let explorer: TransactionExplorer
  let onIntent: (PortfolioIntent) -> Void

  var body: some View {
    if let vault = state.selectedVault, let mode = state.vaultAction {
      let committed = committedTransaction(state.vaultTransaction)
      let title = sheetTitle(vault: vault, mode: mode, committed: committed != nil)

      FlareSheetContainer(title: title) {
        if let committed {
          TransactionReceiptView(
            message: receiptMessage(vault: vault, mode: mode),
            hash: committed.reference,
            explorer: explorer,
            enabled: !state.busy,
            onDone: { onIntent(PortfolioIntentDismissVaultAction.shared) }
          )
        } else {
          formContent(vault: vault, mode: mode)
        }
      }
      .interactiveDismissDisabled(state.busy)
    }
  }

  private func formContent(vault: VaultSummary, mode: VaultActionMode) -> some View {
    let terms = venue.vaults
    let inUsdc = terms.stakeInUsdc
    let userPerformance = state.accountVaults.first(where: { $0.vault.address == vault.address })
    let availableShares = userPerformance?.shares ?? 0
    let effectivePrice = userPerformance?.sharePrice ?? vault.sharePrice
    let parsedAmount = Double(state.vaultAmountInput) ?? 0
    let lockedUntil = userPerformance?.activeLockedUntilMs()?.int64Value
    let collateral = state.collateralFor(vaultAddress: vault.address)
    let vaultName =
      vault.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "Vault" : vault.name
    let minimums = terms.minimums
    let minimumDeposit = minimums.map {
      MarketsRepositoryKt.formatQuantity(value: $0.deposit, decimals: 2)
    }
    let minimumShares = minimums.map {
      MarketsRepositoryKt.formatQuantity(value: $0.redemptionShares, decimals: 4)
    }

    return ScrollView(showsIndicators: false) {
      VStack(alignment: .leading, spacing: 0) {
        DetailRow(label: "Vault", value: vaultName)
        if !vault.manager.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
          DetailRow(label: "Manager", value: AddressFormatKt.shortAddress(address: vault.manager))
        }
        DetailRow(
          label: "Total AUM", value: MarketsRepositoryKt.formatBalance(value: vault.totalValue))
        DetailRow(
          label: "Share price", value: MarketsRepositoryKt.formatPrice(value: vault.sharePrice))
        DetailRow(
          label: "Performance fee", value: VaultFactFormattingKt.managerFeeRate(fee: vault.fee))
        DetailRow(
          label: "Deposit lockup",
          value: vault.lockupSeconds.map { lockup in
            let seconds = lockup.int64Value
            return seconds <= 0
              ? "None" : PortfolioFormattingKt.formatLockupDuration(seconds: seconds)
          } ?? "Not available"
        )

        if mode == .deposit {
          DetailRow(
            label: "Available to deposit",
            value: MarketsRepositoryKt.formatBalance(value: state.collateralBalance)
          )
          if let note = VaultFactFormattingKt.managerFeeNote(fee: vault.fee) {
            ActionNoticeView(message: note)
              .padding(.top, 12)
          }
          if let lockup = vault.lockupSeconds, terms.lockupPerDeposit, lockup.int64Value > 0 {
            let seconds = lockup.int64Value
            let unlockAt = PortfolioFormattingKt.currentEpochMillis() + seconds * 1_000
            ActionNoticeView(
              message:
                "This deposit locks your whole stake for \(PortfolioFormattingKt.formatLockupDuration(seconds: seconds)): you can redeem from \(TimeFormattingKt.formatCalendarDateTime(unixMs: unlockAt))."
            )
            .padding(.top, 12)
          }
        } else if mode == .redeem && inUsdc {
          DetailRow(
            label: "Current value",
            value: MarketsRepositoryKt.formatBalance(value: userPerformance?.value ?? 0)
          )
        } else if mode == .redeem {
          DetailRow(
            label: "Shares held",
            value: "\(BalanceFormattingKt.formatTokenBalance(amount: availableShares)) shares"
          )
          DetailRow(
            label: "Current value",
            value: MarketsRepositoryKt.formatBalance(value: userPerformance?.value ?? 0)
          )
          Text(
            "Redemption depends on unlocked shares. Locked or pledged shares may be unavailable."
          )
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textSecondary)
          .padding(.top, 6)
        }

        if mode == .redeem, let lockedUntil {
          ActionNoticeView(
            message:
              "Your latest deposit is locked until \(TimeFormattingKt.formatCalendarDateTime(unixMs: lockedUntil)).",
            tone: .alert
          )
          .padding(.top, 12)
        }

        if mode == .pledge || mode == .theRelease {
          DetailRow(
            label: "Free to pledge",
            value:
              "\(BalanceFormattingKt.formatTokenBalance(amount: collateral?.pledgeable ?? 0)) shares"
          )
          DetailRow(
            label: "Already margin",
            value:
              "\(BalanceFormattingKt.formatTokenBalance(amount: collateral?.pledged ?? 0)) shares"
          )
          if let credit = collateral?.creditPercent {
            DetailRow(
              label: "Counts toward margin at",
              value:
                "\(MarketsRepositoryKt.formatQuantity(value: credit.doubleValue, decimals: 2))%"
            )
          }
          if mode == .pledge, let risk = terms.collateralRisk {
            ActionNoticeView(message: risk, tone: .alert)
              .padding(.top, 12)
          }
        }

        FlareAmountField(
          value: Binding(
            get: { state.vaultAmountInput },
            set: { onIntent(PortfolioIntentChangeVaultAmount(value: $0)) }
          ),
          label: amountLabel(mode: mode, inUsdc: inUsdc),
          unit: (mode == .deposit || inUsdc) ? "USDC" : "shares",
          availableText: availableLabel(
            mode: mode, inUsdc: inUsdc, availableShares: availableShares, collateral: collateral),
          onMaxClick: maxAction(
            mode: mode, availableShares: availableShares, collateral: collateral),
          placeholder: placeholderText(
            mode: mode, minimumDeposit: minimumDeposit, minimumShares: minimumShares),
          supportingText: supportingText(
            mode: mode,
            inUsdc: inUsdc,
            parsedAmount: parsedAmount,
            effectivePrice: effectivePrice,
            minimumDeposit: minimumDeposit,
            minimumShares: minimumShares
          ),
          enabled: !state.busy
        )
        .padding(.top, 16)

        if let error = state.actionError {
          ActionNoticeView(message: error, tone: .alert)
            .padding(.top, 12)
        }

        FlareButton(
          text: submitLabel(mode: mode, inUsdc: inUsdc),
          action: { onIntent(PortfolioIntentSubmitVaultAction.shared) },
          enabled: !state.vaultAmountInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && !state.busy && (mode != .redeem || lockedUntil == nil),
          working: state.busy
        )
        .padding(.top, 12)
      }
    }
    .frame(maxHeight: 540)
  }

  private func committedTransaction(_ tx: ActionState?) -> ActionStateCommitted? {
    guard let tx else { return nil }
    if case .committed(let committed) = onEnum(of: tx) {
      return committed
    }
    return nil
  }

  private func sheetTitle(vault: VaultSummary, mode: VaultActionMode, committed: Bool) -> String {
    let name =
      vault.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "Vault" : vault.name
    if committed {
      switch mode {
      case .deposit: return "Contribution complete"
      case .redeem: return "Redemption complete"
      case .pledge: return "Shares are now margin"
      case .theRelease: return "Shares released"
      }
    }
    switch mode {
    case .deposit: return "Contribute to \(name)"
    case .redeem: return "Redeem from \(name)"
    case .pledge: return "Use \(name) shares as margin"
    case .theRelease: return "Release \(name) shares"
    }
  }

  private func receiptMessage(vault: VaultSummary, mode: VaultActionMode) -> String {
    let name =
      vault.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "the vault" : vault.name
    switch mode {
    case .pledge: return "Your shares now count toward your margin."
    case .theRelease: return "Your shares no longer back any position."
    case .deposit: return "Your USDC has been contributed to \(name)."
    case .redeem:
      return venue.vaults.stakeInUsdc
        ? "Your USDC has been redeemed from \(name)."
        : "Your shares have been redeemed from \(name)."
    }
  }

  private func amountLabel(mode: VaultActionMode, inUsdc: Bool) -> String {
    if mode == .pledge || mode == .theRelease { return "Shares" }
    if mode == .deposit || inUsdc { return "Amount" }
    return "Shares to redeem"
  }

  private func availableLabel(
    mode: VaultActionMode,
    inUsdc: Bool,
    availableShares: Double,
    collateral: VaultCollateral?
  ) -> String {
    switch mode {
    case .pledge:
      return
        "Free: \(BalanceFormattingKt.formatTokenBalance(amount: collateral?.pledgeable ?? 0)) shares"
    case .theRelease:
      return
        "Pledged: \(BalanceFormattingKt.formatTokenBalance(amount: collateral?.pledged ?? 0)) shares"
    case .deposit:
      return "Available: \(MarketsRepositoryKt.formatBalance(value: state.collateralBalance))"
    case .redeem:
      return inUsdc
        ? "Held: \(MarketsRepositoryKt.formatBalance(value: availableShares))"
        : "Held: \(BalanceFormattingKt.formatTokenBalance(amount: availableShares)) shares"
    }
  }

  private func maxAction(
    mode: VaultActionMode,
    availableShares: Double,
    collateral: VaultCollateral?
  ) -> (() -> Void)? {
    switch mode {
    case .deposit:
      guard state.collateralBalance > 0 else { return nil }
      return {
        let text =
          state.collateralBalance.truncatingRemainder(dividingBy: 1) == 0
          ? "\(Int64(state.collateralBalance))"
          : MarketsRepositoryKt.formatQuantity(value: state.collateralBalance, decimals: 2)
        onIntent(PortfolioIntentChangeVaultAmount(value: text))
      }
    case .pledge:
      let free = collateral?.pledgeable ?? 0
      guard free > 0 else { return nil }
      return {
        onIntent(
          PortfolioIntentChangeVaultAmount(
            value: MarketsRepositoryKt.formatQuantity(value: free, decimals: 4)))
      }
    case .theRelease:
      let held = collateral?.pledged ?? 0
      guard held > 0 else { return nil }
      return {
        onIntent(
          PortfolioIntentChangeVaultAmount(
            value: MarketsRepositoryKt.formatQuantity(value: held, decimals: 4)))
      }
    case .redeem:
      guard availableShares > 0 else { return nil }
      return {
        let text =
          availableShares.truncatingRemainder(dividingBy: 1) == 0
          ? "\(Int64(availableShares))"
          : MarketsRepositoryKt.formatQuantity(value: availableShares, decimals: 4)
        onIntent(PortfolioIntentChangeVaultAmount(value: text))
      }
    }
  }

  private func placeholderText(
    mode: VaultActionMode, minimumDeposit: String?, minimumShares: String?
  ) -> String {
    switch mode {
    case .deposit:
      guard let minimumDeposit else { return "0.00" }
      return minimumDeposit.contains(".") ? minimumDeposit : "\(minimumDeposit).00"
    case .redeem:
      return minimumShares ?? "0"
    case .pledge, .theRelease:
      return "0"
    }
  }

  private func supportingText(
    mode: VaultActionMode,
    inUsdc: Bool,
    parsedAmount: Double,
    effectivePrice: Double,
    minimumDeposit: String?,
    minimumShares: String?
  ) -> String? {
    if mode == .deposit {
      return minimumDeposit.map {
        "\(venue.displayName) protocol requires a minimum deposit of \($0) USDC."
      }
    }
    guard mode == .redeem, !inUsdc else { return nil }
    if parsedAmount > 0 {
      let minText = minimumShares.map { " · Min. \($0) shares" } ?? ""
      return
        "≈ \(MarketsRepositoryKt.formatBalance(value: parsedAmount * effectivePrice)) USDC\(minText)"
    }
    return minimumShares.map {
      "\(venue.displayName) protocol requires a minimum redemption of \($0) shares."
    }
  }

  private func submitLabel(mode: VaultActionMode, inUsdc: Bool) -> String {
    if state.busy {
      switch mode {
      case .deposit: return "Contributing…"
      case .pledge: return "Pledging…"
      case .theRelease: return "Releasing…"
      case .redeem: return "Redeeming…"
      }
    }
    switch mode {
    case .deposit: return "Deposit USDC"
    case .pledge: return "Use as margin"
    case .theRelease: return "Release shares"
    case .redeem: return inUsdc ? "Redeem USDC" : "Redeem shares"
    }
  }
}
