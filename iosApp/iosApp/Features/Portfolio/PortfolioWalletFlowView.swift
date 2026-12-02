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

/// Ordered venue cards so immediately tradeable venues lead ("what can I trade right now?"),
/// followed by 1-step free activation (Decibel), followed by deposit-gated activation (Hyperliquid).
func orderedPortfolioVenueCards(_ cards: [VenuePortfolioCard]) -> [VenuePortfolioCard] {
  func priority(_ card: VenuePortfolioCard) -> Int {
    switch card.venueId.lowercased() {
    case "jupiter": 0
    case "decibel": 1
    case "hyperliquid": 2
    default: 3
    }
  }
  return cards.sorted { priority($0) < priority($1) }
}

private func venueAccentDot(_ venueId: String) -> Color {
  switch venueId.lowercased() {
  case "jupiter": FlareColors.positive
  case "decibel": FlareColors.info
  case "hyperliquid": FlareColors.warning
  default: FlareColors.textTertiary
  }
}

/// Clean Portfolio zero-state when no wallet exists on the device yet: zero fake `$0.00` balance,
/// zero duplicate "Set up wallet" venue cards — direct Create / Import choice with a quiet preview
/// of what one recovery phrase unlocks.
struct PortfolioNoWalletView: View {
  let venueCards: [VenuePortfolioCard]
  let onCreateWallet: () -> Void
  let onImportWallet: () -> Void

  private var previewVenues: [VenuePortfolioCard] {
    orderedPortfolioVenueCards(venueCards)
  }

  var body: some View {
    VStack(spacing: 0) {
      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: 0) {
          HStack(spacing: 10) {
            FlareMarkView(barColor: { _ in FlareColors.positive })
              .frame(width: 22, height: 22)
            Text("Portfolio")
              .font(FlareTypography.labelLarge)
              .foregroundStyle(FlareColors.textSecondary)
          }
          .padding(.top, 16)

          HStack(spacing: 6) {
            Image(systemName: "shield.lefthalf.filled")
              .font(.system(size: 12, weight: .semibold))
              .foregroundStyle(FlareColors.positive)
            Text("SELF-CUSTODY WALLET")
              .font(FlareTypography.labelSmall)
              .tracking(0.8)
              .foregroundStyle(FlareColors.positive)
          }
          .padding(.top, 26)

          Text("One wallet.\nEvery venue.")
            .font(FlareTypography.headlineLarge)
            .foregroundStyle(FlareColors.textPrimary)
            .padding(.top, 10)

          Text("Create or import a single recovery phrase to trade across Flare.")
            .font(FlareTypography.bodyMedium)
            .foregroundStyle(FlareColors.textSecondary)
            .padding(.top, 8)

          if !previewVenues.isEmpty {
            VStack(spacing: 0) {
              ForEach(Array(previewVenues.enumerated()), id: \.element.venueId) { index, card in
                if index > 0 {
                  Divider().overlay(FlareColors.borderSubtle)
                }
                HStack(spacing: 10) {
                  Circle()
                    .fill(venueAccentDot(card.venueId))
                    .frame(width: 7, height: 7)
                  VStack(alignment: .leading, spacing: 1) {
                    Text(card.displayName)
                      .font(FlareTypography.labelLarge)
                      .foregroundStyle(FlareColors.textPrimary)
                    Text(card.descriptor.chainSubtitle)
                      .font(FlareTypography.bodySmall)
                      .foregroundStyle(FlareColors.textTertiary)
                  }
                  Spacer()
                  Text(card.statusSummary)
                    .font(FlareTypography.labelSmall)
                    .foregroundStyle(
                      card.venueId.lowercased() == "jupiter"
                        ? FlareColors.positive : FlareColors.textSecondary
                    )
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(
                      card.venueId.lowercased() == "jupiter"
                        ? FlareColors.positive.opacity(0.12) : FlareColors.elevated,
                      in: Capsule()
                    )
                }
                .padding(.vertical, 13)
              }
            }
            .padding(.horizontal, 16)
            .background(
              FlareColors.surface,
              in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
            )
            .overlay(
              RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
                .stroke(FlareColors.borderSubtle, lineWidth: 1)
            )
            .padding(.top, 24)
          }

          HStack(alignment: .top, spacing: 8) {
            Image(systemName: "lock.fill")
              .font(.system(size: 12))
              .foregroundStyle(FlareColors.textTertiary)
              .padding(.top, 2)
            Text(
              "Generated locally on this device. Only you hold your keys — Flare never sees your recovery phrase."
            )
            .font(FlareTypography.bodySmall)
            .foregroundStyle(FlareColors.textTertiary)
          }
          .padding(.top, 16)
          .padding(.bottom, 20)
        }
        .padding(.horizontal, 24)
      }

      VStack(spacing: 10) {
        FlareButton(text: "Create wallet", action: onCreateWallet)
        FlareButton(
          text: "Import recovery phrase or key",
          action: onImportWallet,
          style: .outline
        )
      }
      .padding(.horizontal, 24)
      .padding(.top, 10)
      .padding(.bottom, 16)
    }
    .background(FlareColors.canvas.ignoresSafeArea())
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
            FlareMarkView(barColor: { bar in
              bar == 0 ? FlareColors.positive : FlareColors.borderStrong
            })
            .frame(width: 22, height: 22)
            Text("Portfolio")
              .font(FlareTypography.labelLarge)
              .foregroundStyle(FlareColors.textSecondary)
          }
          .padding(.top, 16)

          HStack(spacing: 6) {
            Circle()
              .fill(FlareColors.warning)
              .frame(width: 6, height: 6)
            Text("STEP 1 OF 2 · BACKUP INCOMPLETE")
              .font(FlareTypography.labelSmall)
              .tracking(0.8)
              .foregroundStyle(FlareColors.warning)
          }
          .padding(.horizontal, 10)
          .padding(.vertical, 5)
          .background(FlareColors.warning.opacity(0.14), in: Capsule())
          .padding(.top, 24)

          Text("Finish backing up\nyour wallet.")
            .font(FlareTypography.headlineLarge)
            .foregroundStyle(FlareColors.textPrimary)
            .padding(.top, 12)

          Text(
            "Your recovery phrase was created on this device, but hasn’t been verified yet. Confirm it to unlock your venues."
          )
          .font(FlareTypography.bodyMedium)
          .foregroundStyle(FlareColors.textSecondary)
          .padding(.top, 8)

          VStack(spacing: 0) {
            backupProgressRow(
              title: "Wallet created on this device",
              subtitle: "Encrypted in your hardware vault",
              state: .done
            )
            Divider().overlay(FlareColors.borderSubtle)
            backupProgressRow(
              title: "Verify recovery phrase",
              subtitle: "Reveal and confirm 3 words to continue",
              state: .current
            )
            Divider().overlay(FlareColors.borderSubtle)
            backupProgressRow(
              title: "Unlock venues",
              subtitle: "Jupiter, Decibel & Hyperliquid addresses",
              state: .pending
            )
          }
          .padding(.horizontal, 16)
          .background(
            FlareColors.surface,
            in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
          )
          .overlay(
            RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
              .stroke(FlareColors.borderSubtle, lineWidth: 1)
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
        FlareButton(text: "Resume backup", action: onResumeBackup, enabled: !working)
        FlareButton(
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
    .background(FlareColors.canvas.ignoresSafeArea())
    .alert("Discard unverified wallet?", isPresented: $confirmStartOver) {
      Button("Cancel", role: .cancel) {}
      Button("Start over", role: .destructive) { onStartOver() }
    } message: {
      Text(
        "This recovery phrase has never been verified or funded. Starting over lets you create a new wallet or import an existing one."
      )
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
            .foregroundStyle(FlareColors.positive)
        case .current:
          Circle()
            .stroke(FlareColors.warning, lineWidth: 2)
            .frame(width: 16, height: 16)
            .overlay(Circle().fill(FlareColors.warning).frame(width: 6, height: 6))
        case .pending:
          Circle()
            .stroke(FlareColors.borderStrong, lineWidth: 1.5)
            .frame(width: 16, height: 16)
        }
      }
      .frame(width: 22, height: 22)

      VStack(alignment: .leading, spacing: 2) {
        Text(title)
          .font(FlareTypography.labelLarge)
          .foregroundStyle(state == .pending ? FlareColors.textSecondary : FlareColors.textPrimary)
        Text(subtitle)
          .font(FlareTypography.bodySmall)
          .foregroundStyle(state == .current ? FlareColors.warning : FlareColors.textTertiary)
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
  let sessionHost: IosFlareSessionHost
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
      FlareSegmentedControl(
        options: [ImportMode.recoveryPhrase, ImportMode.singleVenue],
        selected: importMode,
        label: { $0 == .recoveryPhrase ? "Recovery phrase" : "Venue key" },
        onSelect: { next in
          withAnimation(FlareMotion.enter(0.18)) {
            importMode = next
          }
        }
      )

      if importMode == .singleVenue {
        HStack(spacing: 8) {
          ForEach(availableVenues, id: \.id) { descriptor in
            let selected = descriptor.id == selectedVenueId
            Button {
              FlareHaptics.selection()
              selectedVenueId = descriptor.id
            } label: {
              HStack(spacing: 6) {
                Circle()
                  .fill(venueAccentDot(descriptor.id))
                  .frame(width: 6, height: 6)
                Text(descriptor.displayName)
                  .font(FlareTypography.labelMedium)
                  .foregroundStyle(selected ? FlareColors.textPrimary : FlareColors.textSecondary)
              }
              .padding(.horizontal, 12)
              .padding(.vertical, 7)
              .background(
                selected ? FlareColors.elevated : FlareColors.surface,
                in: Capsule()
              )
              .overlay(
                Capsule()
                  .stroke(
                    selected ? FlareColors.positive.opacity(0.7) : FlareColors.borderSubtle,
                    lineWidth: 1
                  )
              )
            }
            .buttonStyle(.flarePress)
          }
        }

        Text("A private key unlocks only the selected venue. Use a recovery phrase for all venues.")
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textTertiary)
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

  private var orderedCards: [VenuePortfolioCard] {
    orderedPortfolioVenueCards(state.venueCards)
  }

  private var nextSetupVenue: VenuePortfolioCard? {
    orderedCards.first { $0.setupStatus == .needsSetup }
  }

  var body: some View {
    VStack(spacing: 0) {
      HStack {
        FlareMarkView(barColor: { _ in FlareColors.positive })
          .frame(width: 24, height: 24)
        Spacer()
        Button(action: onDone) {
          Image(systemName: "xmark")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(FlareColors.textSecondary)
            .frame(width: 32, height: 32)
            .background(FlareColors.elevated, in: Circle())
        }
        .buttonStyle(.flarePress)
        .accessibilityLabel("Done")
      }
      .frame(height: 56)
      .padding(.horizontal, 24)

      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: 0) {
          HStack(spacing: 6) {
            Image(systemName: "checkmark.circle.fill")
              .font(.system(size: 13, weight: .semibold))
              .foregroundStyle(FlareColors.positive)
            Text(imported ? "WALLET IMPORTED" : "WALLET BACKED UP")
              .font(FlareTypography.labelSmall)
              .tracking(0.8)
              .foregroundStyle(FlareColors.positive)
          }
          .padding(.horizontal, 10)
          .padding(.vertical, 5)
          .background(FlareColors.positive.opacity(0.12), in: Capsule())
          .padding(.top, 8)

          Text("Your wallet is ready.")
            .font(FlareTypography.headlineLarge)
            .foregroundStyle(FlareColors.textPrimary)
            .padding(.top, 12)

          Text(
            "One recovery phrase now powers your addresses across Flare. Here’s where each venue stands:"
          )
          .font(FlareTypography.bodyMedium)
          .foregroundStyle(FlareColors.textSecondary)
          .padding(.top, 8)

          VStack(spacing: 0) {
            ForEach(Array(orderedCards.enumerated()), id: \.element.venueId) { index, card in
              if index > 0 {
                Divider().overlay(FlareColors.borderSubtle)
              }
              readinessRow(card)
            }
          }
          .padding(.horizontal, 16)
          .background(
            FlareColors.surface,
            in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
          )
          .overlay(
            RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
              .stroke(FlareColors.borderSubtle, lineWidth: 1)
          )
          .padding(.top, 22)

          if state.hasMissingSiblingVenues {
            VStack(alignment: .leading, spacing: 10) {
              ActionNoticeView(
                message: state.actionError
                  ?? "One or more venues didn’t finish deriving from your recovery phrase.",
                tone: .alert
              )
              FlareButton(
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
          FlareButton(
            text: venue.tradingAccountOpened
              ? "Finish \(venue.displayName) setup"
              : "Set up \(venue.displayName) now",
            action: { onSetupVenue(venue.venueId, venue.activeProfileId) }
          )
          FlareButton(
            text: "Go to Portfolio",
            action: onDone,
            style: .outline
          )
        } else {
          FlareButton(text: "Go to Portfolio", action: onDone)
        }
      }
      .padding(.horizontal, 24)
      .padding(.top, 8)
      .padding(.bottom, 16)
    }
    .background(FlareColors.canvas.ignoresSafeArea())
  }

  private func readinessRow(_ card: VenuePortfolioCard) -> some View {
    let badgeText: String
    let badgeColor: Color
    let badgeBg: Color
    let detail: String

    switch card.setupStatus {
    case .ready:
      badgeText = "Ready"
      badgeColor = FlareColors.positive
      badgeBg = FlareColors.positive.opacity(0.14)
      detail = "Fund your wallet and trade immediately."
    case .needsSetup:
      badgeText = card.tradingAccountOpened ? "1 step left" : "Setup needed"
      badgeColor = FlareColors.warning
      badgeBg = FlareColors.warning.opacity(0.14)
      detail =
        card.tradingAccountOpened
        ? "Trading account open · Enable trading on this phone."
        : "Free 1-step setup · Network fees covered by Flare."
    case .awaitingFunds:
      if card.readyToEnableTrading {
        badgeText = "Enable trading"
        badgeColor = FlareColors.positive
        badgeBg = FlareColors.positive.opacity(0.14)
        detail = "Deposit detected · Ready to enable trading."
      } else {
        badgeText = "Needs deposit"
        badgeColor = FlareColors.textSecondary
        badgeBg = FlareColors.elevated
        detail = "Deposit USDC on HyperCore first, then enable trading."
      }
    case .notConfigured:
      badgeText = "Not synced"
      badgeColor = FlareColors.warning
      badgeBg = FlareColors.warning.opacity(0.14)
      detail = "Tap Retry syncing venues below to derive this address."
    }

    return VStack(alignment: .leading, spacing: 6) {
      HStack(spacing: 8) {
        if card.setupStatus == .ready {
          Image(systemName: "checkmark.circle.fill")
            .font(.system(size: 16))
            .foregroundStyle(FlareColors.positive)
        } else {
          Circle()
            .fill(card.setupStatus == .notConfigured ? FlareColors.warning : badgeColor)
            .frame(width: 8, height: 8)
            .padding(.horizontal, 4)
        }
        Text(card.displayName)
          .font(FlareTypography.titleMedium)
          .foregroundStyle(FlareColors.textPrimary)
        Text(card.descriptor.chainSubtitle)
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.textTertiary)
        Spacer()
        Text(badgeText)
          .font(FlareTypography.labelSmall)
          .foregroundStyle(badgeColor)
          .padding(.horizontal, 8)
          .padding(.vertical, 4)
          .background(badgeBg, in: Capsule())
      }

      Text(detail)
        .font(FlareTypography.bodySmall)
        .foregroundStyle(FlareColors.textSecondary)
        .padding(.leading, 24)

      if let address = card.ownerAddress {
        Text(AddressFormatKt.shortAddress(address: address))
          .font(FlareTypography.labelSmall)
          .monospacedDigit()
          .foregroundStyle(FlareColors.textTertiary)
          .padding(.leading, 24)
      }
    }
    .padding(.vertical, 14)
  }
}
