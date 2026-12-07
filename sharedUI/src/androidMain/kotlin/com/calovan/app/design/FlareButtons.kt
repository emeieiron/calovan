package com.calovan.app.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.valentinilk.shimmer.shimmer

enum class FlareButtonStyle {
  PRIMARY,
  OUTLINE,
  BUY,
  SELL,
  /** Filled red, for the confirming step of an action that can't be undone. */
  DESTRUCTIVE,
}

/**
 * [working] turns the button itself into the progress indicator, so an action in flight never needs
 * a separate status line beside it.
 */
@Composable
fun FlareButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  style: FlareButtonStyle = FlareButtonStyle.PRIMARY,
  working: Boolean = false,
) {
  val colors = LocalFlareTradingColors.current
  val shape = CircleShape
  if (style == FlareButtonStyle.PRIMARY || style == FlareButtonStyle.DESTRUCTIVE) {
    val container = if (style == FlareButtonStyle.PRIMARY) colors.positive else colors.negative
    Button(
      onClick = onClick,
      modifier = modifier.heightIn(min = 52.dp).workingShimmer(working),
      enabled = enabled && !working,
      shape = shape,
      colors =
        ButtonDefaults.buttonColors(
          containerColor = container,
          contentColor = Color.Black,
          // A pending action keeps its identity; only interaction is withheld.
          disabledContainerColor = if (working) container else FlareColors.Surface,
          disabledContentColor = if (working) Color.Black else FlareColors.TextDisabled,
        ),
    ) {
      ButtonContent(text)
    }
  } else {
    val contentColor =
      when (style) {
        FlareButtonStyle.BUY -> colors.positive
        FlareButtonStyle.SELL -> colors.negative
        else -> MaterialTheme.colorScheme.onSurface
      }
    OutlinedButton(
      onClick = onClick,
      modifier = modifier.heightIn(min = 52.dp).workingShimmer(working),
      enabled = enabled && !working,
      shape = shape,
      border = BorderStroke(1.dp, if (enabled) colors.borderDefault else colors.borderSubtle),
      colors =
        ButtonDefaults.outlinedButtonColors(
          contentColor = contentColor,
          disabledContentColor = if (working) contentColor else FlareColors.TextDisabled,
        ),
    ) {
      ButtonContent(text)
    }
  }
}

@Composable
private fun ButtonContent(text: String) {
  Text(text, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun Modifier.workingShimmer(working: Boolean): Modifier =
  if (working) shimmer(rememberFlareShimmer()) else this

/** Tone of an inline notice; the app speaks in outcomes, never in transaction states. */
enum class NoticeTone {
  PROGRESS,
  INFO,
  ALERT,
}

/** One quiet line about what the app is doing, or why an action did not happen. */
@Composable
fun ActionNotice(
  message: String,
  modifier: Modifier = Modifier,
  tone: NoticeTone = NoticeTone.INFO,
) {
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .background(FlareColors.Elevated, RoundedCornerShape(14.dp))
        .padding(horizontal = 14.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    if (tone == NoticeTone.PROGRESS) {
      CircularProgressIndicator(
        modifier = Modifier.size(14.dp),
        color = FlareColors.TextSecondary,
        strokeWidth = 2.dp,
      )
    }
    Text(
      message,
      style = MaterialTheme.typography.bodySmall,
      color =
        if (tone == NoticeTone.ALERT) MaterialTheme.colorScheme.error
        else FlareColors.TextSecondary,
    )
  }
}

@Composable
fun FlareChip(
  text: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  semanticColor: Color? = null,
  enabled: Boolean = true,
  horizontalPadding: Dp = 12.dp,
) {
  val shape = CircleShape
  val background by animateColorAsState(if (selected) FlareColors.Elevated else Color.Transparent)
  val foreground by
    animateColorAsState(
      if (!enabled) FlareColors.TextDisabled
      else if (selected) semanticColor ?: FlareColors.TextPrimary else FlareColors.TextSecondary,
    )
  Box(
    modifier =
      modifier
        .heightIn(min = 48.dp)
        .clip(shape)
        .background(background)
        .selectable(selected = selected, enabled = enabled, role = Role.Tab, onClick = onClick)
        .padding(horizontal = horizontalPadding),
    contentAlignment = Alignment.Center,
  ) {
    val style = MaterialTheme.typography.labelMedium
    Text(
      text = text,
      color = foreground,
      style = style,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      autoSize =
        TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp),
    )
  }
}

/**
 * Turns a chart indicator on or off. Off is a hairline outline; on fills the pill and adds a dot in
 * the indicator's line color, which doubles as its legend.
 */
@Composable
fun IndicatorChip(
  text: String,
  selected: Boolean,
  color: Color,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val background by animateColorAsState(if (selected) FlareColors.Elevated else Color.Transparent)
  val border by
    animateColorAsState(if (selected) FlareColors.Elevated else FlareColors.BorderDefault)
  val foreground by
    animateColorAsState(if (selected) FlareColors.TextPrimary else FlareColors.TextSecondary)
  val dot by animateFloatAsState(if (selected) 1f else 0f, label = "indicatorDot")
  Row(
    modifier
      .height(32.dp)
      .clip(CircleShape)
      .background(background)
      .border(1.dp, border, CircleShape)
      .toggleable(selected, role = Role.Switch, onValueChange = { onClick() })
      .padding(horizontal = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      Modifier.padding(end = (6 * dot).dp).size((6 * dot).dp).background(color, CircleShape),
    )
    Text(text, color = foreground, style = MaterialTheme.typography.labelMedium)
  }
}

/**
 * One quiet pill track with a lighter pill that slides to the selection, the same way selection
 * reads everywhere else: lighter means chosen.
 */
@Composable
fun <T> FlareSegmentedControl(
  options: List<T>,
  selectedOption: T,
  onOptionSelected: (T) -> Unit,
  label: (T) -> String,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  indicatorPosition: (() -> Float)? = null,
) {
  val index = options.indexOf(selectedOption).coerceAtLeast(0)
  val position by
    animateFloatAsState(
      index.toFloat(),
      spring(stiffness = Spring.StiffnessMediumLow),
      label = "segmentIndicator",
    )
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .clip(CircleShape)
        .background(FlareColors.Surface)
        .drawBehind {
          val inset = SegmentInset.toPx()
          val width = (size.width - 2 * inset) / options.size.coerceAtLeast(1)
          val height = size.height - 2 * inset
          drawRoundRect(
            FlareColors.BorderSubtle,
            // A pager can drive the pill directly, so it tracks the finger mid-swipe.
            topLeft = Offset(inset + (indicatorPosition?.invoke() ?: position) * width, inset),
            size = Size(width, height),
            cornerRadius = CornerRadius(height / 2),
          )
        }
        .padding(SegmentInset),
  ) {
    options.forEach { option ->
      val selected = option == selectedOption
      val textColor by
        animateColorAsState(
          when {
            !enabled -> FlareColors.TextDisabled
            selected -> FlareColors.TextPrimary
            else -> FlareColors.TextTertiary
          },
        )
      Box(
        modifier =
          Modifier.weight(1f).heightIn(min = 42.dp).clip(CircleShape).selectable(
            selected = selected,
            enabled = enabled,
            role = Role.Tab,
          ) {
            onOptionSelected(option)
          },
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = label(option),
          color = textColor,
          style = MaterialTheme.typography.labelMedium,
        )
      }
    }
  }
}

private val SegmentInset = 3.dp

@Composable
fun <T> TimeRangeSelector(
  values: List<T>,
  selected: T,
  label: (T) -> String,
  onSelected: (T) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    values.forEach { value ->
      val active = value == selected
      Box(
        Modifier.heightIn(min = 48.dp).weight(1f).clip(MaterialTheme.shapes.small).selectable(
          active,
          role = Role.Tab,
        ) {
          onSelected(value)
        },
        contentAlignment = Alignment.Center,
      ) {
        Text(
          label(value),
          Modifier.background(
              if (active) FlareColors.Elevated else Color.Transparent,
              MaterialTheme.shapes.extraSmall,
            )
            .padding(horizontal = 6.dp, vertical = 5.dp),
          color = if (active) FlareColors.TextPrimary else FlareColors.TextSecondary,
          style = MaterialTheme.typography.labelSmall,
        )
      }
    }
  }
}
