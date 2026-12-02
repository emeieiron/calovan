package xyz.mcxross.flare.feature.onboarding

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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import xyz.mcxross.flare.design.ActionNotice
import xyz.mcxross.flare.design.ActionRow
import xyz.mcxross.flare.design.FlareButton
import xyz.mcxross.flare.design.FlareButtonStyle
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareIcons
import xyz.mcxross.flare.design.FlareMark
import xyz.mcxross.flare.design.FlareSheet
import xyz.mcxross.flare.design.IGNITION_REST
import xyz.mcxross.flare.design.LocalVenue
import xyz.mcxross.flare.design.NoticeTone
import xyz.mcxross.flare.design.shortAddress
import xyz.mcxross.flare.di.ReusablePhraseSource

private data class WalletVenueCoverage(
  val id: String,
  val name: String,
  val detail: String,
  val accent: Color,
)

/**
 * Task-first self-custody wallet setup modal entry. Presents one calm, trustworthy security sheet
 * showing what a single on-device recovery phrase unlocks across Flare's venues before stepping
 * into wallet creation or import.
 */
@Composable
internal fun WelcomeScreen(
  intro: Boolean,
  onIntroShown: () -> Unit,
  busy: Boolean,
  onCreate: () -> Unit,
  onImport: () -> Unit,
  onBack: (() -> Unit)?,
  modifier: Modifier = Modifier,
  isMultichainWalletSetup: Boolean = false,
  reusablePhraseSources: List<ReusablePhraseSource> = emptyList(),
  onReusePhrase: ((ReusablePhraseSource) -> Unit)? = null,
  onExplore: (() -> Unit)? = null,
  error: String? = null,
) {
  val venue = LocalVenue.current
  var showPhrasePicker by remember { mutableStateOf(false) }

  LaunchedEffect(intro) { onIntroShown() }

  val isVenueTargeted = onBack != null && !isMultichainWalletSetup
  val eyebrowText =
    if (isVenueTargeted) "SELF-CUSTODY · ${venue.displayName.uppercase()}"
    else "SELF-CUSTODY WALLET"
  val subtitle =
    if (isVenueTargeted) {
      "One recovery phrase unlocks Decibel, Hyperliquid, and Jupiter — starting with ${venue.displayName}."
    } else {
      "One recovery phrase generated on your device unlocks trading across every venue in Flare."
    }
  val hasReusableSources = reusablePhraseSources.isNotEmpty() && onReusePhrase != null
  val venueRows = remember {
    listOf(
      WalletVenueCoverage("decibel", "Decibel", "Aptos · Perps & Spot", FlareColors.Positive),
      WalletVenueCoverage(
        "hyperliquid",
        "Hyperliquid",
        "HyperCore · Perps & Spot",
        FlareColors.IndicatorCyan,
      ),
      WalletVenueCoverage(
        "jupiter",
        "Jupiter",
        "Solana · Perps & Predictions",
        FlareColors.IndicatorOrange,
      ),
    )
  }

  Column(modifier.fillMaxSize().background(FlareColors.Canvas).safeDrawingPadding()) {
    // Dedicated security modal bar: quiet brand mark left, circular close button right.
    Row(
      Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 24.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      FlareMark(Modifier.size(24.dp), glow = { IGNITION_REST })
      Spacer(Modifier.weight(1f))
      if (onBack != null) {
        Box(
          Modifier.size(32.dp)
            .clip(CircleShape)
            .background(FlareColors.Elevated)
            .clickable(
              enabled = !busy,
              role = Role.Button,
              onClickLabel = "Close",
              onClick = onBack,
            )
            .semantics { contentDescription = "Close" },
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
    }

    Column(
      Modifier.weight(1f)
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 24.dp),
    ) {
      Row(
        Modifier.padding(top = 16.dp),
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
          eyebrowText,
          style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
          color = FlareColors.TextTertiary,
          maxLines = 1,
        )
      }

      Text(
        "One wallet.\nEvery venue.",
        Modifier.padding(top = 10.dp),
        style = MaterialTheme.typography.headlineLarge,
        color = FlareColors.TextPrimary,
      )

      Text(
        subtitle,
        Modifier.padding(top = 10.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = FlareColors.TextSecondary,
      )

      val cardShape = RoundedCornerShape(16.dp)
      Column(
        Modifier.fillMaxWidth()
          .padding(top = 28.dp)
          .clip(cardShape)
          .background(FlareColors.Surface)
          .border(1.dp, FlareColors.BorderSubtle, cardShape),
      ) {
        venueRows.forEachIndexed { index, row ->
          val highlighted = isVenueTargeted && row.id.equals(venue.id, ignoreCase = true)
          Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(row.accent))
            Text(
              row.name,
              style = MaterialTheme.typography.titleSmall,
              color = FlareColors.TextPrimary,
            )
            if (highlighted) {
              Box(
                Modifier.clip(CircleShape)
                  .background(FlareColors.PositiveMuted)
                  .padding(horizontal = 7.dp, vertical = 2.dp),
              ) {
                Text(
                  "Next",
                  style = MaterialTheme.typography.labelSmall,
                  color = FlareColors.Positive,
                )
              }
            }
            Spacer(Modifier.weight(1f))
            Text(
              row.detail,
              style = MaterialTheme.typography.labelSmall,
              color = FlareColors.TextSecondary,
              maxLines = 1,
            )
          }
          if (index < venueRows.lastIndex) {
            HorizontalDivider(
              Modifier.padding(start = 35.dp),
              thickness = 1.dp,
              color = FlareColors.BorderSubtle,
            )
          }
        }
      }

      Row(
        Modifier.padding(top = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
      ) {
        Icon(
          FlareIcons.Shield,
          contentDescription = null,
          modifier = Modifier.padding(top = 1.dp).size(14.dp),
          tint = FlareColors.TextTertiary,
        )
        Text(
          "Generated locally on this device. Only you hold your keys — Flare never sees your recovery phrase.",
          style = MaterialTheme.typography.labelSmall,
          color = FlareColors.TextTertiary,
        )
      }

      if (!error.isNullOrBlank()) {
        ActionNotice(error, Modifier.padding(top = 16.dp), NoticeTone.ALERT)
      }
      Spacer(Modifier.height(24.dp))
    }

    // Pinned bottom action dock for thumb-friendly wallet creation or import.
    Column(
      Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 20.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      if (hasReusableSources) {
        val reuseLabel =
          if (reusablePhraseSources.size == 1) {
            "Use ${reusablePhraseSources.first().venueDisplayName} recovery phrase"
          } else {
            "Use existing Flare phrase"
          }
        FlareButton(
          reuseLabel,
          {
            if (reusablePhraseSources.size == 1) onReusePhrase(reusablePhraseSources.first())
            else showPhrasePicker = true
          },
          Modifier.fillMaxWidth(),
          enabled = !busy,
        )
      }
      FlareButton(
        "Create wallet",
        onCreate,
        Modifier.fillMaxWidth(),
        enabled = !busy,
        style = if (hasReusableSources) FlareButtonStyle.OUTLINE else FlareButtonStyle.PRIMARY,
      )
      FlareButton(
        "Import recovery phrase or key",
        onImport,
        Modifier.fillMaxWidth(),
        enabled = !busy,
        style = FlareButtonStyle.OUTLINE,
      )
      if (onExplore != null) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
          TextButton(onClick = onExplore, enabled = !busy) {
            Text(
              "Explore markets",
              style = MaterialTheme.typography.labelLarge,
              color = FlareColors.TextSecondary,
            )
          }
        }
      }
    }
  }

  if (showPhrasePicker && onReusePhrase != null) {
    FlareSheet(
      onDismiss = { showPhrasePicker = false },
      title = "Choose recovery phrase",
    ) {
      Column(Modifier.padding(bottom = 16.dp)) {
        Text(
          "Derive your ${venue.chain.name} wallet from a recovery phrase already secured on this device.",
          style = MaterialTheme.typography.bodyMedium,
          color = FlareColors.TextSecondary,
          modifier = Modifier.padding(bottom = 12.dp),
        )
        reusablePhraseSources.forEach { source ->
          ActionRow(
            title = "${source.venueDisplayName} wallet",
            subtitle = shortAddress(source.ownerAddress),
            onClick = {
              showPhrasePicker = false
              onReusePhrase(source)
            },
            enabled = !busy,
          )
        }
      }
    }
  }
}
