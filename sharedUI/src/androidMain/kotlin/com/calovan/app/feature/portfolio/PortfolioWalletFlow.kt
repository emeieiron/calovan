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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.calovan.app.data.CredentialParser
import com.calovan.app.design.ActionNotice
import com.calovan.app.design.CalovanButton
import com.calovan.app.design.CalovanButtonStyle
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanMark
import com.calovan.app.design.CalovanSegmentedControl
import com.calovan.app.design.LocalTransactionExplorer
import com.calovan.app.design.LocalVenue
import com.calovan.app.design.NoticeTone
import com.calovan.app.design.TransactionExplorer
import com.calovan.app.design.shortAddress
import com.calovan.app.di.CalovanAppHost
import com.calovan.app.di.VenueSetupStatus
import com.calovan.app.feature.onboarding.LocalCredentialParser
import com.calovan.app.feature.onboarding.OnboardingRoute
import com.calovan.app.feature.onboarding.WALLET_ONLY_IMPORT
import com.calovan.app.feature.onboarding.WalletIntroSurface
import com.calovan.app.feature.onboarding.WalletIntroVenueRow
import com.calovan.app.venue.Venue
import org.koin.compose.KoinIsolatedContext
import org.koin.compose.koinInject

internal sealed interface PortfolioInlineFlow {
  data object None : PortfolioInlineFlow

  data object CreateWallet : PortfolioInlineFlow

  data class ResumeBackup(val venueId: String, val profileId: String) : PortfolioInlineFlow

  data object ImportWallet : PortfolioInlineFlow

  data class VenueReadiness(val imported: Boolean) : PortfolioInlineFlow

  data class VenueActivation(val venueId: String, val profileId: String?) : PortfolioInlineFlow
}

private fun venueAccentDot(venueId: String): Color =
  when (venueId.lowercase()) {
    "jupiter" -> CalovanColors.Positive
    "decibel" -> CalovanColors.Info
    "hyperliquid" -> CalovanColors.Warning
    "phoenix" -> CalovanColors.IndicatorOrange
    else -> CalovanColors.TextTertiary
  }

@Composable
internal fun InlineVenueOnboardingHost(
  flowKey: String,
  host: CalovanAppHost,
  venue: Venue,
  initialMode: String,
  profileId: String? = null,
  recoveryPhraseOnly: Boolean = false,
  importTopAccessory: (@Composable () -> Unit)? = null,
  onCompleted: () -> Unit,
  onBack: () -> Unit,
  onClose: () -> Unit,
) {
  key(flowKey) {
    val container = remember(host, venue.descriptor.id) { host.peekContainer(venue) }
    val storeOwner =
      remember(flowKey) {
        object : ViewModelStoreOwner {
          override val viewModelStore = ViewModelStore()
        }
      }
    DisposableEffect(storeOwner) { onDispose { storeOwner.viewModelStore.clear() } }
    KoinIsolatedContext(context = container.koinApplication) {
      CompositionLocalProvider(
        LocalViewModelStoreOwner provides storeOwner,
        LocalVenue provides venue.descriptor,
        LocalCredentialParser provides koinInject<CredentialParser>(),
        LocalTransactionExplorer provides
          remember(venue) { TransactionExplorer(venue.descriptor.explorer) },
      ) {
        OnboardingRoute(
          onCompleted = onCompleted,
          onBack = onBack,
          onClose = onClose,
          initialMode = initialMode,
          profileId = profileId,
          recoveryPhraseOnly = recoveryPhraseOnly,
          applySafeDrawingPadding = false,
          importTopAccessory = importTopAccessory,
        )
      }
    }
  }
}

/**
 * Clean Portfolio zero-state when no wallet exists yet: no fake `$0.00` balance and no repeated
 * per-venue "Set up wallet" buttons — direct Create / Import choice with a quiet venue overview.
 */
@Composable
internal fun PortfolioHeaderUtilityActions(
  onOpenActivity: () -> Unit,
  onOpenAccount: () -> Unit,
) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    IconButton(
      onClick = onOpenActivity,
      modifier = Modifier.size(44.dp).semantics { contentDescription = "Activity" },
    ) {
      Icon(CalovanIcons.Activity, null, tint = CalovanColors.TextPrimary)
    }
    IconButton(
      onClick = onOpenAccount,
      modifier = Modifier.size(44.dp).semantics { contentDescription = "Accounts and settings" },
    ) {
      Icon(CalovanIcons.Account, null, tint = CalovanColors.TextPrimary)
    }
  }
}

@Composable
internal fun PortfolioNoWalletContent(
  venueCards: List<VenuePortfolioCard>,
  onCreateWallet: () -> Unit,
  onImportWallet: () -> Unit,
  onOpenActivity: () -> Unit = {},
  onOpenAccount: () -> Unit = {},
) {
  val rows =
    remember(venueCards) {
      venueCards.map { card ->
        WalletIntroVenueRow(
          id = card.venueId,
          name = card.displayName,
          subtitle = card.descriptor.chainSubtitle,
          trailing = card.statusSummary,
          accent = venueAccentDot(card.venueId),
          trailingIsPill = true,
          trailingAccent = card.venueId.equals("jupiter", ignoreCase = true),
        )
      }
    }
  WalletIntroSurface(
    eyebrow = "SELF-CUSTODY WALLET",
    eyebrowColor = CalovanColors.Positive,
    subtitle = "Create or import a single recovery phrase to trade across Calovan.",
    venueRows = rows,
    topBar = {
      Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        CalovanMark(Modifier.size(22.dp), barColor = { CalovanColors.Positive })
        Text(
          "Portfolio",
          style = MaterialTheme.typography.labelLarge,
          color = CalovanColors.TextSecondary,
        )
        Spacer(Modifier.weight(1f))
        PortfolioHeaderUtilityActions(
          onOpenActivity = onOpenActivity,
          onOpenAccount = onOpenAccount,
        )
      }
    },
  ) {
    CalovanButton("Create wallet", onCreateWallet, Modifier.fillMaxWidth())
    CalovanButton(
      "Import recovery phrase or key",
      onImportWallet,
      Modifier.fillMaxWidth(),
      style = CalovanButtonStyle.OUTLINE,
    )
  }
}

/**
 * Resumable Portfolio state when a locally created wallet's phrase has not yet been verified. Hides
 * `$0.00` and addresses until backup verification succeeds.
 */
@Composable
internal fun PortfolioBackupPendingContent(
  working: Boolean,
  error: String?,
  onResumeBackup: () -> Unit,
  onStartOver: () -> Unit,
  onOpenActivity: () -> Unit = {},
  onOpenAccount: () -> Unit = {},
) {
  var confirmStartOver by remember { mutableStateOf(false) }

  if (confirmStartOver) {
    AlertDialog(
      onDismissRequest = { confirmStartOver = false },
      containerColor = CalovanColors.Surface,
      titleContentColor = CalovanColors.TextPrimary,
      textContentColor = CalovanColors.TextSecondary,
      title = { Text("Discard unverified wallet?") },
      text = {
        Text(
          "This recovery phrase has never been verified or funded. Starting over lets you create a new wallet or import an existing one.",
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            confirmStartOver = false
            onStartOver()
          },
        ) {
          Text("Start over", color = CalovanColors.Negative)
        }
      },
      dismissButton = {
        TextButton(onClick = { confirmStartOver = false }) {
          Text("Cancel", color = CalovanColors.TextSecondary)
        }
      },
    )
  }

  Column(Modifier.fillMaxSize().background(CalovanColors.Canvas)) {
    Column(
      Modifier.weight(1f)
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 24.dp),
    ) {
      Row(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        CalovanMark(
          Modifier.size(22.dp),
          barColor = { bar -> if (bar == 0) CalovanColors.Positive else CalovanColors.BorderStrong },
        )
        Text(
          "Portfolio",
          style = MaterialTheme.typography.labelLarge,
          color = CalovanColors.TextSecondary,
        )
        Spacer(Modifier.weight(1f))
        PortfolioHeaderUtilityActions(
          onOpenActivity = onOpenActivity,
          onOpenAccount = onOpenAccount,
        )
      }

      Row(
        Modifier.padding(top = 24.dp)
          .clip(RoundedCornerShape(999.dp))
          .background(CalovanColors.Warning.copy(alpha = 0.14f))
          .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(CalovanColors.Warning))
        Text(
          "STEP 1 OF 2 · BACKUP INCOMPLETE",
          style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
          color = CalovanColors.Warning,
        )
      }

      Text(
        "Finish backing up\nyour wallet.",
        Modifier.padding(top = 12.dp),
        style = MaterialTheme.typography.headlineLarge,
      )
      Text(
        "Your recovery phrase was created on this device, but hasn’t been verified yet. Confirm it to unlock your venues.",
        Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = CalovanColors.TextSecondary,
      )

      val cardShape = RoundedCornerShape(16.dp)
      Column(
        Modifier.fillMaxWidth()
          .padding(top = 24.dp, bottom = 20.dp)
          .clip(cardShape)
          .background(CalovanColors.Surface)
          .border(BorderStroke(1.dp, CalovanColors.BorderSubtle), cardShape)
          .padding(horizontal = 16.dp),
      ) {
        BackupProgressRow(
          title = "Wallet created on this device",
          subtitle = "Encrypted in your hardware vault",
          status = BackupRowStatus.DONE,
        )
        HorizontalDivider(color = CalovanColors.BorderSubtle)
        BackupProgressRow(
          title = "Verify recovery phrase",
          subtitle = "Reveal and confirm 3 words to continue",
          status = BackupRowStatus.CURRENT,
        )
        HorizontalDivider(color = CalovanColors.BorderSubtle)
        BackupProgressRow(
          title = "Unlock venues",
          subtitle = "Jupiter, Phoenix, Decibel & Hyperliquid addresses",
          status = BackupRowStatus.PENDING,
        )
      }
    }

    Column(
      Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      if (error != null) {
        ActionNotice(error, tone = NoticeTone.ALERT)
      }
      CalovanButton("Resume backup", onResumeBackup, Modifier.fillMaxWidth(), enabled = !working)
      CalovanButton(
        "Start over",
        { confirmStartOver = true },
        Modifier.fillMaxWidth(),
        style = CalovanButtonStyle.OUTLINE,
        enabled = !working,
        working = working,
      )
    }
  }
}

private enum class BackupRowStatus {
  DONE,
  CURRENT,
  PENDING,
}

@Composable
private fun BackupProgressRow(title: String, subtitle: String, status: BackupRowStatus) {
  Row(
    Modifier.fillMaxWidth().padding(vertical = 13.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
      when (status) {
        BackupRowStatus.DONE ->
          Icon(
            CalovanIcons.CheckCircle,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = CalovanColors.Positive,
          )
        BackupRowStatus.CURRENT ->
          Box(
            Modifier.size(16.dp).border(2.dp, CalovanColors.Warning, CircleShape),
            contentAlignment = Alignment.Center,
          ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(CalovanColors.Warning))
          }
        BackupRowStatus.PENDING ->
          Box(Modifier.size(16.dp).border(1.5.dp, CalovanColors.BorderStrong, CircleShape))
      }
    }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color =
          if (status == BackupRowStatus.PENDING) CalovanColors.TextSecondary
          else CalovanColors.TextPrimary,
      )
      Text(
        subtitle,
        style = MaterialTheme.typography.bodySmall,
        color =
          if (status == BackupRowStatus.CURRENT) CalovanColors.Warning else CalovanColors.TextTertiary,
      )
    }
  }
}

private enum class InlineImportMode {
  RECOVERY_PHRASE,
  SINGLE_VENUE,
}

@Composable
internal fun PortfolioInlineImportContent(
  host: CalovanAppHost,
  venues: List<Venue>,
  onUniversalImported: () -> Unit,
  onSingleVenueImported: () -> Unit,
  onCancel: () -> Unit,
) {
  var importMode by remember { mutableStateOf(InlineImportMode.RECOVERY_PHRASE) }
  var selectedVenueId by
    remember(venues) { mutableStateOf(venues.firstOrNull()?.descriptor?.id ?: "decibel") }
  val universalVenue =
    remember(venues) {
      venues.firstOrNull { it.descriptor.id.equals("jupiter", ignoreCase = true) } ?: venues.first()
    }
  val selectedVenue =
    remember(venues, selectedVenueId) {
      venues.firstOrNull { it.descriptor.id.equals(selectedVenueId, ignoreCase = true) }
        ?: venues.first()
    }

  val accessory: @Composable () -> Unit = {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      CalovanSegmentedControl(
        options = listOf(InlineImportMode.RECOVERY_PHRASE, InlineImportMode.SINGLE_VENUE),
        selectedOption = importMode,
        onOptionSelected = { importMode = it },
        label = { if (it == InlineImportMode.RECOVERY_PHRASE) "Recovery phrase" else "Venue key" },
        modifier = Modifier.fillMaxWidth(),
      )
      if (importMode == InlineImportMode.SINGLE_VENUE) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          venues.forEach { venue ->
            val selected = venue.descriptor.id == selectedVenueId
            Row(
              Modifier.clip(RoundedCornerShape(999.dp))
                .background(if (selected) CalovanColors.Elevated else CalovanColors.Surface)
                .border(
                  1.dp,
                  if (selected) CalovanColors.Positive.copy(alpha = 0.7f)
                  else CalovanColors.BorderSubtle,
                  RoundedCornerShape(999.dp),
                )
                .clickable(role = Role.Button) { selectedVenueId = venue.descriptor.id }
                .padding(horizontal = 12.dp, vertical = 7.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Box(
                Modifier.size(6.dp)
                  .clip(CircleShape)
                  .background(venueAccentDot(venue.descriptor.id)),
              )
              Text(
                venue.descriptor.displayName,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) CalovanColors.TextPrimary else CalovanColors.TextSecondary,
              )
            }
          }
        }
        Text(
          "A private key unlocks only the selected venue. Use a recovery phrase for all venues.",
          style = MaterialTheme.typography.bodySmall,
          color = CalovanColors.TextTertiary,
        )
      }
    }
  }

  AnimatedContent(
    targetState = importMode to selectedVenue.descriptor.id,
    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
    label = "Portfolio inline import",
  ) { (mode, venueId) ->
    when (mode) {
      InlineImportMode.RECOVERY_PHRASE ->
        InlineVenueOnboardingHost(
          flowKey = "portfolio-import-phrase",
          host = host,
          venue = universalVenue,
          initialMode = WALLET_ONLY_IMPORT,
          recoveryPhraseOnly = true,
          importTopAccessory = accessory,
          onCompleted = onUniversalImported,
          onBack = onCancel,
          onClose = onCancel,
        )
      InlineImportMode.SINGLE_VENUE ->
        InlineVenueOnboardingHost(
          flowKey = "portfolio-import-venue-$venueId",
          host = host,
          venue = selectedVenue,
          initialMode = "IMPORT",
          recoveryPhraseOnly = false,
          importTopAccessory = accessory,
          onCompleted = onSingleVenueImported,
          onBack = onCancel,
          onClose = onCancel,
        )
    }
  }
}

@Composable
internal fun PortfolioVenueReadinessContent(
  state: UnifiedPortfolioUiState,
  imported: Boolean,
  onSetupVenue: (venueId: String, profileId: String?) -> Unit,
  onRetryMissingVenues: () -> Unit,
  onDone: () -> Unit,
) {
  val orderedCards = state.venueCards
  val nextSetupVenue =
    remember(orderedCards) {
      orderedCards.firstOrNull { it.setupStatus == VenueSetupStatus.NEEDS_SETUP }
    }

  Column(Modifier.fillMaxSize().background(CalovanColors.Canvas)) {
    Row(
      Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 24.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      CalovanMark(Modifier.size(24.dp), barColor = { CalovanColors.Positive })
      Box(
        Modifier.size(32.dp)
          .clip(CircleShape)
          .background(CalovanColors.Elevated)
          .clickable(role = Role.Button, onClickLabel = "Done", onClick = onDone)
          .semantics { contentDescription = "Done" },
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          CalovanIcons.Close,
          contentDescription = null,
          modifier = Modifier.size(16.dp),
          tint = CalovanColors.TextSecondary,
        )
      }
    }

    Column(
      Modifier.weight(1f)
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 24.dp),
    ) {
      Row(
        Modifier.padding(top = 8.dp)
          .clip(RoundedCornerShape(999.dp))
          .background(CalovanColors.Positive.copy(alpha = 0.12f))
          .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          CalovanIcons.CheckCircle,
          contentDescription = null,
          modifier = Modifier.size(14.dp),
          tint = CalovanColors.Positive,
        )
        Text(
          if (imported) "WALLET IMPORTED" else "WALLET BACKED UP",
          style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
          color = CalovanColors.Positive,
        )
      }

      Text(
        "Your wallet is ready.",
        Modifier.padding(top = 12.dp),
        style = MaterialTheme.typography.headlineLarge,
      )
      Text(
        "One recovery phrase now powers your addresses across Calovan. Here’s where each venue stands:",
        Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = CalovanColors.TextSecondary,
      )

      val cardShape = RoundedCornerShape(16.dp)
      Column(
        Modifier.fillMaxWidth()
          .padding(top = 22.dp)
          .clip(cardShape)
          .background(CalovanColors.Surface)
          .border(BorderStroke(1.dp, CalovanColors.BorderSubtle), cardShape)
          .padding(horizontal = 16.dp),
      ) {
        orderedCards.forEachIndexed { index, card ->
          if (index > 0) {
            HorizontalDivider(color = CalovanColors.BorderSubtle)
          }
          VenueReadinessRow(card)
        }
      }

      if (state.hasMissingSiblingVenues) {
        Column(
          Modifier.padding(top = 16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          ActionNotice(
            state.actionError
              ?: "One or more venues didn’t finish deriving from your recovery phrase.",
            tone = NoticeTone.ALERT,
          )
          CalovanButton(
            "Retry syncing venues",
            onRetryMissingVenues,
            Modifier.fillMaxWidth(),
            style = CalovanButtonStyle.OUTLINE,
            working = state.workingAction,
          )
        }
      } else {
        state.actionError?.let { errorMessage ->
          ActionNotice(errorMessage, Modifier.padding(top = 16.dp), tone = NoticeTone.ALERT)
        }
      }

      Spacer(Modifier.height(24.dp))
    }

    Column(
      Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      if (nextSetupVenue != null) {
        CalovanButton(
          text =
            if (nextSetupVenue.tradingAccountOpened) "Finish ${nextSetupVenue.displayName} setup"
            else "Set up ${nextSetupVenue.displayName} now",
          onClick = { onSetupVenue(nextSetupVenue.venueId, nextSetupVenue.activeProfileId) },
          modifier = Modifier.fillMaxWidth(),
        )
        CalovanButton(
          text = "Go to Portfolio",
          onClick = onDone,
          modifier = Modifier.fillMaxWidth(),
          style = CalovanButtonStyle.OUTLINE,
        )
      } else {
        CalovanButton("Go to Portfolio", onDone, Modifier.fillMaxWidth())
      }
    }
  }
}

@Composable
private fun VenueReadinessRow(card: VenuePortfolioCard) {
  val (badgeText, badgeColor, badgeBg, detail) =
    when (card.setupStatus) {
      VenueSetupStatus.READY ->
        ReadinessDisplay(
          badgeText = "Ready",
          badgeColor = CalovanColors.Positive,
          badgeBg = CalovanColors.Positive.copy(alpha = 0.14f),
          detail = "Fund your wallet and trade immediately.",
        )
      VenueSetupStatus.NEEDS_SETUP ->
        ReadinessDisplay(
          badgeText = if (card.tradingAccountOpened) "1 step left" else "Setup needed",
          badgeColor = CalovanColors.Warning,
          badgeBg = CalovanColors.Warning.copy(alpha = 0.14f),
          detail =
            if (card.tradingAccountOpened) "Trading account open · Enable trading on this phone."
            else "Free 1-step setup · Network fees covered by Calovan.",
        )
      VenueSetupStatus.AWAITING_FUNDS ->
        if (card.readyToEnableTrading) {
          ReadinessDisplay(
            badgeText = "Enable trading",
            badgeColor = CalovanColors.Positive,
            badgeBg = CalovanColors.Positive.copy(alpha = 0.14f),
            detail = "Deposit detected · Ready to enable trading.",
          )
        } else {
          ReadinessDisplay(
            badgeText = card.awaitingFundsBadge,
            badgeColor = CalovanColors.TextSecondary,
            badgeBg = CalovanColors.Elevated,
            detail = card.awaitingFundsDetail,
          )
        }
      VenueSetupStatus.NOT_CONFIGURED ->
        ReadinessDisplay(
          badgeText = "Not synced",
          badgeColor = CalovanColors.Warning,
          badgeBg = CalovanColors.Warning.copy(alpha = 0.14f),
          detail = "Tap Retry syncing venues below to derive this address.",
        )
    }

  Column(
    Modifier.fillMaxWidth().padding(vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      if (card.setupStatus == VenueSetupStatus.READY) {
        Icon(
          CalovanIcons.CheckCircle,
          contentDescription = null,
          modifier = Modifier.size(16.dp),
          tint = CalovanColors.Positive,
        )
      } else {
        Box(
          Modifier.padding(horizontal = 4.dp).size(8.dp).clip(CircleShape).background(badgeColor),
        )
      }
      Text(card.displayName, style = MaterialTheme.typography.titleMedium)
      Text(
        card.descriptor.chainSubtitle,
        style = MaterialTheme.typography.labelSmall,
        color = CalovanColors.TextTertiary,
      )
      Spacer(Modifier.weight(1f))
      Box(
        Modifier.clip(RoundedCornerShape(999.dp))
          .background(badgeBg)
          .padding(horizontal = 8.dp, vertical = 4.dp),
      ) {
        Text(badgeText, style = MaterialTheme.typography.labelSmall, color = badgeColor)
      }
    }

    Text(
      detail,
      Modifier.padding(start = 24.dp),
      style = MaterialTheme.typography.bodySmall,
      color = CalovanColors.TextSecondary,
    )

    card.ownerAddress?.let { address ->
      Text(
        shortAddress(address),
        Modifier.padding(start = 24.dp),
        style = MaterialTheme.typography.labelSmall,
        color = CalovanColors.TextTertiary,
      )
    }
  }
}

private data class ReadinessDisplay(
  val badgeText: String,
  val badgeColor: Color,
  val badgeBg: Color,
  val detail: String,
)
