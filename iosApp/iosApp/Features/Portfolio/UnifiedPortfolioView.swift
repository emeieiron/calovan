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
  let sessionHost: IosFlareSessionHost
  @Binding var isInlineSetupActive: Bool
  let onOpenVenuePortfolio: (_ venueId: String, _ openDeposit: Bool) -> Void
  let onOpenVenueAccount: (_ venueId: String, _ receive: Bool) -> Void
  let onOpenVenueSetup: (_ venueId: String) -> Void
  var onOpenWalletSetup: (() -> Void)? = nil
  let onOpenPosition: (_ venueId: String, _ marketId: String) -> Void
  let onOpenTrade: (_ canonicalId: String?, _ venueId: String, _ marketId: String) -> Void

  @State private var inlineFlow: PortfolioInlineFlow = .none
  @State private var state = UnifiedPortfolioUiState(
    loading: true,
    walletStage: .noWallet,
    anyConfiguredVenue: false,
    pendingBackupVenueId: nil,
    pendingBackupProfileId: nil,
    readyVenueCount: 0,
    totalVenueCount: 0,
    hasMissingSiblingVenues: false,
    workingAction: false,
    actionError: nil,
    totalEquityUsd: nil,
    totalUnrealizedPnlUsd: 0,
    totalAvailableToTradeUsd: 0,
    venueCards: [],
    positions: [],
    spotBalances: []
  )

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
            withAnimation(FlareMotion.enter(0.22)) {
              inlineFlow = .venueReadiness(imported: false)
            }
          },
          onBack: {
            withAnimation(FlareMotion.enter(0.22)) { inlineFlow = .none }
          },
          onClose: {
            withAnimation(FlareMotion.enter(0.22)) { inlineFlow = .none }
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
            withAnimation(FlareMotion.enter(0.22)) {
              inlineFlow = .venueReadiness(imported: false)
            }
          },
          onBack: {
            withAnimation(FlareMotion.enter(0.22)) { inlineFlow = .none }
          },
          onClose: {
            withAnimation(FlareMotion.enter(0.22)) { inlineFlow = .none }
          }
        )
        .id("portfolio-inline-resume-\(venueId)-\(profileId)")

      case .importWallet:
        PortfolioInlineImportView(
          sessionHost: sessionHost,
          onUniversalImported: {
            sessionHost.unifiedPortfolioViewModel.refresh()
            withAnimation(FlareMotion.enter(0.22)) {
              inlineFlow = .venueReadiness(imported: true)
            }
          },
          onSingleVenueImported: {
            sessionHost.unifiedPortfolioViewModel.refresh()
            withAnimation(FlareMotion.enter(0.22)) { inlineFlow = .none }
          },
          onCancel: {
            withAnimation(FlareMotion.enter(0.22)) { inlineFlow = .none }
          }
        )

      case .venueReadiness(let imported):
        PortfolioVenueReadinessView(
          state: state,
          imported: imported,
          onSetupVenue: { venueId, profileId in
            withAnimation(FlareMotion.enter(0.22)) {
              inlineFlow = .venueActivation(venueId: venueId, profileId: profileId)
            }
          },
          onRetryMissingVenues: {
            sessionHost.unifiedPortfolioViewModel.retryMissingVenues()
          },
          onDone: {
            withAnimation(FlareMotion.enter(0.22)) { inlineFlow = .none }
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
            withAnimation(FlareMotion.enter(0.22)) { inlineFlow = .none }
          },
          onBack: {
            withAnimation(FlareMotion.enter(0.22)) { inlineFlow = .none }
          },
          onClose: {
            withAnimation(FlareMotion.enter(0.22)) { inlineFlow = .none }
          }
        )
        .id("portfolio-inline-activate-\(venueId)-\(profileId ?? "new")")

      case .none:
        switch state.walletStage {
        case .noWallet:
          PortfolioNoWalletView(
            venueCards: state.venueCards,
            onCreateWallet: {
              withAnimation(FlareMotion.enter(0.22)) { inlineFlow = .createWallet }
            },
            onImportWallet: {
              withAnimation(FlareMotion.enter(0.22)) { inlineFlow = .importWallet }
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
                withAnimation(FlareMotion.enter(0.22)) {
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
    .animation(FlareMotion.enter(0.22), value: inlineFlow)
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
    .background(FlareColors.canvas.ignoresSafeArea())
  }

  private var headerSection: some View {
    VStack(alignment: .leading, spacing: 6) {
      Text("Portfolio")
        .font(FlareTypography.labelLarge)
        .foregroundStyle(FlareColors.textSecondary)

      if let total = state.totalEquityUsd?.doubleValue {
        Text(MarketsRepositoryKt.formatBalance(value: total))
          .font(FlareTypography.displaySmall)
          .monospacedDigit()
          .contentTransition(.numericText())
          .foregroundStyle(FlareColors.textPrimary)
      } else if state.loading {
        RoundedRectangle(cornerRadius: 8)
          .fill(FlareColors.surface)
          .frame(width: 180, height: 38)
      } else {
        Text("$0.00")
          .font(FlareTypography.displaySmall)
          .monospacedDigit()
          .foregroundStyle(FlareColors.textPrimary)
      }

      HStack(spacing: 14) {
        let pnl = state.totalUnrealizedPnlUsd
        if abs(pnl) >= 0.005 {
          HStack(spacing: 4) {
            Text("Open P&L")
              .foregroundStyle(FlareColors.textSecondary)
            Text(MarketsRepositoryKt.formatSignedBalance(value: pnl))
              .monospacedDigit()
              .foregroundStyle(pnl >= 0 ? FlareColors.positive : FlareColors.negative)
          }
          .font(FlareTypography.bodySmall)
        }
        if state.totalAvailableToTradeUsd > 0 {
          HStack(spacing: 4) {
            Text("Available")
              .foregroundStyle(FlareColors.textSecondary)
            Text(MarketsRepositoryKt.formatBalance(value: state.totalAvailableToTradeUsd))
              .monospacedDigit()
              .foregroundStyle(FlareColors.textPrimary)
          }
          .font(FlareTypography.bodySmall)
        }
      }
    }
  }

  private var missingVenuesBanner: some View {
    VStack(alignment: .leading, spacing: 10) {
      Text("Finish syncing venues")
        .font(FlareTypography.titleMedium)
        .foregroundStyle(FlareColors.textPrimary)
      Text(
        state.actionError
          ?? "Some venues haven’t derived addresses from your recovery phrase yet."
      )
      .font(FlareTypography.bodySmall)
      .foregroundStyle(FlareColors.textSecondary)

      FlareButton(
        text: "Sync remaining venues",
        action: { sessionHost.unifiedPortfolioViewModel.retryMissingVenues() },
        style: .outline,
        working: state.workingAction
      )
    }
    .padding(16)
    .background(
      FlareColors.surface, in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
    )
    .overlay(
      RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
        .stroke(FlareColors.warning.opacity(0.4), lineWidth: 1)
    )
  }

  private var venuesSection: some View {
    VStack(alignment: .leading, spacing: 10) {
      HStack {
        Text("Venues")
          .font(FlareTypography.labelLarge)
          .foregroundStyle(FlareColors.textSecondary)
        Spacer()
        if state.totalVenueCount > 0 && state.readyVenueCount < state.totalVenueCount {
          Text("\(state.readyVenueCount) of \(state.totalVenueCount) ready")
            .font(FlareTypography.labelSmall)
            .foregroundStyle(FlareColors.textSecondary)
            .padding(.horizontal, 8)
            .padding(.vertical, 3)
            .background(FlareColors.elevated, in: Capsule())
        }
      }

      VStack(spacing: 10) {
        ForEach(orderedPortfolioVenueCards(state.venueCards), id: \.venueId) { card in
          venueCardView(card)
        }
      }
    }
  }

  private func venueCardView(_ card: VenuePortfolioCard) -> some View {
    let dotColor: Color = {
      if card.readyToEnableTrading { return FlareColors.positive }
      switch card.setupStatus {
      case .ready: return FlareColors.positive
      case .awaitingFunds, .needsSetup: return FlareColors.warning
      case .notConfigured: return FlareColors.textTertiary
      }
    }()

    let needsInlineActivation =
      card.setupStatus == .needsSetup || card.readyToEnableTrading

    return VStack(alignment: .leading, spacing: 12) {
      Button {
        if needsInlineActivation {
          withAnimation(FlareMotion.enter(0.22)) {
            inlineFlow = .venueActivation(
              venueId: card.venueId,
              profileId: card.activeProfileId
            )
          }
        } else if card.hasWallet {
          onOpenVenuePortfolio(card.venueId, false)
        } else {
          onOpenVenueSetup(card.venueId)
        }
      } label: {
        HStack(alignment: .center, spacing: 12) {
          VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 6) {
              Circle()
                .fill(dotColor)
                .frame(width: 7, height: 7)
              Text(card.displayName)
                .font(FlareTypography.titleMedium)
                .foregroundStyle(FlareColors.textPrimary)
              Text(card.descriptor.chainSubtitle)
                .font(FlareTypography.labelSmall)
                .foregroundStyle(FlareColors.textTertiary)
            }
            if let address = card.ownerAddress {
              let subtitle =
                card.setupStatus == .ready
                ? AddressFormatKt.shortAddress(address: address)
                : "\(AddressFormatKt.shortAddress(address: address)) · \(card.statusSummary)"
              Text(subtitle)
                .font(FlareTypography.bodySmall)
                .foregroundStyle(
                  card.setupStatus == .ready ? FlareColors.textSecondary : dotColor
                )
                .lineLimit(2)
            } else {
              Text(card.statusSummary.isEmpty ? "Not configured" : card.statusSummary)
                .font(FlareTypography.bodySmall)
                .foregroundStyle(FlareColors.textSecondary)
            }
          }

          Spacer()

          VStack(alignment: .trailing, spacing: 2) {
            if let eq = card.equityUsd?.doubleValue {
              Text(MarketsRepositoryKt.formatBalance(value: eq))
                .font(FlareTypography.titleMedium)
                .monospacedDigit()
                .foregroundStyle(FlareColors.textPrimary)
            } else if card.hasWallet && card.setupStatus == .ready {
              Text("—")
                .font(FlareTypography.titleMedium)
                .foregroundStyle(FlareColors.textSecondary)
            }
            if card.openPositionCount > 0 {
              Text("\(card.openPositionCount) open")
                .font(FlareTypography.labelSmall)
                .foregroundStyle(FlareColors.positive)
            }
          }

          Image(systemName: "chevron.right")
            .font(.system(size: 12, weight: .semibold))
            .foregroundStyle(FlareColors.textTertiary)
        }
        .contentShape(Rectangle())
      }
      .buttonStyle(.flarePress)

      let showReceiveOnly =
        card.actionHint == nil && card.hasWallet && (card.equityUsd?.doubleValue ?? 0) <= 0
      if let hint = card.actionHint {
        HStack(spacing: 8) {
          Button {
            if needsInlineActivation {
              withAnimation(FlareMotion.enter(0.22)) {
                inlineFlow = .venueActivation(
                  venueId: card.venueId,
                  profileId: card.activeProfileId
                )
              }
            } else if !card.hasWallet {
              onOpenVenueSetup(card.venueId)
            } else if card.descriptor.capabilities.inAppDeposit && card.setupStatus == .ready {
              onOpenVenuePortfolio(card.venueId, true)
            } else if card.setupStatus == .awaitingFunds {
              onOpenVenueAccount(card.venueId, true)
            } else {
              onOpenVenueAccount(card.venueId, false)
            }
          } label: {
            Text(hint)
              .font(FlareTypography.labelMedium)
              .foregroundStyle(FlareColors.positive)
              .padding(.horizontal, 12)
              .padding(.vertical, 7)
              .background(FlareColors.positive.opacity(0.12), in: Capsule())
          }
          .buttonStyle(.flarePress)

          if card.hasWallet && card.setupStatus != .awaitingFunds {
            Button {
              onOpenVenueAccount(card.venueId, true)
            } label: {
              Text("Receive")
                .font(FlareTypography.labelMedium)
                .foregroundStyle(FlareColors.textSecondary)
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(FlareColors.elevated, in: Capsule())
            }
            .buttonStyle(.flarePress)
          }
        }
      } else if showReceiveOnly {
        Button {
          onOpenVenueAccount(card.venueId, true)
        } label: {
          Text("Deposit")
            .font(FlareTypography.labelMedium)
            .foregroundStyle(FlareColors.positive)
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .background(FlareColors.positive.opacity(0.12), in: Capsule())
        }
        .buttonStyle(.flarePress)
      }
    }
    .padding(14)
    .background(
      FlareColors.surface, in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
    )
    .overlay(
      RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
        .stroke(FlareColors.borderSubtle, lineWidth: 1)
    )
  }

  private var positionsSection: some View {
    VStack(alignment: .leading, spacing: 10) {
      Text("Open positions")
        .font(FlareTypography.labelLarge)
        .foregroundStyle(FlareColors.textSecondary)

      VStack(spacing: 8) {
        ForEach(state.positions, id: \.stableKey) { item in
          Button {
            onOpenPosition(item.venueId, item.position.marketId)
          } label: {
            HStack(spacing: 12) {
              VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                  Text(item.symbol)
                    .font(FlareTypography.titleMedium)
                    .foregroundStyle(FlareColors.textPrimary)
                  Text(
                    item.position.isLong
                      ? "Long \(item.position.leverage)×" : "Short \(item.position.leverage)×"
                  )
                  .font(FlareTypography.labelSmall)
                  .foregroundStyle(
                    item.position.isLong ? FlareColors.positive : FlareColors.negative
                  )
                  .padding(.horizontal, 6)
                  .padding(.vertical, 2)
                  .background(
                    (item.position.isLong ? FlareColors.positive : FlareColors.negative).opacity(
                      0.14),
                    in: Capsule()
                  )
                }
                Text(
                  "\(item.venueDisplayName) · Size \(item.position.absoluteSize) · Entry \(MarketsRepositoryKt.formatPrice(value: item.position.entryPrice))"
                )
                .font(FlareTypography.bodySmall)
                .foregroundStyle(FlareColors.textSecondary)
                .lineLimit(1)
              }

              Spacer()

              VStack(alignment: .trailing, spacing: 2) {
                Text(MarketsRepositoryKt.formatSignedBalance(value: item.unrealizedPnlUsd))
                  .font(FlareTypography.titleMedium)
                  .monospacedDigit()
                  .foregroundStyle(
                    item.unrealizedPnlUsd >= 0 ? FlareColors.positive : FlareColors.negative
                  )
                Text(MarketsRepositoryKt.formatPrice(value: item.markPrice))
                  .font(FlareTypography.bodySmall)
                  .monospacedDigit()
                  .foregroundStyle(FlareColors.textSecondary)
              }
            }
            .padding(14)
            .background(
              FlareColors.surface,
              in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
            )
            .overlay(
              RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
                .stroke(FlareColors.borderSubtle, lineWidth: 1)
            )
          }
          .buttonStyle(.flarePress)
        }
      }
    }
  }

  private var spotBalancesSection: some View {
    VStack(alignment: .leading, spacing: 10) {
      Text("Spot balances")
        .font(FlareTypography.labelLarge)
        .foregroundStyle(FlareColors.textSecondary)

      VStack(spacing: 8) {
        ForEach(state.spotBalances, id: \.stableKey) { item in
          HStack {
            VStack(alignment: .leading, spacing: 2) {
              HStack(spacing: 6) {
                Text(item.balance.symbol.isEmpty ? item.balance.assetId : item.balance.symbol)
                  .font(FlareTypography.titleMedium)
                  .foregroundStyle(FlareColors.textPrimary)
                Text(item.venueDisplayName)
                  .font(FlareTypography.labelSmall)
                  .foregroundStyle(FlareColors.textSecondary)
                  .padding(.horizontal, 6)
                  .padding(.vertical, 2)
                  .background(FlareColors.elevated, in: Capsule())
              }
              Text(MarketsRepositoryKt.formatQuantity(value: item.balance.amount, decimals: 4))
                .font(FlareTypography.bodySmall)
                .monospacedDigit()
                .foregroundStyle(FlareColors.textSecondary)
            }
            Spacer()
            Text(MarketsRepositoryKt.formatBalance(value: item.balance.valueUsd))
              .font(FlareTypography.titleMedium)
              .monospacedDigit()
              .foregroundStyle(FlareColors.textPrimary)
          }
          .padding(14)
          .background(
            FlareColors.surface,
            in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
          )
          .overlay(
            RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
              .stroke(FlareColors.borderSubtle, lineWidth: 1)
          )
        }
      }
    }
  }
}
