import SharedLogic
import SwiftUI

/// Multi-venue Portfolio root tab implementing a single-screen inline wallet & venue setup flow:
/// - No wallet: clean Create / Import zero-state (zero fake `$0.00`, zero duplicate setup cards).
/// - Backup pending: durable resumable backup state (`Resume backup` / `Start over`).
/// - Inline steps: phrase reveal, 3-word verification, universal or venue-key import, post-wallet
///   venue readiness reveal, and inline Decibel/venue activation all happen in-place.
/// - Wallet ready: truthful combined equity, per-venue readiness & actions, open positions, and
///   spot holdings.
struct UnifiedPortfolioView: View {
  let sessionHost: IosCalovanSessionHost
  @Binding var isInlineSetupActive: Bool
  let onOpenVenueFunding: (_ venueId: String) -> Void
  let onOpenVenueReceive: (_ venueId: String) -> Void
  let onOpenVenueSetup: (_ venueId: String) -> Void
  var onOpenWalletSetup: (() -> Void)? = nil
  let onOpenPosition: (_ venueId: String, _ marketId: String) -> Void
  let onOpenTrade: (_ canonicalId: String?, _ venueId: String, _ marketId: String) -> Void

  @State private var inlineFlow: PortfolioInlineFlow = .none
  @State private var state = UnifiedPortfolioUiState.companion.Empty

  private var universalHostVenueId: String {
    sessionHost.venueDescriptors.first(where: {
      $0.id.caseInsensitiveCompare("jupiter") == .orderedSame
    })?.id ?? sessionHost.defaultVenueId.value
  }

  var body: some View {
    Group {
      switch inlineFlow {
      case .createWallet:
        OnboardingRouteView(
          runtime: sessionHost.runtimeFor(venueId: universalHostVenueId),
          initialMode: OnboardingContractKt.WALLET_ONLY_CREATE,
          onCompleted: {
            sessionHost.unifiedPortfolioViewModel.refresh()
            withAnimation(CalovanMotion.enter(0.22)) {
              inlineFlow = .venueReadiness(imported: false)
            }
          },
          onBack: {
            withAnimation(CalovanMotion.enter(0.22)) { inlineFlow = .none }
          },
          onClose: {
            withAnimation(CalovanMotion.enter(0.22)) { inlineFlow = .none }
          }
        )
        .id("portfolio-inline-create")

      case .resumeBackup(let venueId, let profileId):
        OnboardingRouteView(
          runtime: sessionHost.runtimeFor(venueId: venueId),
          initialMode: OnboardingContractKt.WALLET_ONLY_RESUME,
          profileId: profileId,
          onCompleted: {
            sessionHost.unifiedPortfolioViewModel.refresh()
            withAnimation(CalovanMotion.enter(0.22)) {
              inlineFlow = .venueReadiness(imported: false)
            }
          },
          onBack: {
            withAnimation(CalovanMotion.enter(0.22)) { inlineFlow = .none }
          },
          onClose: {
            withAnimation(CalovanMotion.enter(0.22)) { inlineFlow = .none }
          }
        )
        .id("portfolio-inline-resume-\(venueId)-\(profileId)")

      case .importWallet:
        PortfolioInlineImportView(
          sessionHost: sessionHost,
          onUniversalImported: {
            sessionHost.unifiedPortfolioViewModel.refresh()
            withAnimation(CalovanMotion.enter(0.22)) {
              inlineFlow = .venueReadiness(imported: true)
            }
          },
          onSingleVenueImported: {
            sessionHost.unifiedPortfolioViewModel.refresh()
            withAnimation(CalovanMotion.enter(0.22)) { inlineFlow = .none }
          },
          onCancel: {
            withAnimation(CalovanMotion.enter(0.22)) { inlineFlow = .none }
          }
        )

      case .venueReadiness(let imported):
        PortfolioVenueReadinessView(
          state: state,
          imported: imported,
          onSetupVenue: { venueId, profileId in
            withAnimation(CalovanMotion.enter(0.22)) {
              inlineFlow = .venueActivation(venueId: venueId, profileId: profileId)
            }
          },
          onRetryMissingVenues: {
            sessionHost.unifiedPortfolioViewModel.retryMissingVenues()
          },
          onDone: {
            withAnimation(CalovanMotion.enter(0.22)) { inlineFlow = .none }
          }
        )

      case .venueActivation(let venueId, let profileId):
        OnboardingRouteView(
          runtime: sessionHost.runtimeFor(venueId: venueId),
          initialMode: profileId != nil
            ? OnboardingContractKt.CONTINUE : OnboardingContractKt.SETUP,
          profileId: profileId,
          onCompleted: {
            sessionHost.unifiedPortfolioViewModel.refresh()
            withAnimation(CalovanMotion.enter(0.22)) { inlineFlow = .none }
          },
          onBack: {
            withAnimation(CalovanMotion.enter(0.22)) { inlineFlow = .none }
          },
          onClose: {
            withAnimation(CalovanMotion.enter(0.22)) { inlineFlow = .none }
          }
        )
        .id("portfolio-inline-activate-\(venueId)-\(profileId ?? "new")")

      case .none:
        switch state.walletStage {
        case .noWallet:
          PortfolioNoWalletView(
            venueCards: state.venueCards,
            onCreateWallet: {
              withAnimation(CalovanMotion.enter(0.22)) { inlineFlow = .createWallet }
            },
            onImportWallet: {
              withAnimation(CalovanMotion.enter(0.22)) { inlineFlow = .importWallet }
            }
          )

        case .backupPending:
          PortfolioBackupPendingView(
            working: state.workingAction,
            error: state.actionError,
            onResumeBackup: {
              if let venueId = state.pendingBackupVenueId,
                let profileId = state.pendingBackupProfileId
              {
                withAnimation(CalovanMotion.enter(0.22)) {
                  inlineFlow = .resumeBackup(venueId: venueId, profileId: profileId)
                }
              }
            },
            onStartOver: {
              sessionHost.unifiedPortfolioViewModel.discardPendingBackup()
            }
          )

        case .ready:
          livePortfolioView
        }
      }
    }
    .animation(CalovanMotion.enter(0.22), value: inlineFlow)
    .onChange(of: inlineFlow, initial: true) { _, next in
      isInlineSetupActive = (next != .none)
    }
    .onDisappear {
      if isInlineSetupActive {
        isInlineSetupActive = false
      }
    }
    .task {
      let vm = sessionHost.unifiedPortfolioViewModel
      state = vm.uiState.value
      vm.refresh()
      await collectStateFlow(vm.uiState) { next in
        state = next
      }
    }
  }

  private var livePortfolioView: some View {
    ScrollView(showsIndicators: false) {
      VStack(alignment: .leading, spacing: 20) {
        headerSection

        if state.hasMissingSiblingVenues {
          missingVenuesBanner
        }

        venuesSection

        if !state.positions.isEmpty {
          positionsSection
        }

        if !state.spotBalances.isEmpty {
          spotBalancesSection
        }
      }
      .padding(.horizontal, 24)
      .padding(.top, 16)
      .padding(.bottom, 32)
    }
    .refreshable {
      sessionHost.unifiedPortfolioViewModel.refresh()
    }
    .background(CalovanColors.canvas.ignoresSafeArea())
  }

  private var headerSection: some View {
    VStack(alignment: .leading, spacing: 6) {
      Text("Portfolio")
        .font(CalovanTypography.labelLarge)
        .foregroundStyle(CalovanColors.textSecondary)

      if let total = state.totalEquityUsd?.doubleValue {
        Text(MarketsRepositoryKt.formatBalance(value: total))
          .font(CalovanTypography.displaySmall)
          .monospacedDigit()
          .contentTransition(.numericText())
          .foregroundStyle(CalovanColors.textPrimary)
      } else if state.loading {
        RoundedRectangle(cornerRadius: CalovanRadius.xs)
          .fill(CalovanColors.surface)
          .frame(width: 180, height: 38)
      } else {
        Text("$0.00")
          .font(CalovanTypography.displaySmall)
          .monospacedDigit()
          .foregroundStyle(CalovanColors.textPrimary)
      }

      HStack(spacing: 14) {
        let pnl = state.totalUnrealizedPnlUsd
        if abs(pnl) >= 0.005 {
          HStack(spacing: 4) {
            Text("Open P&L")
              .foregroundStyle(CalovanColors.textSecondary)
            Text(MarketsRepositoryKt.formatSignedBalance(value: pnl))
              .monospacedDigit()
              .foregroundStyle(pnl >= 0 ? CalovanColors.positive : CalovanColors.negative)
          }
          .font(CalovanTypography.bodySmall)
        }
        if state.totalAvailableToTradeUsd > 0 {
          HStack(spacing: 4) {
            Text("Available")
              .foregroundStyle(CalovanColors.textSecondary)
            Text(MarketsRepositoryKt.formatBalance(value: state.totalAvailableToTradeUsd))
              .monospacedDigit()
              .foregroundStyle(CalovanColors.textPrimary)
          }
          .font(CalovanTypography.bodySmall)
        }
      }
    }
  }

  private var missingVenuesBanner: some View {
    VStack(alignment: .leading, spacing: 10) {
      Text("Finish syncing venues")
        .font(CalovanTypography.titleMedium)
        .foregroundStyle(CalovanColors.textPrimary)
      Text(
        state.actionError
          ?? "Some venues haven’t derived addresses from your recovery phrase yet."
      )
      .font(CalovanTypography.bodySmall)
      .foregroundStyle(CalovanColors.textSecondary)

      CalovanButton(
        text: "Sync remaining venues",
        action: { sessionHost.unifiedPortfolioViewModel.retryMissingVenues() },
        style: .outline,
        working: state.workingAction
      )
    }
    .padding(16)
    .background(
      CalovanColors.surface, in: RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
    )
    .overlay(
      RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
        .stroke(CalovanColors.warning.opacity(0.4), lineWidth: 1)
    )
  }

  private var venuesSection: some View {
    VStack(alignment: .leading, spacing: 10) {
      HStack {
        Text("Venues")
          .font(CalovanTypography.labelLarge)
          .foregroundStyle(CalovanColors.textSecondary)
        Spacer()
        if state.totalVenueCount > 0 && state.readyVenueCount < state.totalVenueCount {
          Text("\(state.readyVenueCount) of \(state.totalVenueCount) ready")
            .font(CalovanTypography.labelSmall)
            .foregroundStyle(CalovanColors.textSecondary)
            .padding(.horizontal, 8)
            .padding(.vertical, 3)
            .background(CalovanColors.elevated, in: Capsule())
        }
      }

      VStack(spacing: 10) {
        ForEach(state.venueCards, id: \.venueId) { card in
          venueCardView(card)
        }
      }
    }
  }

  private func openSetup(_ card: VenuePortfolioCard) {
    if card.backupPending, let profileId = card.activeProfileId {
      withAnimation(CalovanMotion.enter(0.22)) {
        inlineFlow = .resumeBackup(venueId: card.venueId, profileId: profileId)
      }
    } else {
      onOpenVenueSetup(card.venueId)
    }
  }

  private func venueCardView(_ card: VenuePortfolioCard) -> some View {
    let dotColor: Color = {
      if card.readyToEnableTrading { return CalovanColors.positive }
      switch card.setupStatus {
      case .ready: return CalovanColors.positive
      case .awaitingFunds, .needsSetup: return CalovanColors.warning
      case .notConfigured: return CalovanColors.textTertiary
      }
    }()

    let needsInlineActivation = card.continuesSetup

    return VStack(alignment: .leading, spacing: 12) {
      Button {
        if needsInlineActivation {
          withAnimation(CalovanMotion.enter(0.22)) {
            inlineFlow = .venueActivation(
              venueId: card.venueId,
              profileId: card.activeProfileId
            )
          }
        } else if card.hasWallet {
          if card.descriptor.capabilities.inAppDeposit && card.setupStatus == .ready {
            onOpenVenueFunding(card.venueId)
          } else {
            onOpenVenueReceive(card.venueId)
          }
        } else {
          openSetup(card)
        }
      } label: {
        HStack(alignment: .center, spacing: 12) {
          VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 6) {
              Circle()
                .fill(dotColor)
                .frame(width: 7, height: 7)
              Text(card.displayName)
                .font(CalovanTypography.titleMedium)
                .foregroundStyle(CalovanColors.textPrimary)
              Text(card.descriptor.chainSubtitle)
                .font(CalovanTypography.labelSmall)
                .foregroundStyle(CalovanColors.textTertiary)
            }
            if let address = card.ownerAddress {
              let subtitle =
                card.setupStatus == .ready
                ? AddressFormatKt.shortAddress(address: address)
                : "\(AddressFormatKt.shortAddress(address: address)) · \(card.statusSummary)"
              Text(subtitle)
                .font(CalovanTypography.bodySmall)
                .foregroundStyle(
                  card.setupStatus == .ready ? CalovanColors.textSecondary : dotColor
                )
                .lineLimit(2)
            } else {
              Text(card.statusSummary.isEmpty ? "Not configured" : card.statusSummary)
                .font(CalovanTypography.bodySmall)
                .foregroundStyle(CalovanColors.textSecondary)
            }
          }

          Spacer()

          VStack(alignment: .trailing, spacing: 2) {
            if let eq = card.equityUsd?.doubleValue {
              Text(MarketsRepositoryKt.formatBalance(value: eq))
                .font(CalovanTypography.titleMedium)
                .monospacedDigit()
                .foregroundStyle(CalovanColors.textPrimary)
            } else if card.hasWallet && card.setupStatus == .ready {
              Text("—")
                .font(CalovanTypography.titleMedium)
                .foregroundStyle(CalovanColors.textSecondary)
            }
            if card.openPositionCount > 0 {
              Text("\(card.openPositionCount) open")
                .font(CalovanTypography.labelSmall)
                .foregroundStyle(CalovanColors.positive)
            }
          }

          Image(systemName: "chevron.right")
            .font(.system(size: 12, weight: .semibold))
            .foregroundStyle(CalovanColors.textTertiary)
        }
        .contentShape(Rectangle())
      }
      .buttonStyle(.calovanPress)

      let showReceiveOnly =
        card.actionHint == nil && card.hasWallet && (card.equityUsd?.doubleValue ?? 0) <= 0
      if let hint = card.actionHint {
        HStack(spacing: 8) {
          Button {
            if needsInlineActivation {
              withAnimation(CalovanMotion.enter(0.22)) {
                inlineFlow = .venueActivation(
                  venueId: card.venueId,
                  profileId: card.activeProfileId
                )
              }
            } else if !card.hasWallet {
              openSetup(card)
            } else if card.descriptor.capabilities.inAppDeposit && card.setupStatus == .ready {
              onOpenVenueFunding(card.venueId)
            } else {
              onOpenVenueReceive(card.venueId)
            }
          } label: {
            Text(hint)
              .font(CalovanTypography.labelMedium)
              .foregroundStyle(CalovanColors.positive)
              .padding(.horizontal, 12)
              .padding(.vertical, 7)
              .background(CalovanColors.positive.opacity(0.12), in: Capsule())
          }
          .buttonStyle(.calovanPress)

          if card.hasWallet && card.setupStatus != .awaitingFunds {
            Button {
              onOpenVenueReceive(card.venueId)
            } label: {
              Text("Receive")
                .font(CalovanTypography.labelMedium)
                .foregroundStyle(CalovanColors.textSecondary)
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(CalovanColors.elevated, in: Capsule())
            }
            .buttonStyle(.calovanPress)
          }
        }
      } else if showReceiveOnly {
        Button {
          onOpenVenueReceive(card.venueId)
        } label: {
          Text("Deposit")
            .font(CalovanTypography.labelMedium)
            .foregroundStyle(CalovanColors.positive)
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .background(CalovanColors.positive.opacity(0.12), in: Capsule())
        }
        .buttonStyle(.calovanPress)
      }
    }
    .padding(14)
    .background(
      CalovanColors.surface, in: RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
    )
    .overlay(
      RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
        .stroke(CalovanColors.borderSubtle, lineWidth: 1)
    )
  }

  private var positionsSection: some View {
    VStack(alignment: .leading, spacing: 10) {
      Text("Open positions")
        .font(CalovanTypography.labelLarge)
        .foregroundStyle(CalovanColors.textSecondary)

      VStack(spacing: 8) {
        ForEach(state.positions, id: \.stableKey) { item in
          Button {
            onOpenPosition(item.venueId, item.position.marketId)
          } label: {
            HStack(spacing: 12) {
              VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                  Text(item.symbol)
                    .font(CalovanTypography.titleMedium)
                    .foregroundStyle(CalovanColors.textPrimary)
                  Text(
                    item.position.isLong
                      ? "Long \(item.position.leverage)×" : "Short \(item.position.leverage)×"
                  )
                  .font(CalovanTypography.labelSmall)
                  .foregroundStyle(
                    item.position.isLong ? CalovanColors.positive : CalovanColors.negative
                  )
                  .padding(.horizontal, 6)
                  .padding(.vertical, 2)
                  .background(
                    (item.position.isLong ? CalovanColors.positive : CalovanColors.negative).opacity(
                      0.14),
                    in: Capsule()
                  )
                }
                Text(
                  "\(item.venueDisplayName) · Size \(item.position.absoluteSize) · Entry \(MarketsRepositoryKt.formatPrice(value: item.position.entryPrice))"
                )
                .font(CalovanTypography.bodySmall)
                .foregroundStyle(CalovanColors.textSecondary)
                .lineLimit(1)
              }

              Spacer()

              VStack(alignment: .trailing, spacing: 2) {
                Text(MarketsRepositoryKt.formatSignedBalance(value: item.unrealizedPnlUsd))
                  .font(CalovanTypography.titleMedium)
                  .monospacedDigit()
                  .foregroundStyle(
                    item.unrealizedPnlUsd >= 0 ? CalovanColors.positive : CalovanColors.negative
                  )
                Text(MarketsRepositoryKt.formatPrice(value: item.markPrice))
                  .font(CalovanTypography.bodySmall)
                  .monospacedDigit()
                  .foregroundStyle(CalovanColors.textSecondary)
              }
            }
            .padding(14)
            .background(
              CalovanColors.surface,
              in: RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
            )
            .overlay(
              RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
                .stroke(CalovanColors.borderSubtle, lineWidth: 1)
            )
          }
          .buttonStyle(.calovanPress)
        }
      }
    }
  }

  private var spotBalancesSection: some View {
    VStack(alignment: .leading, spacing: 10) {
      Text("Spot balances")
        .font(CalovanTypography.labelLarge)
        .foregroundStyle(CalovanColors.textSecondary)

      VStack(spacing: 8) {
        ForEach(state.spotBalances, id: \.stableKey) { item in
          HStack {
            VStack(alignment: .leading, spacing: 2) {
              HStack(spacing: 6) {
                Text(item.balance.symbol.isEmpty ? item.balance.assetId : item.balance.symbol)
                  .font(CalovanTypography.titleMedium)
                  .foregroundStyle(CalovanColors.textPrimary)
                Text(item.venueDisplayName)
                  .font(CalovanTypography.labelSmall)
                  .foregroundStyle(CalovanColors.textSecondary)
                  .padding(.horizontal, 6)
                  .padding(.vertical, 2)
                  .background(CalovanColors.elevated, in: Capsule())
              }
              Text(MarketsRepositoryKt.formatQuantity(value: item.balance.amount, decimals: 4))
                .font(CalovanTypography.bodySmall)
                .monospacedDigit()
                .foregroundStyle(CalovanColors.textSecondary)
            }
            Spacer()
            Text(MarketsRepositoryKt.formatBalance(value: item.balance.valueUsd))
              .font(CalovanTypography.titleMedium)
              .monospacedDigit()
              .foregroundStyle(CalovanColors.textPrimary)
          }
          .padding(14)
          .background(
            CalovanColors.surface,
            in: RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
          )
          .overlay(
            RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
              .stroke(CalovanColors.borderSubtle, lineWidth: 1)
          )
        }
      }
    }
  }
}
