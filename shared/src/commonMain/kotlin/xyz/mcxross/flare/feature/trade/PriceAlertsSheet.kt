package xyz.mcxross.flare.feature.trade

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import xyz.mcxross.flare.data.formatPrice
import xyz.mcxross.flare.data.formatRelativeTime
import xyz.mcxross.flare.design.FlareButton
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareIcons
import xyz.mcxross.flare.design.FlareSheet
import xyz.mcxross.flare.design.FlareTextField
import xyz.mcxross.flare.design.rememberNotificationPermissionRequester
import xyz.mcxross.flare.store.PriceAlertEntity

@Composable
internal fun PriceAlertsSheet(
  symbol: String,
  markPrice: Double,
  priceDecimals: Int,
  initialPrice: Double?,
  inLiveRoom: Boolean,
  alerts: List<PriceAlertEntity>,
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
  val parsedTarget = priceInput.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
  val directionHint =
    when {
      parsedTarget == null || markPrice <= 0.0 -> null
      parsedTarget >= markPrice ->
        "Triggers when $symbol crosses above ${formatPrice(parsedTarget)}"
      else -> "Triggers when $symbol crosses below ${formatPrice(parsedTarget)}"
    }

  FlareSheet(title = "$symbol alerts", onDismiss = onDismiss) {
    Column(
      Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      FlareTextField(
        value = priceInput,
        onValueChange = { next ->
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
          color = FlareColors.TextSecondary,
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
              color = FlareColors.TextSecondary,
            )
          }
          Switch(
            checked = notifyRoom,
            onCheckedChange = { notifyRoom = it },
            colors = SwitchDefaults.colors(checkedTrackColor = FlareColors.Positive),
          )
        }
      }
      FlareButton(
        text = "Set alert",
        enabled = parsedTarget != null,
        onClick = {
          val target = parsedTarget ?: return@FlareButton
          requestNotificationPermission()
          onCreateAlert(target, notifyRoom && inLiveRoom)
          onDismiss()
        },
        modifier = Modifier.fillMaxWidth(),
      )

      if (alerts.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        HorizontalDivider(color = FlareColors.BorderSubtle)
        Text(
          text = "Saved for $symbol",
          style = MaterialTheme.typography.labelMedium,
          color = FlareColors.TextSecondary,
        )
        alerts.forEach { alert ->
          val isAbove = alert.direction.equals("ABOVE", ignoreCase = true)
          val statusLabel =
            when {
              !alert.enabled && alert.triggeredAtMs != null ->
                "Triggered ${formatRelativeTime(alert.triggeredAtMs)}"
              !alert.enabled -> "Paused"
              alert.notifyRoom -> "Active · notifies room"
              else -> "Active"
            }
          Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Box(
              Modifier.clip(CircleShape)
                .background(FlareColors.Elevated)
                .border(
                  1.dp,
                  if (alert.enabled) FlareColors.IndicatorOrange.copy(alpha = 0.55f)
                  else FlareColors.BorderSubtle,
                  CircleShape,
                )
                .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
              Text(
                text = if (isAbove) "Above" else "Below",
                style = MaterialTheme.typography.labelSmall,
                color =
                  if (alert.enabled) FlareColors.IndicatorOrange else FlareColors.TextTertiary,
                fontWeight = FontWeight.Medium,
              )
            }
            Column(Modifier.weight(1f)) {
              Text(
                text = formatPrice(alert.targetPrice),
                style = MaterialTheme.typography.bodyMedium,
                color = if (alert.enabled) FlareColors.TextPrimary else FlareColors.TextSecondary,
              )
              Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelSmall,
                color = FlareColors.TextTertiary,
              )
            }
            IconButton(
              onClick = { onDeleteAlert(alert.id) },
              modifier = Modifier.size(36.dp),
            ) {
              Icon(
                FlareIcons.Close,
                contentDescription = "Delete alert",
                modifier = Modifier.size(16.dp),
                tint = FlareColors.TextSecondary,
              )
            }
          }
          HorizontalDivider(color = FlareColors.BorderSubtle)
        }
      }
    }
  }
}
