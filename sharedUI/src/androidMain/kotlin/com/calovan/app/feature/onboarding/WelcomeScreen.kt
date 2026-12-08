package com.calovan.app.feature.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import com.calovan.app.design.ActionNotice
import com.calovan.app.design.ActionRow
import com.calovan.app.design.CalovanButton
import com.calovan.app.design.CalovanButtonStyle
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanMark
import com.calovan.app.design.CalovanRadius
import com.calovan.app.design.CalovanSheet
import com.calovan.app.design.IGNITION_REST
import com.calovan.app.design.LocalVenue
import com.calovan.app.design.NoticeTone
import com.calovan.app.design.shortAddress
import com.calovan.app.di.ReusablePhraseSource

internal data class WalletIntroVenueRow(
  val id: String,
  val name: String,
  val subtitle: String? = null,
  val trailing: String,
  val accent: Color,
  val highlightedBadge: String? = null,
  val trailingIsPill: Boolean = false,
  val trailingAccent: Boolean = false,
)

/**
 * Shared self-custody wallet intro surface used by both the modal onboarding welcome step and the
 * inline Portfolio zero-wallet empty state.
 */
@Composable
internal fun WalletIntroSurface(
  venueRows: List<WalletIntroVenueRow>,
  modifier: Modifier = Modifier,
  error: String? = null,
  eyebrow: String? = null,
  eyebrowColor: Color = CalovanColors.TextTertiary,
  subtitle: String? = null,
  topBar: @Composable () -> Unit,
  actions: @Composable ColumnScope.() -> Unit,
) {
  Column(modifier.fillMaxSize().background(CalovanColors.Canvas)) {
    topBar()

    Column(
      Modifier.weight(1f)
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 24.dp),
    ) {
      if (eyebrow != null) {
        Row(
          Modifier.padding(top = 16.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            CalovanIcons.Shield,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = CalovanColors.Positive,
          )
          Text(
            eyebrow,
            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
            color = eyebrowColor,
            maxLines = 1,
          )
        }
      }

      Text(
        "One wallet.\nEvery venue.",
        Modifier.padding(top = if (eyebrow == null) 40.dp else 10.dp),
        style = MaterialTheme.typography.headlineLarge,
        color = CalovanColors.TextPrimary,
      )

      if (subtitle != null) {
        Text(
          subtitle,
          Modifier.padding(top = 10.dp),
          style = MaterialTheme.typography.bodyMedium,
          color = CalovanColors.TextSecondary,
        )
      }

      if (venueRows.isNotEmpty()) {
        val cardShape = RoundedCornerShape(CalovanRadius.Md)
        Column(
          Modifier.fillMaxWidth()
            .padding(top = if (subtitle == null) 56.dp else 24.dp)
            .clip(cardShape)
            .background(CalovanColors.Surface)
            .border(BorderStroke(1.dp, CalovanColors.BorderSubtle), cardShape),
        ) {
          venueRows.forEachIndexed { index, row ->
            Row(
              Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Box(Modifier.size(7.dp).clip(CircleShape).background(row.accent))
              Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Text(
                    row.name,
                    style =
                      if (row.subtitle != null) MaterialTheme.typography.labelLarge
                      else MaterialTheme.typography.titleSmall,
                    color = CalovanColors.TextPrimary,
                  )
                  row.highlightedBadge?.let { badge ->
                    Box(
                      Modifier.clip(CircleShape)
                        .background(CalovanColors.PositiveMuted)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                      Text(
                        badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = CalovanColors.Positive,
                      )
                    }
                  }
                }
                row.subtitle?.let { sub ->
                  Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = CalovanColors.TextTertiary,
                  )
                }
              }
              if (row.trailingIsPill) {
                Box(
                  Modifier.clip(RoundedCornerShape(999.dp))
                    .background(
                      if (row.trailingAccent) CalovanColors.Positive.copy(alpha = 0.12f)
                      else CalovanColors.Elevated,
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                  Text(
                    row.trailing,
                    style = MaterialTheme.typography.labelSmall,
                    color =
                      if (row.trailingAccent) CalovanColors.Positive else CalovanColors.TextSecondary,
                  )
                }
              } else {
                Text(
                  row.trailing,
                  style = MaterialTheme.typography.labelSmall,
                  color = CalovanColors.TextSecondary,
                  maxLines = 1,
                )
              }
            }
            if (index < venueRows.lastIndex) {
              HorizontalDivider(
                Modifier.padding(start = if (row.subtitle != null) 16.dp else 35.dp),
                thickness = 1.dp,
                color = CalovanColors.BorderSubtle,
              )
            }
          }
        }
      }

      Row(
        Modifier.padding(top = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
      ) {
        Icon(
          CalovanIcons.Shield,
          contentDescription = null,
          modifier = Modifier.padding(top = 1.dp).size(14.dp),
          tint = CalovanColors.TextTertiary,
        )
        Text(
          "Generated locally on this device. Only you hold your keys — Calovan never sees your recovery phrase.",
          style = MaterialTheme.typography.labelSmall,
          color = CalovanColors.TextTertiary,
        )
      }

      if (!error.isNullOrBlank()) {
        ActionNotice(error, Modifier.padding(top = 16.dp), NoticeTone.ALERT)
      }
      Spacer(Modifier.height(20.dp))
    }

    Column(
      Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 18.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
      content = actions,
    )
  }
}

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
  error: String? = null,
) {
  val venue = LocalVenue.current
  var showPhrasePicker by remember { mutableStateOf(false) }

  LaunchedEffect(intro) { onIntroShown() }

  val isVenueTargeted = onBack != null && !isMultichainWalletSetup
  val hasReusableSources = reusablePhraseSources.isNotEmpty() && onReusePhrase != null
  val venueRows =
    remember(isVenueTargeted, venue.id) {
      listOf(
          Triple("decibel", "Decibel", "Aptos · Perps & Spot") to CalovanColors.Info,
          Triple("hyperliquid", "Hyperliquid", "HyperCore · Perps & Spot") to
            CalovanColors.IndicatorCyan,
          Triple("jupiter", "Jupiter", "Solana · Perps & Predictions") to CalovanColors.Positive,
          Triple("phoenix", "Phoenix", "Solana · Orderbook Perps") to CalovanColors.IndicatorOrange,
        )
        .map { (info, accent) ->
          WalletIntroVenueRow(
            id = info.first,
            name = info.second,
            trailing = info.third,
            accent = accent,
            highlightedBadge =
              if (isVenueTargeted && info.first.equals(venue.id, ignoreCase = true)) "Next"
              else null,
          )
        }
    }

  WalletIntroSurface(
    eyebrow =
      if (isVenueTargeted) "SELF-CUSTODY · ${venue.displayName.uppercase()}"
      else "SELF-CUSTODY WALLET",
    eyebrowColor = CalovanColors.TextTertiary,
    subtitle =
      if (isVenueTargeted) {
        "One recovery phrase unlocks Decibel, Hyperliquid, Jupiter, and Phoenix — starting with ${venue.displayName}."
      } else {
        "One recovery phrase generated on your device unlocks trading across every venue in Calovan."
      },
    venueRows = venueRows,
    modifier = modifier.safeDrawingPadding(),
    error = error,
    topBar = {
      Row(
        Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        CalovanMark(Modifier.size(24.dp), glow = { IGNITION_REST })
        Spacer(Modifier.weight(1f))
        if (onBack != null) {
          Box(
            Modifier.size(32.dp)
              .clip(CircleShape)
              .background(CalovanColors.Elevated)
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
              CalovanIcons.Close,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
              tint = CalovanColors.TextSecondary,
            )
          }
        }
      }
    },
  ) {
    if (hasReusableSources) {
      val reuseLabel =
        if (reusablePhraseSources.size == 1) {
          "Use ${reusablePhraseSources.first().venueDisplayName} recovery phrase"
        } else {
          "Use existing Calovan phrase"
        }
      CalovanButton(
        reuseLabel,
        {
          if (reusablePhraseSources.size == 1) onReusePhrase(reusablePhraseSources.first())
          else showPhrasePicker = true
        },
        Modifier.fillMaxWidth(),
        enabled = !busy,
      )
    }
    CalovanButton(
      "Create wallet",
      onCreate,
      Modifier.fillMaxWidth(),
      enabled = !busy,
      style = if (hasReusableSources) CalovanButtonStyle.OUTLINE else CalovanButtonStyle.PRIMARY,
    )
    CalovanButton(
      "Import recovery phrase or key",
      onImport,
      Modifier.fillMaxWidth(),
      enabled = !busy,
      style = CalovanButtonStyle.OUTLINE,
    )
  }

  if (showPhrasePicker && onReusePhrase != null) {
    CalovanSheet(
      onDismiss = { showPhrasePicker = false },
      title = "Choose recovery phrase",
    ) {
      Column(Modifier.padding(bottom = 16.dp)) {
        Text(
          "Derive your ${venue.chain.name} wallet from a recovery phrase already secured on this device.",
          style = MaterialTheme.typography.bodyMedium,
          color = CalovanColors.TextSecondary,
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
