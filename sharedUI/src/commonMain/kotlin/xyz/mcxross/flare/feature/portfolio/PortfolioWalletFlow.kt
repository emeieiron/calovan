package xyz.mcxross.flare.feature.portfolio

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
import org.koin.compose.KoinIsolatedContext
import org.koin.compose.koinInject
import xyz.mcxross.flare.data.CredentialParser
import xyz.mcxross.flare.design.ActionNotice
import xyz.mcxross.flare.design.FlareButton
import xyz.mcxross.flare.design.FlareButtonStyle
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareIcons
import xyz.mcxross.flare.design.FlareMark
import xyz.mcxross.flare.design.FlareSegmentedControl
import xyz.mcxross.flare.design.LocalTransactionExplorer
import xyz.mcxross.flare.design.LocalVenue
import xyz.mcxross.flare.design.NoticeTone
import xyz.mcxross.flare.design.TransactionExplorer
import xyz.mcxross.flare.design.shortAddress
import xyz.mcxross.flare.di.FlareAppHost
import xyz.mcxross.flare.di.VenueSetupStatus
import xyz.mcxross.flare.feature.onboarding.LocalCredentialParser
import xyz.mcxross.flare.feature.onboarding.OnboardingRoute
import xyz.mcxross.flare.feature.onboarding.WALLET_ONLY_IMPORT
import xyz.mcxross.flare.venue.Venue

internal sealed interface PortfolioInlineFlow {
  data object None : PortfolioInlineFlow

  data object CreateWallet : PortfolioInlineFlow

  data class ResumeBackup(val venueId: String, val profileId: String) : PortfolioInlineFlow

  data object ImportWallet : PortfolioInlineFlow

  data class VenueReadiness(val imported: Boolean) : PortfolioInlineFlow

  data class VenueActivation(val venueId: String, val profileId: String?) : PortfolioInlineFlow
}

internal fun orderedPortfolioVenueCards(cards: List<VenuePortfolioCard>): List<VenuePortfolioCard> =
  cards.sortedBy { card ->
    when (card.venueId.lowercase()) {
      "jupiter" -> 0
      "decibel" -> 1
      "hyperliquid" -> 2
      else -> 3
    }
  }

private fun venueAccentDot(venueId: String): Color =
  when (venueId.lowercase()) {
    "jupiter" -> FlareColors.Positive
    "decibel" -> FlareColors.Info
    "hyperliquid" -> FlareColors.Warning
    else -> FlareColors.TextTertiary
  }

@Composable
internal fun InlineVenueOnboardingHost(
  flowKey: String,
  host: FlareAppHost,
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
internal fun PortfolioNoWalletContent(
  venueCards: List<VenuePortfolioCard>,
  onCreateWallet: () -> Unit,
  onImportWallet: () -> Unit,
) {
  val previewVenues = remember(venueCards) { orderedPortfolioVenueCards(venueCards) }
  Column(Modifier.fillMaxSize().background(FlareColors.Canvas)) {
    Column(
      Modifier.weight(1f)
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 24.dp),
    ) {
      Row(
        Modifier.padding(top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        FlareMark(Modifier.size(22.dp), barColor = { FlareColors.Positive })
        Text(
          "Portfolio",
          style = MaterialTheme.typography.labelLarge,
          color = FlareColors.TextSecondary,
        )
      }

      Row(
        Modifier.padding(top = 26.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          FlareIcons.Shield,
          contentDescription = null,
          modifier = Modifier.size(14.dp),
          tint = FlareColors.Positive,
        )
        Text(
          "SELF-CUSTODY WALLET",
          style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
          color = FlareColors.Positive,
        )
      }

      Text(
        "One wallet.\nEvery venue.",
        Modifier.padding(top = 10.dp),
        style = MaterialTheme.typography.headlineLarge,
      )
      Text(
        "Create or import a single recovery phrase to trade across Flare.",
        Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = FlareColors.TextSecondary,
      )

      if (previewVenues.isNotEmpty()) {
        val cardShape = RoundedCornerShape(16.dp)
        Column(
          Modifier.fillMaxWidth()
            .padding(top = 24.dp)
            .clip(cardShape)
            .background(FlareColors.Surface)
            .border(BorderStroke(1.dp, FlareColors.BorderSubtle), cardShape)
            .padding(horizontal = 16.dp),
        ) {
          previewVenues.forEachIndexed { index, card ->
            if (index > 0) {
              HorizontalDivider(color = FlareColors.BorderSubtle)
            }
            val immediate = card.venueId.equals("jupiter", ignoreCase = true)
            Row(
              Modifier.fillMaxWidth().padding(vertical = 13.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Box(
                Modifier.size(7.dp).clip(CircleShape).background(venueAccentDot(card.venueId)),
              )
              Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(card.displayName, style = MaterialTheme.typography.labelLarge)
                Text(
                  card.descriptor.chainSubtitle,
                  style = MaterialTheme.typography.bodySmall,
                  color = FlareColors.TextTertiary,
                )
              }
              Box(
                Modifier.clip(RoundedCornerShape(999.dp))
                  .background(
                    if (immediate) FlareColors.Positive.copy(alpha = 0.12f)
                    else FlareColors.Elevated,
                  )
                  .padding(horizontal = 8.dp, vertical = 4.dp),
              ) {
                Text(
                  card.statusSummary,
                  style = MaterialTheme.typography.labelSmall,
                  color = if (immediate) FlareColors.Positive else FlareColors.TextSecondary,
                )
              }
            }
          }
        }
      }

      Row(
        Modifier.padding(top = 16.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          FlareIcons.Shield,
          contentDescription = null,
          modifier = Modifier.padding(top = 2.dp).size(14.dp),
          tint = FlareColors.TextTertiary,
        )
        Text(
          "Generated locally on this device. Only you hold your keys — Flare never sees your recovery phrase.",
          style = MaterialTheme.typography.bodySmall,
          color = FlareColors.TextTertiary,
        )
      }
    }

    Column(
      Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      FlareButton("Create wallet", onCreateWallet, Modifier.fillMaxWidth())
      FlareButton(
        "Import recovery phrase or key",
        onImportWallet,
        Modifier.fillMaxWidth(),
        style = FlareButtonStyle.OUTLINE,
      )
    }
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
) {
  var confirmStartOver by remember { mutableStateOf(false) }

  if (confirmStartOver) {
    AlertDialog(
      onDismissRequest = { confirmStartOver = false },
      containerColor = FlareColors.Surface,
      titleContentColor = FlareColors.TextPrimary,
      textContentColor = FlareColors.TextSecondary,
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
          Text("Start over", color = FlareColors.Negative)
        }
      },
      dismissButton = {
        TextButton(onClick = { confirmStartOver = false }) {
          Text("Cancel", color = FlareColors.TextSecondary)
        }
      },
    )
  }

  Column(Modifier.fillMaxSize().background(FlareColors.Canvas)) {
    Column(
      Modifier.weight(1f)
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 24.dp),
    ) {
      Row(
        Modifier.padding(top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        FlareMark(
          Modifier.size(22.dp),
          barColor = { bar -> if (bar == 0) FlareColors.Positive else FlareColors.BorderStrong },
        )
        Text(
          "Portfolio",
          style = MaterialTheme.typography.labelLarge,
          color = FlareColors.TextSecondary,
        )
      }

      Row(
        Modifier.padding(top = 24.dp)
          .clip(RoundedCornerShape(999.dp))
          .background(FlareColors.Warning.copy(alpha = 0.14f))
          .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(FlareColors.Warning))
        Text(
          "STEP 1 OF 2 · BACKUP INCOMPLETE",
          style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
          color = FlareColors.Warning,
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
        color = FlareColors.TextSecondary,
      )

      val cardShape = RoundedCornerShape(16.dp)
      Column(
        Modifier.fillMaxWidth()
          .padding(top = 24.dp, bottom = 20.dp)
          .clip(cardShape)
          .background(FlareColors.Surface)
          .border(BorderStroke(1.dp, FlareColors.BorderSubtle), cardShape)
          .padding(horizontal = 16.dp),
      ) {
        BackupProgressRow(
          title = "Wallet created on this device",
          subtitle = "Encrypted in your hardware vault",
          status = BackupRowStatus.DONE,
        )
        HorizontalDivider(color = FlareColors.BorderSubtle)
        BackupProgressRow(
          title = "Verify recovery phrase",
          subtitle = "Reveal and confirm 3 words to continue",
          status = BackupRowStatus.CURRENT,
        )
        HorizontalDivider(color = FlareColors.BorderSubtle)
        BackupProgressRow(
          title = "Unlock venues",
          subtitle = "Jupiter, Decibel & Hyperliquid addresses",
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
      FlareButton("Resume backup", onResumeBackup, Modifier.fillMaxWidth(), enabled = !working)
      FlareButton(
        "Start over",
        { confirmStartOver = true },
        Modifier.fillMaxWidth(),
        style = FlareButtonStyle.OUTLINE,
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
            FlareIcons.CheckCircle,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = FlareColors.Positive,
          )
        BackupRowStatus.CURRENT ->
          Box(
            Modifier.size(16.dp).border(2.dp, FlareColors.Warning, CircleShape),
            contentAlignment = Alignment.Center,
          ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(FlareColors.Warning))
          }
        BackupRowStatus.PENDING ->
          Box(Modifier.size(16.dp).border(1.5.dp, FlareColors.BorderStrong, CircleShape))
      }
    }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color =
          if (status == BackupRowStatus.PENDING) FlareColors.TextSecondary
          else FlareColors.TextPrimary,
      )
      Text(
        subtitle,
        style = MaterialTheme.typography.bodySmall,
        color =
          if (status == BackupRowStatus.CURRENT) FlareColors.Warning else FlareColors.TextTertiary,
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
  host: FlareAppHost,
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
      FlareSegmentedControl(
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
                .background(if (selected) FlareColors.Elevated else FlareColors.Surface)
                .border(
                  1.dp,
                  if (selected) FlareColors.Positive.copy(alpha = 0.7f)
                  else FlareColors.BorderSubtle,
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
                color = if (selected) FlareColors.TextPrimary else FlareColors.TextSecondary,
              )
            }
          }
        }
        Text(
          "A private key unlocks only the selected venue. Use a recovery phrase for all venues.",
          style = MaterialTheme.typography.bodySmall,
          color = FlareColors.TextTertiary,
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
  val orderedCards = remember(state.venueCards) { orderedPortfolioVenueCards(state.venueCards) }
  val nextSetupVenue =
    remember(orderedCards) {
      orderedCards.firstOrNull { it.setupStatus == VenueSetupStatus.NEEDS_SETUP }
    }

  Column(Modifier.fillMaxSize().background(FlareColors.Canvas)) {
    Row(
      Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 24.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      FlareMark(Modifier.size(24.dp), barColor = { FlareColors.Positive })
      Box(
        Modifier.size(32.dp)
          .clip(CircleShape)
          .background(FlareColors.Elevated)
          .clickable(role = Role.Button, onClickLabel = "Done", onClick = onDone)
          .semantics { contentDescription = "Done" },
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          FlareIcons.Close,
          contentDescription = null,
          modifier = Modifier.size(16.dp),
          tint = FlareColors.TextSecondary,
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
          .background(FlareColors.Positive.copy(alpha = 0.12f))
          .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          FlareIcons.CheckCircle,
          contentDescription = null,
          modifier = Modifier.size(14.dp),
          tint = FlareColors.Positive,
        )
        Text(
          if (imported) "WALLET IMPORTED" else "WALLET BACKED UP",
          style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
          color = FlareColors.Positive,
        )
      }

      Text(
        "Your wallet is ready.",
        Modifier.padding(top = 12.dp),
        style = MaterialTheme.typography.headlineLarge,
      )
      Text(
        "One recovery phrase now powers your addresses across Flare. Here’s where each venue stands:",
        Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = FlareColors.TextSecondary,
      )

      val cardShape = RoundedCornerShape(16.dp)
      Column(
        Modifier.fillMaxWidth()
          .padding(top = 22.dp)
          .clip(cardShape)
          .background(FlareColors.Surface)
          .border(BorderStroke(1.dp, FlareColors.BorderSubtle), cardShape)
          .padding(horizontal = 16.dp),
      ) {
        orderedCards.forEachIndexed { index, card ->
          if (index > 0) {
            HorizontalDivider(color = FlareColors.BorderSubtle)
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
          FlareButton(
            "Retry syncing venues",
            onRetryMissingVenues,
            Modifier.fillMaxWidth(),
            style = FlareButtonStyle.OUTLINE,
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
        FlareButton(
          text =
            if (nextSetupVenue.tradingAccountOpened) "Finish ${nextSetupVenue.displayName} setup"
            else "Set up ${nextSetupVenue.displayName} now",
          onClick = { onSetupVenue(nextSetupVenue.venueId, nextSetupVenue.activeProfileId) },
          modifier = Modifier.fillMaxWidth(),
        )
        FlareButton(
          text = "Go to Portfolio",
          onClick = onDone,
          modifier = Modifier.fillMaxWidth(),
          style = FlareButtonStyle.OUTLINE,
        )
      } else {
        FlareButton("Go to Portfolio", onDone, Modifier.fillMaxWidth())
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
          badgeColor = FlareColors.Positive,
          badgeBg = FlareColors.Positive.copy(alpha = 0.14f),
          detail = "Fund your wallet and trade immediately.",
        )
      VenueSetupStatus.NEEDS_SETUP ->
        ReadinessDisplay(
          badgeText = if (card.tradingAccountOpened) "1 step left" else "Setup needed",
          badgeColor = FlareColors.Warning,
          badgeBg = FlareColors.Warning.copy(alpha = 0.14f),
          detail =
            if (card.tradingAccountOpened) "Trading account open · Enable trading on this phone."
            else "Free 1-step setup · Network fees covered by Flare.",
        )
      VenueSetupStatus.AWAITING_FUNDS ->
        if (card.readyToEnableTrading) {
          ReadinessDisplay(
            badgeText = "Enable trading",
            badgeColor = FlareColors.Positive,
            badgeBg = FlareColors.Positive.copy(alpha = 0.14f),
            detail = "Deposit detected · Ready to enable trading.",
          )
        } else {
          ReadinessDisplay(
            badgeText = "Needs deposit",
            badgeColor = FlareColors.TextSecondary,
            badgeBg = FlareColors.Elevated,
            detail = "Deposit USDC on HyperCore first, then enable trading.",
          )
        }
      VenueSetupStatus.NOT_CONFIGURED ->
        ReadinessDisplay(
          badgeText = "Not synced",
          badgeColor = FlareColors.Warning,
          badgeBg = FlareColors.Warning.copy(alpha = 0.14f),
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
          FlareIcons.CheckCircle,
          contentDescription = null,
          modifier = Modifier.size(16.dp),
          tint = FlareColors.Positive,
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
        color = FlareColors.TextTertiary,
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
      color = FlareColors.TextSecondary,
    )

    card.ownerAddress?.let { address ->
      Text(
        shortAddress(address),
        Modifier.padding(start = 24.dp),
        style = MaterialTheme.typography.labelSmall,
        color = FlareColors.TextTertiary,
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
