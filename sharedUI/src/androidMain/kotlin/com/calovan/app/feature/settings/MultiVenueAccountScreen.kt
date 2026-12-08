package com.calovan.app.feature.settings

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
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.calovan.app.data.formatBalance
import com.calovan.app.design.ActionRow
import com.calovan.app.design.BackBar
import com.calovan.app.design.CalovanButton
import com.calovan.app.design.CalovanButtonStyle
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanTopBar
import com.calovan.app.design.shortAddress
import com.calovan.app.di.VenueSetupStatus
import com.calovan.app.di.VenueSummary

@Composable
fun MultiVenueAccountScreen(
  summaries: List<VenueSummary>,
  onOpenSettings: () -> Unit,
  onWithdrawVenue: (venueId: String) -> Unit,
  onReceiveVenue: (venueId: String) -> Unit,
  onTopUpTradingAccount: (venueId: String) -> Unit,
  onSetupVenue: (venueId: String) -> Unit,
  modifier: Modifier = Modifier,
  onBack: (() -> Unit)? = null,
) {
  Column(modifier = modifier.fillMaxSize().background(CalovanColors.Canvas)) {
    if (onBack != null) {
      BackBar(
        title = "Accounts",
        onBack = onBack,
        action = {
          IconButton(
            onClick = onOpenSettings,
            modifier = Modifier.size(48.dp).semantics { contentDescription = "Settings" },
          ) {
            Icon(CalovanIcons.Settings, null, tint = CalovanColors.TextPrimary)
          }
        },
      )
    }
    Column(
      modifier =
        Modifier.weight(1f)
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 24.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      if (onBack == null) {
        CalovanTopBar(
          title = "Accounts",
          action = {
            IconButton(
              onClick = onOpenSettings,
              modifier = Modifier.size(48.dp).semantics { contentDescription = "Settings" },
            ) {
              Icon(CalovanIcons.Settings, null, tint = CalovanColors.TextPrimary)
            }
          },
        )
      }

      Text(
        text = "Self-custody wallets & trading accounts across venues.",
        style = MaterialTheme.typography.bodySmall,
        color = CalovanColors.TextSecondary,
      )

      summaries.forEach { summary ->
        VenueCustodyCard(
          summary = summary,
          onReceive = { onReceiveVenue(summary.venueId) },
          onTopUp = { onTopUpTradingAccount(summary.venueId) },
          onWithdraw = { onWithdrawVenue(summary.venueId) },
          onSetup = { onSetupVenue(summary.venueId) },
        )
      }

      ActionRow(
        title = "Settings",
        subtitle = "Default venue, enabled exchanges, slippage & Jev AI",
        onClick = onOpenSettings,
      )

      Spacer(Modifier.height(16.dp))
    }
  }
}

@Composable
private fun VenueCustodyCard(
  summary: VenueSummary,
  onReceive: () -> Unit,
  onTopUp: () -> Unit,
  onWithdraw: () -> Unit,
  onSetup: () -> Unit,
) {
  val descriptor = summary.descriptor
  val dotColor =
    when (summary.setupStatus) {
      VenueSetupStatus.READY -> CalovanColors.Positive
      VenueSetupStatus.AWAITING_FUNDS,
      VenueSetupStatus.NEEDS_SETUP -> CalovanColors.Warning
      VenueSetupStatus.NOT_CONFIGURED -> CalovanColors.TextTertiary
    }
  val statusText =
    when (summary.setupStatus) {
      VenueSetupStatus.READY -> summary.accountValueUsd?.let(::formatBalance) ?: "Ready"
      VenueSetupStatus.AWAITING_FUNDS ->
        when (descriptor.id) {
          "hyperliquid" -> "Deposit ≥ $5 USDC to activate"
          "phoenix" -> "Activate code or deposit USDC"
          else -> "Awaiting funds"
        }
      VenueSetupStatus.NEEDS_SETUP ->
        if (descriptor.setup.openTradingAccount) "Smart account setup pending" else "Setup pending"
      VenueSetupStatus.NOT_CONFIGURED -> "Not set up"
    }
  val shape = RoundedCornerShape(16.dp)
  Column(
    modifier =
      Modifier.fillMaxWidth()
        .clip(shape)
        .background(CalovanColors.Surface)
        .border(BorderStroke(1.dp, CalovanColors.BorderSubtle), shape)
        .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
          Text(descriptor.displayName, style = MaterialTheme.typography.titleMedium)
          Text(
            descriptor.chainSubtitle,
            style = MaterialTheme.typography.labelSmall,
            color = CalovanColors.TextTertiary,
          )
        }
        summary.ownerAddress?.let { owner ->
          Text(
            "Main wallet: ${shortAddress(owner)}",
            style = MaterialTheme.typography.bodySmall,
            color = CalovanColors.TextSecondary,
          )
        }
        if (
          descriptor.setup.openTradingAccount &&
            summary.selectedSubaccount != null &&
            summary.selectedSubaccount != summary.ownerAddress
        ) {
          Text(
            "Trading account: ${shortAddress(summary.selectedSubaccount!!)}",
            style = MaterialTheme.typography.bodySmall,
            color = CalovanColors.TextSecondary,
          )
        }
      }
      Text(
        text = statusText,
        style = MaterialTheme.typography.labelMedium,
        color =
          if (summary.setupStatus == VenueSetupStatus.READY) CalovanColors.TextPrimary
          else CalovanColors.Warning,
      )
    }

    if (summary.hasWallet) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Box(
          modifier =
            Modifier.clip(RoundedCornerShape(999.dp))
              .background(CalovanColors.Elevated)
              .clickable(onClick = onReceive)
              .padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
          Text(
            "Receive",
            style = MaterialTheme.typography.labelMedium,
            color = CalovanColors.TextPrimary,
          )
        }
        if (summary.setupStatus == VenueSetupStatus.NEEDS_SETUP) {
          Box(
            modifier =
              Modifier.clip(RoundedCornerShape(999.dp))
                .background(CalovanColors.Positive.copy(alpha = 0.14f))
                .clickable(onClick = onSetup)
                .padding(horizontal = 12.dp, vertical = 7.dp),
          ) {
            Text(
              "Finish setup",
              style = MaterialTheme.typography.labelMedium,
              color = CalovanColors.Positive,
            )
          }
        } else if (descriptor.capabilities.inAppDeposit) {
          Box(
            modifier =
              Modifier.clip(RoundedCornerShape(999.dp))
                .background(CalovanColors.Positive.copy(alpha = 0.14f))
                .clickable(onClick = onTopUp)
                .padding(horizontal = 12.dp, vertical = 7.dp),
          ) {
            Text(
              "Top up trading account",
              style = MaterialTheme.typography.labelMedium,
              color = CalovanColors.Positive,
            )
          }
        }
        Spacer(Modifier.weight(1f))
        if (descriptor.withdrawal != null) {
          Text(
            text = "Withdraw",
            style = MaterialTheme.typography.labelMedium,
            color = CalovanColors.TextSecondary,
            modifier =
              Modifier.clickable(onClick = onWithdraw).padding(horizontal = 6.dp, vertical = 6.dp),
          )
        }
      }
    } else {
      CalovanButton(
        text = "Set up ${descriptor.displayName} wallet",
        onClick = onSetup,
        modifier = Modifier.fillMaxWidth(),
        style = CalovanButtonStyle.OUTLINE,
      )
    }
  }
}
