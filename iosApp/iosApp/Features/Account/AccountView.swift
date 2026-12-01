import SharedLogic
import SwiftUI

struct AccountView: View {
  let runtime: IosFlareRuntime
  @Binding var receiveRequested: Bool
  let onOpenSettings: () -> Void
  let onAddWallet: () -> Void
  let onContinueSetup: (String) -> Void
  let onTopUpTradingAccount: () -> Void
  let onFinishSetup: (SetupNeed) -> Void

  @State private var settingsViewModel: SettingsViewModel?
  @State private var state: SettingsUiState?
  @State private var showReceiveSheet = false
  @State private var showWithdrawSheet = false
  @State private var showWalletSwitcher = false

  init(
    runtime: IosFlareRuntime,
    receiveRequested: Binding<Bool>,
    onOpenSettings: @escaping () -> Void,
    onAddWallet: @escaping () -> Void,
    onContinueSetup: @escaping (String) -> Void = { _ in },
    onTopUpTradingAccount: @escaping () -> Void = {},
    onFinishSetup: @escaping (SetupNeed) -> Void
  ) {
    self.runtime = runtime
    self._receiveRequested = receiveRequested
    self.onOpenSettings = onOpenSettings
    self.onAddWallet = onAddWallet
    self.onContinueSetup = onContinueSetup
    self.onTopUpTradingAccount = onTopUpTradingAccount
    self.onFinishSetup = onFinishSetup
  }

  var body: some View {
    Group {
      if let state, let vm = settingsViewModel {
        accountContent(state: state, onIntent: vm.onIntent)
      } else {
        VStack(spacing: FlareSpacing.sm) {
          ProgressView().tint(FlareColors.positive)
          Text("Loading account…")
            .font(FlareTypography.bodySmall)
            .foregroundStyle(FlareColors.textSecondary)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
      }
    }
    .background(FlareColors.canvas.ignoresSafeArea())
    .task {
      let vm = settingsViewModel ?? runtime.walletViewModelOwner.settingsViewModel()
      settingsViewModel = vm
      vm.onIntent(intent: SettingsIntentLoadSubaccounts.shared)
      await withTaskGroup(of: Void.self) { group in
        group.addTask {
          await collectStateFlow(vm.uiState) { newState in
            state = newState
          }
        }
        group.addTask {
          try? await vm.followWalletBalances()
        }
      }
    }
    .onChange(of: receiveRequested) { _, requested in
      if requested {
        showReceiveSheet = true
        receiveRequested = false
      }
    }
  }

  @ViewBuilder
  private func accountContent(state: SettingsUiState, onIntent: @escaping (SettingsIntent) -> Void)
    -> some View
  {
    let prefs = state.preferences
    let profiles = prefs.profiles
    let activeProfile = profiles.first(where: { $0.id == prefs.activeProfileId }) ?? profiles.first
    let activeIndex = profiles.firstIndex(where: { $0.id == activeProfile?.id }) ?? 0
    let ownerAddress = activeProfile?.ownerAddress ?? state.profile.ownerAddress
    let walletName = activeProfile?.walletDisplayName(position: Int32(activeIndex)) ?? "Wallet"
    let selectedAddress =
      activeProfile?.selectedSubaccount ?? prefs.selectedSubaccount ?? ownerAddress
    let subaccounts = ownerAddress.flatMap { state.subaccountsByOwner[$0] } ?? []
    let activeSubaccount =
      subaccounts.first(where: { $0.address == selectedAddress }) ?? subaccounts.first
    let supportsSubaccounts = state.capabilities.subaccounts
    // Receive ALWAYS targets the main/owner wallet address. On venues with smart trading accounts
    // (Decibel), funds arrive in the main wallet first and then transfer into the trading account.
    let receiveAddress = ownerAddress ?? selectedAddress
    let setupNeed = state.setupNeed
    let withdrawalEnabled =
      setupNeed == nil && !state.profile.apiOnly && selectedAddress != nil
      && state.capabilities.unavailableReason(kind: .funds) == nil

    accountScrollBody(
      state: state,
      walletName: walletName,
      ownerAddress: ownerAddress,
      selectedAddress: selectedAddress,
      receiveAddress: receiveAddress,
      activeProfile: activeProfile,
      profiles: profiles,
      subaccounts: subaccounts,
      activeAddress: activeSubaccount?.address ?? selectedAddress,
      supportsSubaccounts: supportsSubaccounts,
      withdrawalEnabled: withdrawalEnabled,
      onIntent: onIntent
    )
    .modifier(
      AccountSheetAnchorsModifier(
        state: state,
        venue: runtime.venue.descriptor,
        explorer: runtime.explorer,
        walletName: walletName,
        profiles: profiles,
        activeProfileId: activeProfile?.id,
        receiveAddress: receiveAddress,
        selectedAddress: selectedAddress,
        showReceiveSheet: $showReceiveSheet,
        showWithdrawSheet: $showWithdrawSheet,
        showWalletSwitcher: $showWalletSwitcher,
        onAddWallet: onAddWallet,
        onIntent: onIntent
      )
    )
    .onAppear {
      if receiveRequested {
        showReceiveSheet = true
        receiveRequested = false
      }
    }
    .onChange(of: state.pendingWithdrawal) { _, pending in
      if pending != nil {
        showWithdrawSheet = true
      }
    }
  }

  private func accountScrollBody(
    state: SettingsUiState,
    walletName: String,
    ownerAddress: String?,
    selectedAddress: String?,
    receiveAddress: String?,
    activeProfile: AccountProfile?,
    profiles: [AccountProfile],
    subaccounts: [TradingAccount],
    activeAddress: String?,
    supportsSubaccounts: Bool,
    withdrawalEnabled: Bool,
    onIntent: @escaping (SettingsIntent) -> Void
  ) -> some View {
    let setupNeed = state.setupNeed
    let venue = runtime.venue.descriptor

    return ScrollView(showsIndicators: false) {
      VStack(alignment: .leading, spacing: FlareSpacing.lg) {
        HStack(alignment: .center) {
          Text("Account")
            .font(FlareTypography.headlineMedium)
            .foregroundStyle(FlareColors.textPrimary)
          Spacer()
          Button(action: onOpenSettings) {
            Image(systemName: "gearshape")
              .font(.system(size: 18, weight: .medium))
              .foregroundStyle(FlareColors.textSecondary)
              .frame(width: 44, height: 44)
              .contentShape(Rectangle())
          }
          .buttonStyle(.flarePress)
          .accessibilityLabel("Settings")
        }

        if let error = state.error {
          ActionNoticeView(message: error, tone: .alert)
        }

        if activeProfile == nil {
          VStack(alignment: .leading, spacing: FlareSpacing.md) {
            Text("Your \(venue.displayName) wallet")
              .font(FlareTypography.headlineMedium)
              .foregroundStyle(FlareColors.textPrimary)

            Text(
              venue.setup.openTradingAccount
                ? "Set up an \(venue.chain.name) wallet and smart trading account to trade on \(venue.displayName)."
                : "Set up a \(venue.chain.name) wallet to trade on \(venue.displayName)."
            )
            .font(FlareTypography.bodyMedium)
            .foregroundStyle(FlareColors.textSecondary)

            FlareButton(
              text: "Set up wallet",
              action: onAddWallet
            )
            .padding(.top, FlareSpacing.sm)
          }
          .padding(.top, FlareSpacing.sm)
        } else {
          if let setupNeed {
            UnavailableNoticeView(
              reason: setupNeed.reason,
              need: setupNeed,
              onFinishSetup: onFinishSetup
            )
          } else if let profile = activeProfile, !profile.onboardingComplete {
            FlareButton(
              text: "Finish setup",
              action: { onContinueSetup(profile.id) }
            )
          }

          walletHeaderCard(
            walletName: walletName,
            ownerAddress: ownerAddress,
            multipleWallets: profiles.count > 1,
            canSwitch: true,
            onTapWallet: { showWalletSwitcher = true },
            onRenameWallet: activeProfile.map { prof in
              { onIntent(SettingsIntentRenameWallet(profileId: prof.id)) }
            }
          )

          VStack(alignment: .leading, spacing: FlareSpacing.sm) {
            HStack(spacing: FlareSpacing.sm) {
              FlareButton(
                text: "Receive",
                action: { showReceiveSheet = true },
                enabled: receiveAddress != nil && !state.profile.apiOnly
              )

              if venue.withdrawal != nil || state.capabilities.subaccounts {
                FlareButton(
                  text: "Withdraw",
                  action: {
                    onIntent(SettingsIntentOpenWithdraw.shared)
                    showWithdrawSheet = true
                  },
                  style: .outline,
                  enabled: withdrawalEnabled
                )
              }
            }

            if state.capabilities.inAppDeposit,
              ownerAddress != nil,
              selectedAddress != nil,
              setupNeed == nil,
              state.capabilities.unavailableReason(kind: .funds) == nil
            {
              FlareButton(
                text: "Top up trading account",
                action: onTopUpTradingAccount,
                style: .outline,
                enabled: !state.busy
              )
              Text(
                "Move USDC or swap \(venue.chain.feeToken) from your main wallet into your trading account."
              )
              .font(FlareTypography.bodySmall)
              .foregroundStyle(FlareColors.textSecondary)
            }
          }

          if !state.walletBalances.isEmpty || state.walletBalanceAddress != nil {
            walletBalancesCard(
              state: state,
              onRefresh: {
                onIntent(SettingsIntentRefreshWalletBalances.shared)
              })
          }

          if supportsSubaccounts || !subaccounts.isEmpty {
            tradingAccountsSection(
              state: state,
              activeProfile: activeProfile,
              subaccounts: subaccounts,
              activeAddress: activeAddress,
              onIntent: onIntent
            )
          }
        }
      }
      .padding(.horizontal, FlareSpacing.md)
      .padding(.top, FlareSpacing.sm)
      .padding(.bottom, FlareSpacing.xl)
    }
    .refreshable {
      onIntent(SettingsIntentLoadSubaccounts.shared)
      onIntent(SettingsIntentRefreshWalletBalances.shared)
    }
  }

  private func walletHeaderCard(
    walletName: String,
    ownerAddress: String?,
    multipleWallets: Bool,
    canSwitch: Bool,
    onTapWallet: @escaping () -> Void,
    onRenameWallet: (() -> Void)?
  ) -> some View {
    HStack(spacing: FlareSpacing.md) {
      Button(action: onTapWallet) {
        HStack(spacing: FlareSpacing.sm) {
          ZStack {
            Circle()
              .fill(FlareColors.elevated)
              .frame(width: 40, height: 40)
            Image(systemName: "wallet.bifold")
              .font(.system(size: 16, weight: .semibold))
              .foregroundStyle(FlareColors.positive)
          }

          VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 4) {
              Text(walletName)
                .font(FlareTypography.titleMedium)
                .foregroundStyle(FlareColors.textPrimary)
              if multipleWallets {
                Image(systemName: "chevron.down")
                  .font(.system(size: 11, weight: .semibold))
                  .foregroundStyle(FlareColors.textSecondary)
              }
            }
            if let ownerAddress {
              Text(AddressFormatKt.shortAddress(address: ownerAddress))
                .font(FlareTypography.labelSmall)
                .foregroundStyle(FlareColors.textSecondary)
            }
          }
          Spacer()
        }
        .contentShape(Rectangle())
      }
      .buttonStyle(.flarePress)
      .disabled(!canSwitch)

      if let onRenameWallet {
        Button(action: onRenameWallet) {
          Image(systemName: "pencil")
            .font(.system(size: 14, weight: .medium))
            .foregroundStyle(FlareColors.textSecondary)
            .frame(width: 36, height: 36)
            .background(FlareColors.elevated)
            .clipShape(Circle())
        }
        .buttonStyle(.flarePress)
        .accessibilityLabel("Rename wallet")
      }
    }
    .padding(FlareSpacing.md)
    .background(FlareColors.surface)
    .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))
    .overlay(
      RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
        .stroke(FlareColors.borderSubtle, lineWidth: 1)
    )
  }

  private func walletBalancesCard(state: SettingsUiState, onRefresh: @escaping () -> Void)
    -> some View
  {
    VStack(alignment: .leading, spacing: FlareSpacing.sm) {
      HStack {
        Text("Wallet balances")
          .font(FlareTypography.titleMedium)
          .foregroundStyle(FlareColors.textPrimary)
        Spacer()
        Button(action: onRefresh) {
          Image(systemName: "arrow.clockwise")
            .font(.system(size: 13, weight: .medium))
            .foregroundStyle(FlareColors.textSecondary)
        }
        .buttonStyle(.flarePress)
        .accessibilityLabel("Refresh wallet balances")
      }

      VStack(spacing: FlareSpacing.xs) {
        ForEach(state.walletBalances, id: \.symbol) { token in
          HStack(spacing: FlareSpacing.sm) {
            FlareAssetIconView(symbol: token.symbol, size: 28)
            Text(token.symbol)
              .font(FlareTypography.bodyMedium)
              .foregroundStyle(FlareColors.textPrimary)
            Spacer()
            Text(token.unavailable ? "Unavailable" : token.displayAmount)
              .font(FlareTypography.labelSmall)
              .monospacedDigit()
              .foregroundStyle(
                token.unavailable ? FlareColors.textTertiary : FlareColors.textPrimary)
          }
          .padding(.vertical, 4)
        }
      }
      .padding(FlareSpacing.md)
      .background(FlareColors.surface)
      .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))
      .overlay(
        RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
          .stroke(FlareColors.borderSubtle, lineWidth: 1)
      )
    }
  }

  private func tradingAccountsSection(
    state: SettingsUiState,
    activeProfile: AccountProfile?,
    subaccounts: [TradingAccount],
    activeAddress: String?,
    onIntent: @escaping (SettingsIntent) -> Void
  ) -> some View {
    VStack(alignment: .leading, spacing: FlareSpacing.sm) {
      HStack {
        Text("Trading accounts")
          .font(FlareTypography.titleMedium)
          .foregroundStyle(FlareColors.textPrimary)
        Spacer()
        if state.capabilities.createSubaccounts {
          Button {
            onIntent(SettingsIntentCreateSubaccountForActiveProfile.shared)
          } label: {
            HStack(spacing: 4) {
              if state.creatingSubaccount {
                ProgressView().controlSize(.mini).tint(FlareColors.positive)
              } else {
                Image(systemName: "plus")
                  .font(.system(size: 12, weight: .semibold))
              }
              Text("New account")
                .font(FlareTypography.labelLarge)
            }
            .foregroundStyle(FlareColors.positive)
          }
          .buttonStyle(.flarePress)
          .disabled(state.creatingSubaccount)
        }
      }

      if !state.subaccountsLoaded && subaccounts.isEmpty {
        VStack(spacing: FlareSpacing.sm) {
          ForEach(0..<2, id: \.self) { _ in
            RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
              .fill(FlareColors.surface)
              .frame(height: 60)
          }
        }
      } else if subaccounts.isEmpty {
        Text("No trading accounts yet for this wallet.")
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textSecondary)
          .padding(FlareSpacing.md)
          .frame(maxWidth: .infinity, alignment: .leading)
          .background(FlareColors.surface)
          .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))
      } else {
        VStack(spacing: FlareSpacing.xs) {
          ForEach(Array(subaccounts.enumerated()), id: \.element.address) { index, account in
            let isSelected = account.address == activeAddress
            let displayName =
              activeProfile?.tradingAccountDisplayName(
                address: account.address,
                venueLabel: account.label,
                position: Int32(index)
              ) ?? account.label ?? "Trading account \(index + 1)"

            HStack(spacing: FlareSpacing.sm) {
              Button {
                if let profileId = activeProfile?.id {
                  onIntent(
                    SettingsIntentSelectSubaccount(
                      profileId: profileId, subaccountAddress: account.address))
                }
              } label: {
                HStack(spacing: FlareSpacing.sm) {
                  Image(systemName: isSelected ? "largecircle.fill.circle" : "circle")
                    .font(.system(size: 16, weight: .medium))
                    .foregroundStyle(isSelected ? FlareColors.positive : FlareColors.textTertiary)

                  VStack(alignment: .leading, spacing: 2) {
                    Text(displayName)
                      .font(FlareTypography.bodyLarge)
                      .foregroundStyle(FlareColors.textPrimary)
                    Text(AddressFormatKt.shortAddress(address: account.address))
                      .font(FlareTypography.labelSmall)
                      .foregroundStyle(FlareColors.textSecondary)
                  }
                  Spacer()
                }
                .contentShape(Rectangle())
              }
              .buttonStyle(.flareRowPress)

              if let profileId = activeProfile?.id {
                Button {
                  onIntent(
                    SettingsIntentRenameTradingAccount(
                      profileId: profileId, address: account.address))
                } label: {
                  Image(systemName: "pencil")
                    .font(.system(size: 13, weight: .medium))
                    .foregroundStyle(FlareColors.textSecondary)
                    .frame(width: 32, height: 32)
                }
                .buttonStyle(.flarePress)
                .accessibilityLabel("Rename \(displayName)")
              }
            }
            .padding(FlareSpacing.md)
            .background(FlareColors.surface)
            .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))
            .overlay(
              RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
                .stroke(
                  isSelected ? FlareColors.positive.opacity(0.6) : FlareColors.borderSubtle,
                  lineWidth: 1)
            )
          }
        }
      }
    }
  }
}

private struct WalletSwitcherSheetView: View {
  let profiles: [AccountProfile]
  let activeProfileId: String?
  let onSelectProfile: (String) -> Void
  let onAddWallet: () -> Void
  let onDismiss: () -> Void

  var body: some View {
    FlareSheetContainer(title: "Wallets") {
      VStack(spacing: FlareSpacing.sm) {
        ForEach(Array(profiles.enumerated()), id: \.element.id) { index, item in
          let isSelected = item.id == activeProfileId
          let name = item.walletDisplayName(position: Int32(index))
          Button {
            onSelectProfile(item.id)
          } label: {
            HStack(spacing: FlareSpacing.sm) {
              Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                .foregroundStyle(isSelected ? FlareColors.positive : FlareColors.textTertiary)
              VStack(alignment: .leading, spacing: 2) {
                Text(name)
                  .font(FlareTypography.bodyLarge)
                  .foregroundStyle(FlareColors.textPrimary)
                Text(
                  item.ownerAddress.map { AddressFormatKt.shortAddress(address: $0) }
                    ?? "Trading wallet"
                )
                .font(FlareTypography.labelSmall)
                .foregroundStyle(FlareColors.textSecondary)
              }
              Spacer()
            }
            .padding(FlareSpacing.md)
            .background(FlareColors.elevated)
            .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))
          }
          .buttonStyle(.flarePress)
        }

        FlareButton(
          text: "Add wallet",
          action: onAddWallet
        )
        .padding(.top, FlareSpacing.sm)

        FlareButton(
          text: "Close",
          action: onDismiss,
          style: .outline
        )
      }
    }
  }
}

private struct AccountSheetAnchorsModifier: ViewModifier {
  let state: SettingsUiState
  let venue: VenueDescriptor
  let explorer: TransactionExplorer
  let walletName: String
  let profiles: [AccountProfile]
  let activeProfileId: String?
  let receiveAddress: String?
  let selectedAddress: String?
  @Binding var showReceiveSheet: Bool
  @Binding var showWithdrawSheet: Bool
  @Binding var showWalletSwitcher: Bool
  let onAddWallet: () -> Void
  let onIntent: (SettingsIntent) -> Void

  func body(content: Content) -> some View {
    content
      .background {
        Color.clear.sheet(isPresented: $showReceiveSheet) {
          if let address = receiveAddress {
            ReceiveSheetView(
              title: "Receive funds",
              accountLabel: walletName,
              address: address,
              venue: venue,
              onDismiss: { showReceiveSheet = false }
            )
            .presentationDetents([.large])
            .presentationBackground(FlareColors.surface)
          }
        }
      }
      .background {
        Color.clear.sheet(
          isPresented: $showWithdrawSheet,
          onDismiss: {
            onIntent(SettingsIntentDismissWithdraw.shared)
          }
        ) {
          WithdrawSheetView(
            state: state,
            venue: venue,
            explorer: explorer,
            activeAddress: selectedAddress,
            onIntent: onIntent,
            onDismiss: { showWithdrawSheet = false }
          )
          .presentationDetents([.large])
          .presentationBackground(FlareColors.surface)
        }
      }
      .background {
        Color.clear.sheet(isPresented: $showWalletSwitcher) {
          WalletSwitcherSheetView(
            profiles: profiles,
            activeProfileId: activeProfileId,
            onSelectProfile: { id in
              onIntent(SettingsIntentSelectProfile(id: id))
              showWalletSwitcher = false
            },
            onAddWallet: {
              showWalletSwitcher = false
              onAddWallet()
            },
            onDismiss: { showWalletSwitcher = false }
          )
          .presentationDetents([.medium, .large])
          .presentationBackground(FlareColors.surface)
        }
      }
      .background {
        Color.clear.sheet(
          isPresented: Binding(
            get: { state.nameEditor != nil },
            set: { shown in
              if !shown && state.nameEditor?.saving != true {
                onIntent(SettingsIntentDismissAccountName.shared)
              }
            }
          )
        ) {
          if let editor = state.nameEditor {
            AccountNameSheetView(editor: editor, onIntent: onIntent)
              .presentationDetents([.medium])
              .presentationBackground(FlareColors.surface)
          }
        }
      }
  }
}
