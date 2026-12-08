import SharedLogic
import SwiftUI

struct SettingsView: View {
  let sessionHost: IosCalovanSessionHost
  let runtime: IosCalovanRuntime
  let onBack: () -> Void

  @State private var settingsViewModel: SettingsViewModel?
  @State private var jevViewModel: JevSettingsViewModel?
  @State private var state: SettingsUiState?
  @State private var jevState: JevSettingsUiState?
  @State private var unifiedState = UnifiedSettingsUiState(
    defaultVenueId: AppStatePreferencesKt.DEFAULT_VENUE_ID,
    enabledVenueIds: AppStatePreferencesKt.DEFAULT_ENABLED_VENUE_IDS,
    globalSlippageBps: AppStatePreferencesKt.DEFAULT_GLOBAL_SLIPPAGE_BPS,
    venues: []
  )
  @State private var autoPausedNotice: String? = nil

  @State private var activeSheet: SettingsSheet? = nil

  private enum SettingsSheet: Identifiable {
    case tradingAccess
    case securityRecovery
    case builderSupport
    case referrals

    var id: Self { self }
  }

  var body: some View {
    VStack(spacing: 0) {
      BackBar(title: "Settings", onBack: onBack)

      if let state, let vm = settingsViewModel {
        settingsContent(state: state, onIntent: vm.onIntent)
      } else {
        Spacer()
        ProgressView().tint(CalovanColors.positive)
        Spacer()
      }
    }
    .background(CalovanColors.canvas.ignoresSafeArea())
    .task {
      let sVm = settingsViewModel ?? runtime.walletViewModelOwner.settingsViewModel()
      let jVm = jevViewModel ?? runtime.walletViewModelOwner.jevSettingsViewModel()
      let uVm = sessionHost.unifiedSettingsViewModel
      settingsViewModel = sVm
      jevViewModel = jVm
      unifiedState = uVm.uiState.value

      await withTaskGroup(of: Void.self) { group in
        group.addTask {
          await collectStateFlow(uVm.uiState) { nextUnified in
            unifiedState = nextUnified
          }
        }
        group.addTask {
          await collectStateFlow(sVm.uiState) { newState in
            state = newState
          }
        }
        group.addTask {
          await collectStateFlow(jVm.uiState) { newJevState in
            jevState = newJevState
          }
        }
        group.addTask {
          try? await sVm.followReferralsWhileVisible()
        }
      }
    }
  }

  @ViewBuilder
  private func settingsContent(state: SettingsUiState, onIntent: @escaping (SettingsIntent) -> Void)
    -> some View
  {
    let descriptor = runtime.venue.descriptor
    let caps = state.capabilities
    let setup = descriptor.setup
    let prefs = state.preferences
    let slippageOptions: [(label: String, bps: Int32)] = [
      ("0.1%", 10),
      ("0.5%", 50),
      ("1.0%", 100),
      ("2.0%", 200),
    ]

    ScrollView(showsIndicators: false) {
      VStack(alignment: .leading, spacing: CalovanSpacing.lg) {
        sectionHeader("Venues")
        VStack(alignment: .leading, spacing: CalovanSpacing.md) {
          VStack(alignment: .leading, spacing: CalovanSpacing.xs) {
            Text("Default venue")
              .font(CalovanTypography.titleMedium)
              .foregroundStyle(CalovanColors.textPrimary)
            Text("Preferred exchange when an asset trades on multiple venues.")
              .font(CalovanTypography.bodySmall)
              .foregroundStyle(CalovanColors.textSecondary)

            HStack(spacing: CalovanSpacing.xs) {
              ForEach(unifiedState.venues, id: \.venueId) { venue in
                CalovanChip(
                  text: venue.descriptor.displayName,
                  selected: unifiedState.defaultVenueId == venue.venueId,
                  enabled: true,
                  action: {
                    sessionHost.unifiedSettingsViewModel.setDefaultVenue(venueId: venue.venueId)
                  }
                )
              }
            }
            .padding(.top, 4)
          }
          .padding(CalovanSpacing.md)
          .background(CalovanColors.surface)
          .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
          .overlay(
            RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
              .stroke(CalovanColors.borderSubtle, lineWidth: 1)
          )

          VStack(spacing: CalovanSpacing.xs) {
            ForEach(unifiedState.venues, id: \.venueId) { venue in
              let isEnabled = unifiedState.isVenueEnabled(venueId: venue.venueId)
              let canToggle = unifiedState.canDisableVenue(venueId: venue.venueId)
              SwitchRow(
                title: venue.descriptor.displayName,
                subtitle:
                  "Include \(venue.descriptor.chainSubtitle) markets in feed and Trade switcher.",
                isOn: Binding(
                  get: { isEnabled },
                  set: { next in
                    sessionHost.unifiedSettingsViewModel.setVenueEnabled(
                      venueId: venue.venueId,
                      enabled: next
                    )
                  }
                ),
                enabled: canToggle
              )
            }
          }
        }

        sectionHeader("Trading")
        VStack(alignment: .leading, spacing: CalovanSpacing.md) {
          VStack(alignment: .leading, spacing: CalovanSpacing.xs) {
            Text("Max slippage tolerance")
              .font(CalovanTypography.titleMedium)
              .foregroundStyle(CalovanColors.textPrimary)
            Text(
              "Global default across all venues. Orders cancel if price moves beyond this threshold."
            )
            .font(CalovanTypography.bodySmall)
            .foregroundStyle(CalovanColors.textSecondary)

            HStack(spacing: CalovanSpacing.xs) {
              ForEach(slippageOptions, id: \.bps) { option in
                CalovanChip(
                  text: option.label,
                  selected: unifiedState.globalSlippageBps == option.bps,
                  enabled: !state.busy,
                  action: {
                    sessionHost.unifiedSettingsViewModel.setGlobalSlippageBps(
                      slippageBps: option.bps
                    )
                  }
                )
              }
            }
            .padding(.top, 4)
          }
          .padding(CalovanSpacing.md)
          .background(CalovanColors.surface)
          .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
          .overlay(
            RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
              .stroke(CalovanColors.borderSubtle, lineWidth: 1)
          )

          VStack(spacing: CalovanSpacing.xs) {
            SwitchRow(
              title: "Confirm transactions",
              subtitle: "Review order details and estimated impact before sending.",
              isOn: Binding(
                get: { prefs.confirmTransactions },
                set: { onIntent(SettingsIntentSetConfirmTransactions(confirm: $0)) }
              ),
              enabled: !state.busy
            )

            ActionRow(
              title: "Pause auto trading",
              subtitle: prefs.autoTradingActive
                ? "Stop all running strategies immediately"
                : (autoPausedNotice ?? "Auto trading is idle"),
              trailingText: prefs.autoTradingActive ? "Pause" : nil,
              showChevron: false,
              enabled: prefs.autoTradingActive
            ) {
              runtime.pauseAutoTrading(reason: "Paused from Settings")
              autoPausedNotice = "Auto trading paused"
            }

            if setup.enableTrading {
              ActionRow(
                title: "Trading access",
                subtitle: state.delegationsLoaded
                  ? "\(state.delegations.count) active key\(state.delegations.count == 1 ? "" : "s")"
                  : "Manage delegated trading keys"
              ) {
                onIntent(SettingsIntentLoadDelegations.shared)
                activeSheet = .tradingAccess
              }
            }
          }
        }

        sectionHeader("Intelligence")
        VStack(spacing: CalovanSpacing.xs) {
          let configured = jevState?.metadata.configured ?? prefs.jevKeyConfigured
          let jevEnabled = jevState?.metadata.enabled ?? prefs.useJevConfluence

          SwitchRow(
            title: "Jev confluence",
            subtitle: configured
              ? "Require AI confluence agreement in strategies and auto-trading."
              : "Save a Jev API key to enable confluence filtering.",
            isOn: Binding(
              get: { jevEnabled && configured },
              set: { enabled in
                jevViewModel?.onIntent(intent: JevSettingsIntentSetEnabled(enabled: enabled))
              }
            ),
            enabled: configured && jevState?.busy != true
          )

          ActionRow(
            title: "Jev API key",
            subtitle: configured ? "Stored securely in Keychain" : "Not configured",
            trailingText: configured ? "Configured" : "Add"
          ) {
            jevViewModel?.onIntent(intent: JevSettingsIntentOpen.shared)
          }
        }

        if descriptor.builderFee != nil || state.referral.enabled {
          sectionHeader("Protocol & referrals")
          VStack(spacing: CalovanSpacing.xs) {
            if descriptor.builderFee != nil {
              let activeBps = prefs.builderFeeBps
              ActionRow(
                title: "Builder support",
                subtitle: (prefs.builderApproved && prefs.builderOptedIn && activeBps > 0)
                  ? "Supporting Calovan at \(activeBps) bps"
                  : "Optional developer fee on fills"
              ) {
                activeSheet = .builderSupport
              }
            }

            if state.referral.enabled {
              ActionRow(
                title: "Referrals",
                subtitle: state.referral.appliedCode.map { "Active code: \($0)" }
                  ?? "Redeem a referral code"
              ) {
                activeSheet = .referrals
              }
            }
          }
        }

        if setup.enableTrading || state.profile.ownerAddress != nil
          || state.profile.apiWalletAddress != nil
        {
          sectionHeader("Security & recovery")
          ActionRow(
            title: "Security & recovery",
            subtitle: "Reveal wallet secrets or manage device keys"
          ) {
            activeSheet = .securityRecovery
          }
        }

        sectionHeader("About")
        VStack(spacing: 2) {
          DetailRow(label: "Venue", value: descriptor.displayName)
          DetailRow(label: "Network", value: descriptor.chainSubtitle)
          DetailRow(label: "App version", value: CalovanAppInfo.versionString)
        }
        .padding(CalovanSpacing.md)
        .background(CalovanColors.surface)
        .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
        .overlay(
          RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
            .stroke(CalovanColors.borderSubtle, lineWidth: 1)
        )

        if let error = state.error {
          ActionNoticeView(message: error, tone: .alert)
        }
      }
      .padding(.horizontal, CalovanSpacing.md)
      .padding(.vertical, CalovanSpacing.md)
    }
    .background {
      Color.clear.sheet(item: $activeSheet) { sheet in
        switch sheet {
        case .tradingAccess:
          TradingAccessSheetView(
            state: state,
            onIntent: onIntent,
            onDismiss: { activeSheet = nil }
          )
          .presentationDetents([.large])
          .presentationBackground(CalovanColors.surface)
        case .securityRecovery:
          SecurityRecoverySheetView(
            state: state,
            venue: descriptor,
            onIntent: onIntent,
            onDismiss: { activeSheet = nil }
          )
          .presentationDetents([.large])
          .presentationBackground(CalovanColors.surface)
        case .builderSupport:
          BuilderSupportSheetView(
            state: state,
            venue: descriptor,
            onIntent: onIntent,
            onDismiss: { activeSheet = nil }
          )
          .presentationDetents([.large])
          .presentationBackground(CalovanColors.surface)
        case .referrals:
          ReferralSettingsSheetView(
            state: state,
            onIntent: onIntent,
            onDismiss: { activeSheet = nil }
          )
          .presentationDetents([.medium, .large])
          .presentationBackground(CalovanColors.surface)
        }
      }
    }
    .background {
      Color.clear.sheet(
        isPresented: Binding(
          get: { jevState?.sheetOpen == true },
          set: { open in
            if !open {
              jevViewModel?.onIntent(intent: JevSettingsIntentDismiss.shared)
            }
          }
        )
      ) {
        if let jevState, let jevVm = jevViewModel {
          JevKeySheetView(state: jevState, onIntent: jevVm.onIntent)
            .presentationDetents([.medium, .large])
            .presentationBackground(CalovanColors.surface)
        }
      }
    }
  }

  private func sectionHeader(_ title: String) -> some View {
    Text(title)
      .font(CalovanTypography.labelLarge)
      .foregroundStyle(CalovanColors.textSecondary)
      .textCase(.uppercase)
  }
}
