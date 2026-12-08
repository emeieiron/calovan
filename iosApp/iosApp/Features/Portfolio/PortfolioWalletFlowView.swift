import SharedLogic
import SwiftUI

enum PortfolioInlineFlow: Equatable {
  case none
  case createWallet
  case resumeBackup(venueId: String, profileId: String)
  case importWallet
  case venueReadiness(imported: Bool)
  case venueActivation(venueId: String, profileId: String?)
}

private func venueAccentDot(_ venueId: String) -> Color {
  switch venueId.lowercased() {
  case "jupiter": CalovanColors.positive
  case "decibel": CalovanColors.info
  case "hyperliquid": CalovanColors.warning
  case "phoenix": CalovanColors.indicatorOrange
  default: CalovanColors.textTertiary
  }
}

/// Clean Portfolio zero-state when no wallet exists on the device yet: zero fake `$0.00` balance,
/// zero duplicate "Set up wallet" venue cards — direct Create / Import choice with a quiet preview
/// of what one recovery phrase unlocks.
struct PortfolioNoWalletView: View {
  let venueCards: [VenuePortfolioCard]
  let onCreateWallet: () -> Void
  let onImportWallet: () -> Void

  private var rows: [WalletIntroVenueRow] {
    venueCards.map { card in
      WalletIntroVenueRow(
        id: card.venueId,
        name: card.displayName,
        subtitle: card.descriptor.chainSubtitle,
        trailing: card.statusSummary,
        accent: venueAccentDot(card.venueId),
        trailingIsPill: true,
        trailingAccent: card.venueId.lowercased() == "jupiter"
      )
    }
  }

  var body: some View {
    WalletIntroSurfaceView(
      eyebrow: "SELF-CUSTODY WALLET",
      eyebrowColor: CalovanColors.positive,
      subtitle: "Create or import a single recovery phrase to trade across Calovan.",
      venueRows: rows
    ) {
      HStack(spacing: 10) {
        CalovanMarkView(barColor: { _ in CalovanColors.positive })
          .frame(width: 22, height: 22)
        Text("Portfolio")
          .font(CalovanTypography.labelLarge)
          .foregroundStyle(CalovanColors.textSecondary)
        Spacer()
      }
      .padding(.horizontal, 24)
      .padding(.top, 16)
    } actions: {
      CalovanButton(text: "Create wallet", action: onCreateWallet)
      CalovanButton(
        text: "Import recovery phrase or key",
        action: onImportWallet,
        style: .outline
      )
    }
  }
}

/// Resumable Portfolio state when a locally generated wallet has not yet had its 12-word recovery
/// phrase verified. Never shows `$0.00` or receive addresses until backup is confirmed.
struct PortfolioBackupPendingView: View {
  let working: Bool
  let error: String?
  let onResumeBackup: () -> Void
  let onStartOver: () -> Void

  @State private var confirmStartOver = false

  var body: some View {
    VStack(spacing: 0) {
      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: 0) {
          HStack(spacing: 10) {
            CalovanMarkView(barColor: { bar in
              bar == 0 ? CalovanColors.positive : CalovanColors.borderStrong
            })
            .frame(width: 22, height: 22)
            Text("Portfolio")
              .font(CalovanTypography.labelLarge)
              .foregroundStyle(CalovanColors.textSecondary)
          }
          .padding(.top, 16)

          HStack(spacing: 6) {
            Circle()
              .fill(CalovanColors.warning)
              .frame(width: 6, height: 6)
            Text("STEP 1 OF 2 · BACKUP INCOMPLETE")
              .font(CalovanTypography.labelSmall)
              .tracking(0.8)
              .foregroundStyle(CalovanColors.warning)
          }
          .padding(.horizontal, 10)
          .padding(.vertical, 5)
          .background(CalovanColors.warning.opacity(0.14), in: Capsule())
          .padding(.top, 24)

          Text("Finish backing up\nyour wallet.")
            .font(CalovanTypography.headlineLarge)
            .foregroundStyle(CalovanColors.textPrimary)
            .padding(.top, 12)

          Text(
            "Your recovery phrase was created on this device, but hasn’t been verified yet. Confirm it to unlock your venues."
          )
          .font(CalovanTypography.bodyMedium)
          .foregroundStyle(CalovanColors.textSecondary)
          .padding(.top, 8)

          VStack(spacing: 0) {
            backupProgressRow(
              title: "Wallet created on this device",
              subtitle: "Encrypted in your hardware vault",
              state: .done
            )
            Divider().overlay(CalovanColors.borderSubtle)
            backupProgressRow(
              title: "Verify recovery phrase",
              subtitle: "Reveal and confirm 3 words to continue",
              state: .current
            )
            Divider().overlay(CalovanColors.borderSubtle)
            backupProgressRow(
              title: "Unlock venues",
              subtitle: "Jupiter, Phoenix, Decibel & Hyperliquid addresses",
              state: .pending
            )
          }
          .padding(.horizontal, 16)
          .background(
            CalovanColors.surface,
            in: RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
          )
          .overlay(
            RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
              .stroke(CalovanColors.borderSubtle, lineWidth: 1)
          )
          .padding(.top, 24)
          .padding(.bottom, 20)
        }
        .padding(.horizontal, 24)
      }

      VStack(spacing: 10) {
        if let error {
          ActionNoticeView(message: error, tone: .alert)
        }
        CalovanButton(text: "Resume backup", action: onResumeBackup, enabled: !working)
        CalovanButton(
          text: "Start over",
          action: { confirmStartOver = true },
          style: .outline,
          enabled: !working,
          working: working
        )
      }
      .padding(.horizontal, 24)
      .padding(.top, 10)
      .padding(.bottom, 16)
    }
    .background(CalovanColors.canvas.ignoresSafeArea())
    .sheet(isPresented: $confirmStartOver) {
      CalovanConfirmSheetView(
        title: "Discard unverified wallet?",
        message:
          "This recovery phrase has never been verified or funded. Starting over lets you create a new wallet or import an existing one.",
        confirmLabel: "Start over",
        onConfirm: {
          confirmStartOver = false
          onStartOver()
        },
        onDismiss: { confirmStartOver = false }
      )
      .presentationDetents([.medium])
      .calovanSheetChrome()
    }
  }

  private enum RowState {
    case done, current, pending
  }

  private func backupProgressRow(title: String, subtitle: String, state: RowState) -> some View {
    HStack(spacing: 12) {
      ZStack {
        switch state {
        case .done:
          Image(systemName: "checkmark.circle.fill")
            .font(.system(size: 18))
            .foregroundStyle(CalovanColors.positive)
        case .current:
          Circle()
            .stroke(CalovanColors.warning, lineWidth: 2)
            .frame(width: 16, height: 16)
            .overlay(Circle().fill(CalovanColors.warning).frame(width: 6, height: 6))
        case .pending:
          Circle()
            .stroke(CalovanColors.borderStrong, lineWidth: 1.5)
            .frame(width: 16, height: 16)
        }
      }
      .frame(width: 22, height: 22)

      VStack(alignment: .leading, spacing: 2) {
        Text(title)
          .font(CalovanTypography.labelLarge)
          .foregroundStyle(state == .pending ? CalovanColors.textSecondary : CalovanColors.textPrimary)
        Text(subtitle)
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(state == .current ? CalovanColors.warning : CalovanColors.textTertiary)
      }
      Spacer()
    }
    .padding(.vertical, 13)
  }
}

/// Inline Import wrapper letting users import a universal 12/24-word recovery phrase (all 3 venues)
/// OR switch cleanly to a single-venue private key / Decibel trading key with the venue's native
/// parser.
struct PortfolioInlineImportView: View {
  let sessionHost: IosCalovanSessionHost
  let onUniversalImported: () -> Void
  let onSingleVenueImported: () -> Void
  let onCancel: () -> Void

  private enum ImportMode: Hashable {
    case recoveryPhrase
    case singleVenue
  }

  @State private var importMode: ImportMode = .recoveryPhrase
  @State private var selectedVenueId: String = "decibel"

  private var availableVenues: [VenueDescriptor] {
    sessionHost.venueDescriptors
  }

  private var universalHostVenueId: String {
    availableVenues.first(where: { $0.id.caseInsensitiveCompare("jupiter") == .orderedSame })?.id
      ?? sessionHost.defaultVenueId.value
  }

  var body: some View {
    Group {
      switch importMode {
      case .recoveryPhrase:
        OnboardingRouteView(
          runtime: sessionHost.runtimeFor(venueId: universalHostVenueId),
          initialMode: OnboardingContractKt.WALLET_ONLY_IMPORT,
          recoveryPhraseOnly: true,
          importTopAccessory: AnyView(importModeAccessory),
          onCompleted: onUniversalImported,
          onBack: onCancel,
          onClose: onCancel
        )
        .id("portfolio-import-phrase")
      case .singleVenue:
        OnboardingRouteView(
          runtime: sessionHost.runtimeFor(venueId: selectedVenueId),
          initialMode: "IMPORT",
          recoveryPhraseOnly: false,
          importTopAccessory: AnyView(importModeAccessory),
          onCompleted: onSingleVenueImported,
          onBack: onCancel,
          onClose: onCancel
        )
        .id("portfolio-import-venue-\(selectedVenueId)")
      }
    }
  }

  private var importModeAccessory: some View {
    VStack(alignment: .leading, spacing: 10) {
      CalovanSegmentedControl(
        options: [ImportMode.recoveryPhrase, ImportMode.singleVenue],
        selected: importMode,
        label: { $0 == .recoveryPhrase ? "Recovery phrase" : "Venue key" },
        onSelect: { next in
          withAnimation(CalovanMotion.enter(0.18)) {
            importMode = next
          }
        }
      )

      if importMode == .singleVenue {
        HStack(spacing: 8) {
          ForEach(availableVenues, id: \.id) { descriptor in
            let selected = descriptor.id == selectedVenueId
            Button {
              CalovanHaptics.selection()
              selectedVenueId = descriptor.id
            } label: {
              HStack(spacing: 6) {
                Circle()
                  .fill(venueAccentDot(descriptor.id))
                  .frame(width: 6, height: 6)
                Text(descriptor.displayName)
                  .font(CalovanTypography.labelMedium)
                  .foregroundStyle(selected ? CalovanColors.textPrimary : CalovanColors.textSecondary)
              }
              .padding(.horizontal, 12)
              .padding(.vertical, 7)
              .background(
                selected ? CalovanColors.elevated : CalovanColors.surface,
                in: Capsule()
              )
              .overlay(
                Capsule()
                  .stroke(
                    selected ? CalovanColors.positive.opacity(0.7) : CalovanColors.borderSubtle,
                    lineWidth: 1
                  )
              )
            }
            .buttonStyle(.calovanPress)
          }
        }

        Text("A private key unlocks only the selected venue. Use a recovery phrase for all venues.")
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(CalovanColors.textTertiary)
      }
    }
  }
}

/// Inline post-backup / post-import readiness step on the exact same Portfolio screen: shows which
/// venues are tradeable right now, which need a deposit first, and offers 1-tap inline Decibel setup.
struct PortfolioVenueReadinessView: View {
  let state: UnifiedPortfolioUiState
  let imported: Bool
  let onSetupVenue: (_ venueId: String, _ profileId: String?) -> Void
  let onRetryMissingVenues: () -> Void
  let onDone: () -> Void

  private var orderedCards: [VenuePortfolioCard] { state.venueCards }

  private var nextSetupVenue: VenuePortfolioCard? {
    orderedCards.first { $0.setupStatus == .needsSetup }
  }

  var body: some View {
    VStack(spacing: 0) {
      HStack {
        CalovanMarkView(barColor: { _ in CalovanColors.positive })
          .frame(width: 24, height: 24)
        Spacer()
        Button(action: onDone) {
          Image(systemName: "xmark")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(CalovanColors.textSecondary)
            .frame(width: 32, height: 32)
            .background(CalovanColors.elevated, in: Circle())
        }
        .buttonStyle(.calovanPress)
        .accessibilityLabel("Done")
      }
      .frame(height: 56)
      .padding(.horizontal, 24)

      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: 0) {
          HStack(spacing: 6) {
            Image(systemName: "checkmark.circle.fill")
              .font(.system(size: 13, weight: .semibold))
              .foregroundStyle(CalovanColors.positive)
            Text(imported ? "WALLET IMPORTED" : "WALLET BACKED UP")
              .font(CalovanTypography.labelSmall)
              .tracking(0.8)
              .foregroundStyle(CalovanColors.positive)
          }
          .padding(.horizontal, 10)
          .padding(.vertical, 5)
          .background(CalovanColors.positive.opacity(0.12), in: Capsule())
          .padding(.top, 8)

          Text("Your wallet is ready.")
            .font(CalovanTypography.headlineLarge)
            .foregroundStyle(CalovanColors.textPrimary)
            .padding(.top, 12)

          Text(
            "One recovery phrase now powers your addresses across Calovan. Here’s where each venue stands:"
          )
          .font(CalovanTypography.bodyMedium)
          .foregroundStyle(CalovanColors.textSecondary)
          .padding(.top, 8)

          VStack(spacing: 0) {
            ForEach(Array(orderedCards.enumerated()), id: \.element.venueId) { index, card in
              if index > 0 {
                Divider().overlay(CalovanColors.borderSubtle)
              }
              readinessRow(card)
            }
          }
          .padding(.horizontal, 16)
          .background(
            CalovanColors.surface,
            in: RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
          )
          .overlay(
            RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
              .stroke(CalovanColors.borderSubtle, lineWidth: 1)
          )
          .padding(.top, 22)

          if state.hasMissingSiblingVenues {
            VStack(alignment: .leading, spacing: 10) {
              ActionNoticeView(
                message: state.actionError
                  ?? "One or more venues didn’t finish deriving from your recovery phrase.",
                tone: .alert
              )
              CalovanButton(
                text: "Retry syncing venues",
                action: onRetryMissingVenues,
                style: .outline,
                working: state.workingAction
              )
            }
            .padding(.top, 16)
          } else if let error = state.actionError {
            ActionNoticeView(message: error, tone: .alert)
              .padding(.top, 16)
          }

          Spacer().frame(height: 24)
        }
        .padding(.horizontal, 24)
      }

      VStack(spacing: 10) {
        if let venue = nextSetupVenue {
          CalovanButton(
            text: venue.tradingAccountOpened
              ? "Finish \(venue.displayName) setup"
              : "Set up \(venue.displayName) now",
            action: { onSetupVenue(venue.venueId, venue.activeProfileId) }
          )
          CalovanButton(
            text: "Go to Portfolio",
            action: onDone,
            style: .outline
          )
        } else {
          CalovanButton(text: "Go to Portfolio", action: onDone)
        }
      }
      .padding(.horizontal, 24)
      .padding(.top, 8)
      .padding(.bottom, 16)
    }
    .background(CalovanColors.canvas.ignoresSafeArea())
  }

  private func readinessRow(_ card: VenuePortfolioCard) -> some View {
    let badgeText: String
    let badgeColor: Color
    let badgeBg: Color
    let detail: String

    switch card.setupStatus {
    case .ready:
      badgeText = "Ready"
      badgeColor = CalovanColors.positive
      badgeBg = CalovanColors.positive.opacity(0.14)
      detail = "Fund your wallet and trade immediately."
    case .needsSetup:
      badgeText = card.tradingAccountOpened ? "1 step left" : "Setup needed"
      badgeColor = CalovanColors.warning
      badgeBg = CalovanColors.warning.opacity(0.14)
      detail =
        card.tradingAccountOpened
        ? "Trading account open · Enable trading on this phone."
        : "Free 1-step setup · Network fees covered by Calovan."
    case .awaitingFunds:
      if card.readyToEnableTrading {
        badgeText = "Enable trading"
        badgeColor = CalovanColors.positive
        badgeBg = CalovanColors.positive.opacity(0.14)
        detail = "Deposit detected · Ready to enable trading."
      } else {
        badgeText = card.awaitingFundsBadge
        badgeColor = CalovanColors.textSecondary
        badgeBg = CalovanColors.elevated
        detail = card.awaitingFundsDetail
      }
    case .notConfigured:
      badgeText = "Not synced"
      badgeColor = CalovanColors.warning
      badgeBg = CalovanColors.warning.opacity(0.14)
      detail = "Tap Retry syncing venues below to derive this address."
    }

    return VStack(alignment: .leading, spacing: 6) {
      HStack(spacing: 8) {
        if card.setupStatus == .ready {
          Image(systemName: "checkmark.circle.fill")
            .font(.system(size: 16))
            .foregroundStyle(CalovanColors.positive)
        } else {
          Circle()
            .fill(card.setupStatus == .notConfigured ? CalovanColors.warning : badgeColor)
            .frame(width: 8, height: 8)
            .padding(.horizontal, 4)
        }
        Text(card.displayName)
          .font(CalovanTypography.titleMedium)
          .foregroundStyle(CalovanColors.textPrimary)
        Text(card.descriptor.chainSubtitle)
          .font(CalovanTypography.labelSmall)
          .foregroundStyle(CalovanColors.textTertiary)
        Spacer()
        Text(badgeText)
          .font(CalovanTypography.labelSmall)
          .foregroundStyle(badgeColor)
          .padding(.horizontal, 8)
          .padding(.vertical, 4)
          .background(badgeBg, in: Capsule())
      }

      Text(detail)
        .font(CalovanTypography.bodySmall)
        .foregroundStyle(CalovanColors.textSecondary)
        .padding(.leading, 24)

      if let address = card.ownerAddress {
        Text(AddressFormatKt.shortAddress(address: address))
          .font(CalovanTypography.labelSmall)
          .monospacedDigit()
          .foregroundStyle(CalovanColors.textTertiary)
          .padding(.leading, 24)
      }
    }
    .padding(.vertical, 14)
  }
}
