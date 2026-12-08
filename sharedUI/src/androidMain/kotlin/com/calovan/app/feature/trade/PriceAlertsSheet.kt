package com.calovan.app.feature.trade

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.calovan.app.data.formatPrice
import com.calovan.app.data.formatRelativeTime
import com.calovan.app.design.CalovanButton
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanSheet
import com.calovan.app.design.CalovanTextField
import com.calovan.app.design.rememberNotificationPermissionRequester
import com.calovan.app.store.PriceAlertEntity

@Composable
internal fun PriceAlertsSheet(
  currentMarketId: String,
  symbol: String,
  markPrice: Double,
  priceDecimals: Int,
  initialPrice: Double?,
  inLiveRoom: Boolean,
  alerts: List<PriceAlertEntity>,
  activeAlerts: List<PriceAlertEntity>,
  maxActiveAlerts: Int,
  alertBusy: Boolean,
  alertError: String?,
  alertCreatedSeq: Long,
  onClearError: () -> Unit,
  onCreateAlert: (targetPrice: Double, notifyRoom: Boolean) -> Unit,
  onDeleteAlert: (alertId: String) -> Unit,
  onDismiss: () -> Unit,
) {
  val requestNotificationPermission = rememberNotificationPermissionRequester()
  var priceInput by
    remember(initialPrice, symbol) {
      mutableStateOf(
        formatEditablePrice(initialPrice ?: markPrice, priceDecimals),
      )
    }
  var notifyRoom by remember(inLiveRoom) { mutableStateOf(inLiveRoom) }
  val initialSeq = remember { alertCreatedSeq }
  LaunchedEffect(alertCreatedSeq) {
    if (alertCreatedSeq > initialSeq) {
      onDismiss()
    }
  }
  val activeCount = activeAlerts.size
  val atLimit = activeCount >= maxActiveAlerts
  val otherActiveAlerts =
    remember(activeAlerts, currentMarketId) {
      activeAlerts.filter { it.marketId != currentMarketId }
    }
  val parsedTarget = priceInput.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
  val directionHint =
    when {
      parsedTarget == null || markPrice <= 0.0 -> null
      parsedTarget >= markPrice ->
        "Triggers when $symbol crosses above ${formatPrice(parsedTarget)}"
      else -> "Triggers when $symbol crosses below ${formatPrice(parsedTarget)}"
    }

  CalovanSheet(title = "$symbol alerts", onDismiss = onDismiss) {
    Column(
      Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "$activeCount / $maxActiveAlerts active alerts",
          style = MaterialTheme.typography.labelMedium,
          color = if (atLimit) CalovanColors.Warning else CalovanColors.TextSecondary,
          fontWeight = FontWeight.Medium,
        )
        if (atLimit) {
          Text(
            text = "Limit reached",
            style = MaterialTheme.typography.labelSmall,
            color = CalovanColors.Warning,
          )
        }
      }
      CalovanTextField(
        value = priceInput,
        onValueChange = { next ->
          onClearError()
          val filtered = next.filter { it.isDigit() || it == '.' }
          val dot = filtered.indexOf('.')
          priceInput =
            if (dot < 0) filtered
            else filtered.take(dot + 1) + filtered.drop(dot + 1).replace(".", "")
        },
        label = "Target price (USD)",
        modifier = Modifier.fillMaxWidth(),
      )
      if (directionHint != null) {
        Text(
          text = directionHint,
          style = MaterialTheme.typography.labelSmall,
          color = CalovanColors.TextSecondary,
        )
      }
      val displayError =
        alertError
          ?: if (atLimit) {
            "You can keep up to $maxActiveAlerts active alerts at a time. Remove one to add another."
          } else {
            null
          }
      if (displayError != null) {
        Text(
          text = displayError,
          style = MaterialTheme.typography.labelSmall,
          color = if (alertError != null) CalovanColors.Negative else CalovanColors.Warning,
        )
      }
      if (inLiveRoom) {
        Row(
          Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(Modifier.weight(1f)) {
            Text("Notify live room", style = MaterialTheme.typography.bodyMedium)
            Text(
              "Broadcast a banner to the room when triggered",
              style = MaterialTheme.typography.labelSmall,
              color = CalovanColors.TextSecondary,
            )
          }
          Switch(
            checked = notifyRoom,
            onCheckedChange = { notifyRoom = it },
            colors = SwitchDefaults.colors(checkedTrackColor = CalovanColors.Positive),
          )
        }
      }
      CalovanButton(
        text = if (alertBusy) "Saving alert..." else "Set alert",
        enabled = parsedTarget != null && !atLimit && !alertBusy,
        onClick = {
          val target = parsedTarget ?: return@CalovanButton
          requestNotificationPermission()
          onCreateAlert(target, notifyRoom && inLiveRoom)
        },
        modifier = Modifier.fillMaxWidth(),
      )

      if (alerts.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        HorizontalDivider(color = CalovanColors.BorderSubtle)
        Text(
          text = "Saved for $symbol",
          style = MaterialTheme.typography.labelMedium,
          color = CalovanColors.TextSecondary,
        )
        alerts.forEach { alert ->
          AlertRowItem(alert = alert, showSymbol = false, onDelete = { onDeleteAlert(alert.id) })
          HorizontalDivider(color = CalovanColors.BorderSubtle)
        }
      }

      if (otherActiveAlerts.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        Text(
          text = "Active on other markets",
          style = MaterialTheme.typography.labelMedium,
          color = CalovanColors.TextSecondary,
        )
        otherActiveAlerts.forEach { alert ->
          AlertRowItem(alert = alert, showSymbol = true, onDelete = { onDeleteAlert(alert.id) })
          HorizontalDivider(color = CalovanColors.BorderSubtle)
        }
      }
    }
  }
}

@Composable
private fun AlertRowItem(
  alert: PriceAlertEntity,
  showSymbol: Boolean,
  onDelete: () -> Unit,
) {
  val isAbove = alert.direction.equals("ABOVE", ignoreCase = true)
  val triggeredAtMs = alert.triggeredAtMs
  val statusLabel =
    when {
      !alert.enabled && triggeredAtMs != null -> "Triggered ${formatRelativeTime(triggeredAtMs)}"
      !alert.enabled -> "Paused"
      alert.notifyRoom -> "Active · notifies room"
      else -> "Active"
    }
  val titlePrefix = if (showSymbol) "${alert.symbol} · " else ""
  Row(
    Modifier.fillMaxWidth().padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Box(
      Modifier.clip(CircleShape)
        .background(CalovanColors.Elevated)
        .border(
          1.dp,
          if (alert.enabled) CalovanColors.IndicatorOrange.copy(alpha = 0.55f)
          else CalovanColors.BorderSubtle,
          CircleShape,
        )
        .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
      Text(
        text = if (isAbove) "Above" else "Below",
        style = MaterialTheme.typography.labelSmall,
        color = if (alert.enabled) CalovanColors.IndicatorOrange else CalovanColors.TextTertiary,
        fontWeight = FontWeight.Medium,
      )
    }
    Column(Modifier.weight(1f)) {
      Text(
        text = "$titlePrefix${formatPrice(alert.targetPrice)}",
        style = MaterialTheme.typography.bodyMedium,
        color = if (alert.enabled) CalovanColors.TextPrimary else CalovanColors.TextSecondary,
      )
      Text(
        text = statusLabel,
        style = MaterialTheme.typography.labelSmall,
        color = CalovanColors.TextTertiary,
      )
    }
    IconButton(
      onClick = onDelete,
      modifier = Modifier.size(36.dp),
    ) {
      Icon(
        CalovanIcons.Close,
        contentDescription = "Delete alert",
        modifier = Modifier.size(16.dp),
        tint = CalovanColors.TextSecondary,
      )
    }
  }
}
