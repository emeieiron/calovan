package com.calovan.app.feature.trade

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.calovan.app.data.MarketQuote
import com.calovan.app.design.AssetIcon
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanRadius
import com.calovan.app.design.resolveMarketIdentity
import kotlin.math.truncate

@Composable
internal fun SideToken(
  isSpot: Boolean,
  isBuy: Boolean,
  style: androidx.compose.ui.text.TextStyle,
  onClick: () -> Unit,
) {
  val label = if (isSpot) (if (isBuy) "Buy" else "Sell") else (if (isBuy) "long" else "short")
  Box(
    modifier =
      Modifier.clip(RoundedCornerShape(CalovanRadius.Sm))
        .background(CalovanColors.Elevated)
        .semantics {
          contentDescription =
            if (isSpot) "$label. Tap to switch between buy and sell"
            else "$label position. Tap to switch between long and short"
        }
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 2.dp),
  ) {
    Text(
      text = label,
      style = style,
      color = if (isBuy) CalovanColors.Positive else CalovanColors.Negative,
    )
  }
}

@Composable
internal fun MarketToken(
  quote: MarketQuote,
  asset: com.calovan.app.data.AssetMetadata?,
  style: androidx.compose.ui.text.TextStyle,
  onClick: () -> Unit,
) {
  val identity = remember(quote.market, asset) { resolveMarketIdentity(quote.market, asset) }
  Row(
    modifier =
      Modifier.clip(RoundedCornerShape(CalovanRadius.Sm))
        .background(CalovanColors.Elevated)
        .semantics { contentDescription = "Open full ${quote.market.symbol} trade screen" }
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    AssetIcon(asset = identity, size = 24.dp)
    Text(text = quote.market.symbol, style = style, color = CalovanColors.TextPrimary)
  }
}

@Composable
internal fun VenueToken(
  venueName: String,
  style: androidx.compose.ui.text.TextStyle,
  onClick: () -> Unit,
) {
  Row(
    modifier =
      Modifier.clip(RoundedCornerShape(CalovanRadius.Sm))
        .background(CalovanColors.Elevated)
        .semantics { contentDescription = "Exchange $venueName. Tap to switch exchange" }
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(text = venueName, style = style, color = CalovanColors.TextPrimary)
    Icon(
      imageVector = CalovanIcons.ChevronDown,
      contentDescription = null,
      tint = CalovanColors.TextSecondary,
      modifier = Modifier.size(14.dp),
    )
  }
}

@Composable
internal fun AmountToken(
  value: TextFieldValue,
  focused: Boolean,
  enabled: Boolean,
  style: androidx.compose.ui.text.TextStyle,
  focusRequester: FocusRequester,
  onValueChange: (TextFieldValue) -> Unit,
  onFocusChange: (Boolean) -> Unit,
) {
  Row(
    modifier =
      Modifier.clip(RoundedCornerShape(CalovanRadius.Sm))
        .background(if (focused) CalovanColors.BorderDefault else CalovanColors.Elevated)
        .clickable(enabled = enabled) { focusRequester.requestFocus() }
        .padding(horizontal = 10.dp, vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text("$", style = style, color = CalovanColors.TextTertiary)
    Spacer(Modifier.width(2.dp))
    BasicTextField(
      value = value,
      onValueChange = onValueChange,
      enabled = enabled,
      singleLine = true,
      textStyle = style.copy(color = CalovanColors.TextPrimary),
      cursorBrush = SolidColor(CalovanColors.Positive),
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
      modifier =
        Modifier.focusRequester(focusRequester)
          .onFocusChanged { onFocusChange(it.isFocused) }
          .width(IntrinsicSize.Min)
          .widthIn(min = 24.dp, max = 140.dp)
          .semantics { contentDescription = "Amount, ${value.text} dollars" },
      decorationBox = { inner ->
        if (value.text.isEmpty()) {
          Text("0", style = style, color = CalovanColors.TextTertiary)
        }
        inner()
      },
    )
  }
}

@Composable
internal fun LeverageToken(
  leverage: Int,
  maxLeverage: Int,
  fixed: Boolean,
  style: androidx.compose.ui.text.TextStyle,
  onSelect: (Int) -> Unit,
) {
  val stops = remember(maxLeverage) { intentLeverageStops(maxLeverage) }
  var menuExpanded by remember { mutableStateOf(false) }
  val density = LocalDensity.current
  val stepPx = with(density) { 18.dp.toPx() }
  val latestLeverage by rememberUpdatedState(leverage)
  val latestOnSelect by rememberUpdatedState(onSelect)

  Box {
    var dragAccum by remember { mutableFloatStateOf(0f) }
    var scrubStartIndex by remember { mutableStateOf<Int?>(null) }
    Row(
      modifier =
        Modifier.clip(RoundedCornerShape(CalovanRadius.Sm))
          .background(CalovanColors.Elevated)
          .semantics {
            contentDescription =
              if (fixed) "Leverage ${leverage}x, locked to open position"
              else "Leverage ${leverage}x. Tap or drag vertically to adjust"
          }
          .then(
            if (fixed) {
              Modifier
            } else {
              Modifier.clickable(role = Role.Button) { menuExpanded = true }
                .pointerInput(stops) {
                  detectVerticalDragGestures(
                    onDragStart = {
                      dragAccum = 0f
                      scrubStartIndex = stops.indexOfLast { it <= latestLeverage }.coerceAtLeast(0)
                    },
                    onVerticalDrag = { change, dragAmount ->
                      change.consume()
                      dragAccum += dragAmount
                      val startIdx = scrubStartIndex ?: return@detectVerticalDragGestures
                      val steps = truncate(-dragAccum / stepPx).toInt()
                      val targetIdx = (startIdx + steps).coerceIn(0, stops.lastIndex)
                      val next = stops[targetIdx]
                      if (next != latestLeverage) {
                        latestOnSelect(next)
                      }
                    },
                    onDragEnd = { scrubStartIndex = null },
                    onDragCancel = { scrubStartIndex = null },
                  )
                }
            },
          )
          .padding(horizontal = 10.dp, vertical = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text(text = "${leverage}×", style = style, color = CalovanColors.TextPrimary)
      if (!fixed) {
        Icon(
          imageVector = CalovanIcons.ChevronUpDown,
          contentDescription = null,
          tint = CalovanColors.TextTertiary,
          modifier = Modifier.size(14.dp),
        )
      }
    }

    if (!fixed) {
      DropdownMenu(
        expanded = menuExpanded,
        onDismissRequest = { menuExpanded = false },
        containerColor = CalovanColors.Surface,
        shape = RoundedCornerShape(CalovanRadius.Md),
        border = BorderStroke(1.dp, CalovanColors.BorderSubtle),
      ) {
        stops.asReversed().forEach { stop ->
          val selected = stop == leverage
          DropdownMenuItem(
            text = {
              Text(
                text = "${stop}×",
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = if (selected) CalovanColors.TextPrimary else CalovanColors.TextSecondary,
              )
            },
            trailingIcon =
              if (selected) {
                {
                  Icon(
                    imageVector = CalovanIcons.Check,
                    contentDescription = null,
                    tint = CalovanColors.Positive,
                    modifier = Modifier.size(16.dp),
                  )
                }
              } else {
                null
              },
            onClick = {
              menuExpanded = false
              onSelect(stop)
            },
          )
        }
      }
    }
  }
}

@Composable
internal fun AmountShortcutRow(
  availableQuote: Double?,
  onSelectAmount: (Double) -> Unit,
  onDone: () -> Unit,
) {
  val shortcuts =
    remember(availableQuote) {
      val avail =
        availableQuote?.takeIf { it.isFinite() && it > 0.0 } ?: return@remember emptyList()
      listOf("25%" to avail * 0.25, "50%" to avail * 0.50, "Max" to avail * 0.98)
    }
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    shortcuts.forEach { (label, value) ->
      Box(
        modifier =
          Modifier.height(32.dp)
            .clip(CircleShape)
            .background(CalovanColors.Elevated)
            .clickable(role = Role.Button) { onSelectAmount(value) }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = label,
          style = MaterialTheme.typography.labelMedium,
          color = CalovanColors.TextPrimary,
        )
      }
    }
    Spacer(Modifier.weight(1f))
    Text(
      text = "Done",
      style = MaterialTheme.typography.labelLarge,
      color = CalovanColors.TextPrimary,
      modifier =
        Modifier.clip(CircleShape)
          .clickable(role = Role.Button, onClick = onDone)
          .padding(horizontal = 10.dp, vertical = 6.dp),
    )
  }
}
