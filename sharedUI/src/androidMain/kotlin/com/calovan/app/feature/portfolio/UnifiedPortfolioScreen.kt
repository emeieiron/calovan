package com.calovan.app.feature.portfolio

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calovan.app.data.formatBalance
import com.calovan.app.data.formatPrice
import com.calovan.app.data.formatQuantity
import com.calovan.app.data.formatSignedBalance
import com.calovan.app.design.CalovanButton
import com.calovan.app.design.CalovanButtonStyle
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanRadius
import com.calovan.app.design.InstrumentBadge
import com.calovan.app.design.SectionLabel
import com.calovan.app.design.shortAddress
import com.calovan.app.di.CalovanAppHost
import com.calovan.app.di.VenueSetupStatus
import com.calovan.app.feature.onboarding.CONTINUE
import com.calovan.app.feature.onboarding.SETUP
import com.calovan.app.feature.onboarding.WALLET_ONLY_CREATE
import com.calovan.app.feature.onboarding.WALLET_ONLY_RESUME
import com.calovan.app.venue.Venue
import kotlin.math.abs

@Composable
fun UnifiedPortfolioScreen(
  host: CalovanAppHost,
  venues: List<Venue>,
  viewModel: UnifiedPortfolioViewModel,
  onOpenVenueFunding: (venueId: String) -> Unit,
  onOpenVenueReceive: (venueId: String) -> Unit,
  onOpenVenueSetup: (venueId: String) -> Unit,
  onOpenPosition: (venueId: String, marketId: String) -> Unit,
  onOpenActivity: () -> Unit = {},
  onOpenAccount: () -> Unit = {},
  onInlineSetupActiveChange: (Boolean) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  var inlineFlow by remember { mutableStateOf<PortfolioInlineFlow>(PortfolioInlineFlow.None) }

  LaunchedEffect(inlineFlow) { onInlineSetupActiveChange(inlineFlow != PortfolioInlineFlow.None) }
  DisposableEffect(Unit) { onDispose { onInlineSetupActiveChange(false) } }

  val universalVenue =
    remember(venues) {
      venues.firstOrNull { it.descriptor.id.equals("jupiter", ignoreCase = true) } ?: venues.first()
    }

  AnimatedContent(
    targetState = inlineFlow to state.walletStage,
    modifier = modifier.fillMaxSize().background(CalovanColors.Canvas),
    transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
    label = "Portfolio inline wallet flow",
    // A running flow keeps its screen when the wallet stage changes, so it isn't started again.
    contentKey = { (flow, stage) -> if (flow == PortfolioInlineFlow.None) stage else flow },
  ) { (flow, stage) ->
    when (flow) {
      PortfolioInlineFlow.CreateWallet ->
        InlineVenueOnboardingHost(
          flowKey = "portfolio-inline-create",
          host = host,
          venue = universalVenue,
          initialMode = WALLET_ONLY_CREATE,
          onCompleted = {
            viewModel.refresh()
            inlineFlow = PortfolioInlineFlow.VenueReadiness(imported = false)
          },
          onBack = { inlineFlow = PortfolioInlineFlow.None },
          onClose = { inlineFlow = PortfolioInlineFlow.None },
        )

      is PortfolioInlineFlow.ResumeBackup -> {
        val venue =
          venues.firstOrNull { it.descriptor.id.equals(flow.venueId, ignoreCase = true) }
            ?: universalVenue
        InlineVenueOnboardingHost(
          flowKey = "portfolio-inline-resume-${flow.venueId}-${flow.profileId}",
          host = host,
          venue = venue,
          initialMode = WALLET_ONLY_RESUME,
          profileId = flow.profileId,
          onCompleted = {
            viewModel.refresh()
            inlineFlow = PortfolioInlineFlow.VenueReadiness(imported = false)
          },
          onBack = { inlineFlow = PortfolioInlineFlow.None },
          onClose = { inlineFlow = PortfolioInlineFlow.None },
        )
      }

      PortfolioInlineFlow.ImportWallet ->
        PortfolioInlineImportContent(
          host = host,
          venues = venues,
          onUniversalImported = {
            viewModel.refresh()
            inlineFlow = PortfolioInlineFlow.VenueReadiness(imported = true)
          },
          onSingleVenueImported = {
            viewModel.refresh()
            inlineFlow = PortfolioInlineFlow.None
          },
          onCancel = { inlineFlow = PortfolioInlineFlow.None },
        )

      is PortfolioInlineFlow.VenueReadiness ->
        PortfolioVenueReadinessContent(
          state = state,
          imported = flow.imported,
          onSetupVenue = { venueId, profileId ->
            inlineFlow = PortfolioInlineFlow.VenueActivation(venueId, profileId)
          },
          onRetryMissingVenues = viewModel::retryMissingVenues,
          onDone = { inlineFlow = PortfolioInlineFlow.None },
        )

      is PortfolioInlineFlow.VenueActivation -> {
        val venue =
          venues.firstOrNull { it.descriptor.id.equals(flow.venueId, ignoreCase = true) }
            ?: venues.first()
        InlineVenueOnboardingHost(
          flowKey = "portfolio-inline-activate-${flow.venueId}-${flow.profileId ?: "new"}",
          host = host,
          venue = venue,
          initialMode = if (flow.profileId != null) CONTINUE else SETUP,
          profileId = flow.profileId,
          onCompleted = {
            viewModel.refresh()
            inlineFlow = PortfolioInlineFlow.None
          },
          onBack = { inlineFlow = PortfolioInlineFlow.None },
          onClose = { inlineFlow = PortfolioInlineFlow.None },
        )
      }

      PortfolioInlineFlow.None ->
        when (stage) {
          PortfolioWalletStage.NO_WALLET ->
            PortfolioNoWalletContent(
              venueCards = state.venueCards,
              onCreateWallet = { inlineFlow = PortfolioInlineFlow.CreateWallet },
              onImportWallet = { inlineFlow = PortfolioInlineFlow.ImportWallet },
              onOpenActivity = onOpenActivity,
              onOpenAccount = onOpenAccount,
            )

          PortfolioWalletStage.BACKUP_PENDING ->
            PortfolioBackupPendingContent(
              working = state.workingAction,
              error = state.actionError,
              onResumeBackup = {
                val venueId = state.pendingBackupVenueId
                val profileId = state.pendingBackupProfileId
                if (venueId != null && profileId != null) {
                  inlineFlow = PortfolioInlineFlow.ResumeBackup(venueId, profileId)
                }
              },
              onStartOver = viewModel::discardPendingBackup,
              onOpenActivity = onOpenActivity,
              onOpenAccount = onOpenAccount,
            )

          PortfolioWalletStage.READY ->
            LivePortfolioContent(
              state = state,
              onOpenVenueFunding = onOpenVenueFunding,
              onOpenVenueReceive = onOpenVenueReceive,
              onOpenVenueSetup = onOpenVenueSetup,
              onInlineActivateVenue = { venueId, profileId ->
                inlineFlow = PortfolioInlineFlow.VenueActivation(venueId, profileId)
              },
              onResumeBackup = { venueId, profileId ->
                inlineFlow = PortfolioInlineFlow.ResumeBackup(venueId, profileId)
              },
              onRetryMissingVenues = viewModel::retryMissingVenues,
              onOpenPosition = onOpenPosition,
              onOpenActivity = onOpenActivity,
              onOpenAccount = onOpenAccount,
            )
        }
    }
  }
}

@Composable
private fun LivePortfolioContent(
  state: UnifiedPortfolioUiState,
  onOpenVenueFunding: (venueId: String) -> Unit,
  onOpenVenueReceive: (venueId: String) -> Unit,
  onOpenVenueSetup: (venueId: String) -> Unit,
  onInlineActivateVenue: (venueId: String, profileId: String?) -> Unit,
  onResumeBackup: (venueId: String, profileId: String) -> Unit,
  onRetryMissingVenues: () -> Unit,
  onOpenPosition: (venueId: String, marketId: String) -> Unit,
  onOpenActivity: () -> Unit,
  onOpenAccount: () -> Unit,
) {
  Column(
    modifier =
      Modifier.fillMaxSize()
        .background(CalovanColors.Canvas)
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 24.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(20.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "Portfolio",
          style = MaterialTheme.typography.labelLarge,
          color = CalovanColors.TextSecondary,
        )
        PortfolioHeaderUtilityActions(
          onOpenActivity = onOpenActivity,
          onOpenAccount = onOpenAccount,
        )
      }
      Text(
        text = state.totalEquityUsd?.let(::formatBalance) ?: "$0.00",
        style = MaterialTheme.typography.displaySmall,
        color = CalovanColors.TextPrimary,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (abs(state.totalUnrealizedPnlUsd) >= 0.005) {
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
              "Open P&L",
              style = MaterialTheme.typography.bodySmall,
              color = CalovanColors.TextSecondary,
            )
            Text(
              formatSignedBalance(state.totalUnrealizedPnlUsd),
              style = MaterialTheme.typography.bodySmall,
              color =
                if (state.totalUnrealizedPnlUsd >= 0.0) CalovanColors.Positive
                else CalovanColors.Negative,
            )
          }
        }
        if (state.totalAvailableToTradeUsd > 0.0) {
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
              "Available",
              style = MaterialTheme.typography.bodySmall,
              color = CalovanColors.TextSecondary,
            )
            Text(
              formatBalance(state.totalAvailableToTradeUsd),
              style = MaterialTheme.typography.bodySmall,
              color = CalovanColors.TextPrimary,
            )
          }
        }
      }
    }

    if (state.hasMissingSiblingVenues) {
      val shape = RoundedCornerShape(CalovanRadius.Md)
      Column(
        modifier =
          Modifier.fillMaxWidth()
            .clip(shape)
            .background(CalovanColors.Surface)
            .border(BorderStroke(1.dp, CalovanColors.Warning.copy(alpha = 0.4f)), shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text("Finish syncing venues", style = MaterialTheme.typography.titleMedium)
        Text(
          state.actionError
            ?: "Some venues haven’t derived addresses from your recovery phrase yet.",
          style = MaterialTheme.typography.bodySmall,
          color = CalovanColors.TextSecondary,
        )
        CalovanButton(
          text = "Sync remaining venues",
          onClick = onRetryMissingVenues,
          modifier = Modifier.fillMaxWidth(),
          style = CalovanButtonStyle.OUTLINE,
          working = state.workingAction,
        )
      }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        SectionLabel("Venues")
        if (state.totalVenueCount > 0 && state.readyVenueCount < state.totalVenueCount) {
          Box(
            Modifier.clip(RoundedCornerShape(999.dp))
              .background(CalovanColors.Elevated)
              .padding(horizontal = 8.dp, vertical = 3.dp),
          ) {
            Text(
              "${state.readyVenueCount} of ${state.totalVenueCount} ready",
              style = MaterialTheme.typography.labelSmall,
              color = CalovanColors.TextSecondary,
            )
          }
        }
      }
      state.venueCards.forEach { card ->
        VenuePortfolioCardView(
          card = card,
          onOpenFunding = { onOpenVenueFunding(card.venueId) },
          onOpenReceive = { onOpenVenueReceive(card.venueId) },
          onInlineActivate = { onInlineActivateVenue(card.venueId, card.activeProfileId) },
          onSetup = {
            val profileId = card.activeProfileId
            if (card.backupPending && profileId != null) onResumeBackup(card.venueId, profileId)
            else onOpenVenueSetup(card.venueId)
          },
        )
      }
    }

    if (state.positions.isNotEmpty()) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Open positions")
        state.positions.forEach { item ->
          MultiVenuePositionCard(
            item = item,
            onClick = { onOpenPosition(item.venueId, item.position.marketId) },
          )
        }
      }
    }

    if (state.spotBalances.isNotEmpty()) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Spot balances")
        state.spotBalances.forEach { item ->
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(CalovanRadius.Md))
                .background(CalovanColors.Surface)
                .border(BorderStroke(1.dp, CalovanColors.BorderSubtle), RoundedCornerShape(CalovanRadius.Md))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Text(
                  item.balance.symbol.ifBlank { item.balance.assetId },
                  style = MaterialTheme.typography.titleMedium,
                )
                InstrumentBadge(item.venueDisplayName)
              }
              Text(
                formatQuantity(item.balance.amount, 4),
                style = MaterialTheme.typography.bodySmall,
                color = CalovanColors.TextSecondary,
              )
            }
            Text(
              formatBalance(item.balance.valueUsd),
              style = MaterialTheme.typography.titleMedium,
            )
          }
        }
      }
    }

    Spacer(Modifier.height(16.dp))
  }
}

@Composable
private fun VenuePortfolioCardView(
  card: VenuePortfolioCard,
  onOpenFunding: () -> Unit,
  onOpenReceive: () -> Unit,
  onInlineActivate: () -> Unit,
  onSetup: () -> Unit,
) {
  val dotColor =
    when {
      card.readyToEnableTrading -> CalovanColors.Positive
      card.setupStatus == VenueSetupStatus.READY -> CalovanColors.Positive
      card.setupStatus == VenueSetupStatus.AWAITING_FUNDS ||
        card.setupStatus == VenueSetupStatus.NEEDS_SETUP -> CalovanColors.Warning
      else -> CalovanColors.TextTertiary
    }
  val needsInlineActivation = card.continuesSetup
  val shape = RoundedCornerShape(CalovanRadius.Md)
  Column(
    modifier =
      Modifier.fillMaxWidth()
        .clip(shape)
        .background(CalovanColors.Surface)
        .border(BorderStroke(1.dp, CalovanColors.BorderSubtle), shape)
        .clickable {
          when {
            needsInlineActivation -> onInlineActivate()
            card.hasWallet &&
              card.descriptor.capabilities.inAppDeposit &&
              card.setupStatus == VenueSetupStatus.READY -> onOpenFunding()
            card.hasWallet -> onOpenReceive()
            else -> onSetup()
          }
        }
        .padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
          Text(card.displayName, style = MaterialTheme.typography.titleMedium)
          Text(
            card.descriptor.chainSubtitle,
            style = MaterialTheme.typography.labelSmall,
            color = CalovanColors.TextTertiary,
          )
        }
        val subtitle =
          card.ownerAddress?.let { address ->
            if (card.setupStatus == VenueSetupStatus.READY) shortAddress(address)
            else "${shortAddress(address)} · ${card.statusSummary}"
          } ?: card.statusSummary.ifBlank { "Not configured" }
        Text(
          subtitle,
          style = MaterialTheme.typography.bodySmall,
          color =
            if (card.setupStatus == VenueSetupStatus.READY || !card.hasWallet) {
              CalovanColors.TextSecondary
            } else {
              dotColor
            },
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Column(horizontalAlignment = Alignment.End) {
        Text(
          text =
            card.equityUsd?.let(::formatBalance)
              ?: if (card.hasWallet && card.setupStatus == VenueSetupStatus.READY) "—" else "",
          style = MaterialTheme.typography.titleMedium,
        )
        if (card.openPositionCount > 0) {
          Text(
            "${card.openPositionCount} open",
            style = MaterialTheme.typography.labelSmall,
            color = CalovanColors.Positive,
          )
        }
      }
      Icon(
        CalovanIcons.ChevronRight,
        contentDescription = null,
        tint = CalovanColors.TextTertiary,
        modifier = Modifier.size(16.dp),
      )
    }

    val actionHint = card.actionHint
    val showDepositOnly = actionHint == null && card.hasWallet && (card.equityUsd ?: 0.0) <= 0.0
    if (actionHint != null) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
          modifier =
            Modifier.clip(RoundedCornerShape(999.dp))
              .background(CalovanColors.Positive.copy(alpha = 0.14f))
              .clickable {
                when {
                  needsInlineActivation -> onInlineActivate()
                  !card.hasWallet -> onSetup()
                  card.descriptor.capabilities.inAppDeposit &&
                    card.setupStatus == VenueSetupStatus.READY -> onOpenFunding()
                  else -> onOpenReceive()
                }
              }
              .padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
          Text(
            actionHint,
            style = MaterialTheme.typography.labelMedium,
            color = CalovanColors.Positive,
          )
        }
        if (card.hasWallet && card.setupStatus != VenueSetupStatus.AWAITING_FUNDS) {
          Box(
            modifier =
              Modifier.clip(RoundedCornerShape(999.dp))
                .background(CalovanColors.Elevated)
                .clickable { onOpenReceive() }
                .padding(horizontal = 12.dp, vertical = 7.dp),
          ) {
            Text(
              "Receive",
              style = MaterialTheme.typography.labelMedium,
              color = CalovanColors.TextSecondary,
            )
          }
        }
      }
    } else if (showDepositOnly) {
      Box(
        modifier =
          Modifier.clip(RoundedCornerShape(999.dp))
            .background(CalovanColors.Positive.copy(alpha = 0.14f))
            .clickable { onOpenReceive() }
            .padding(horizontal = 12.dp, vertical = 7.dp),
      ) {
        Text("Deposit", style = MaterialTheme.typography.labelMedium, color = CalovanColors.Positive)
      }
    }
  }
}

@Composable
private fun MultiVenuePositionCard(
  item: MultiVenuePositionItem,
  onClick: () -> Unit,
) {
  val shape = RoundedCornerShape(CalovanRadius.Md)
  val sideColor = if (item.position.isLong) CalovanColors.Positive else CalovanColors.Negative
  val pnlColor = if (item.unrealizedPnlUsd >= 0.0) CalovanColors.Positive else CalovanColors.Negative
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clip(shape)
        .background(CalovanColors.Surface)
        .border(BorderStroke(1.dp, CalovanColors.BorderSubtle), shape)
        .clickable(onClick = onClick)
        .padding(14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(item.symbol, style = MaterialTheme.typography.titleMedium)
        Text(
          text =
            if (item.position.isLong) "Long ${item.position.leverage}×"
            else "Short ${item.position.leverage}×",
          style = MaterialTheme.typography.labelSmall,
          color = sideColor,
        )
        InstrumentBadge(item.venueDisplayName)
      }
      Text(
        text =
          "Size ${item.position.absoluteSize} · Entry ${formatPrice(item.position.entryPrice)}",
        style = MaterialTheme.typography.bodySmall,
        color = CalovanColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Column(horizontalAlignment = Alignment.End) {
      Text(
        formatSignedBalance(item.unrealizedPnlUsd),
        style = MaterialTheme.typography.titleMedium,
        color = pnlColor,
      )
      Text(
        formatPrice(item.markPrice),
        style = MaterialTheme.typography.bodySmall,
        color = CalovanColors.TextSecondary,
      )
    }
  }
}
