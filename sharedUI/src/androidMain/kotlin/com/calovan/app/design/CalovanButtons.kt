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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.valentinilk.shimmer.shimmer

enum class CalovanButtonStyle {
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
fun CalovanButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  style: CalovanButtonStyle = CalovanButtonStyle.PRIMARY,
  working: Boolean = false,
) {
  val colors = LocalCalovanTradingColors.current
  val shape = CircleShape
  if (style == CalovanButtonStyle.PRIMARY || style == CalovanButtonStyle.DESTRUCTIVE) {
    val container = if (style == CalovanButtonStyle.PRIMARY) colors.positive else colors.negative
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
          disabledContainerColor = if (working) container else CalovanColors.Surface,
          disabledContentColor = if (working) Color.Black else CalovanColors.TextDisabled,
        ),
    ) {
      ButtonContent(text)
    }
  } else {
    val contentColor =
      when (style) {
        CalovanButtonStyle.BUY -> colors.positive
        CalovanButtonStyle.SELL -> colors.negative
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
          disabledContentColor = if (working) contentColor else CalovanColors.TextDisabled,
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
  if (working) shimmer(rememberCalovanShimmer()) else this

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
        .background(CalovanColors.Elevated, RoundedCornerShape(CalovanRadius.Md))
        .padding(horizontal = 14.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    if (tone == NoticeTone.PROGRESS) {
      CircularProgressIndicator(
        modifier = Modifier.size(14.dp),
        color = CalovanColors.TextSecondary,
        strokeWidth = 2.dp,
      )
    }
    Text(
      message,
      style = MaterialTheme.typography.bodySmall,
      color =
        if (tone == NoticeTone.ALERT) MaterialTheme.colorScheme.error
        else CalovanColors.TextSecondary,
    )
  }
}

@Composable
fun CalovanChip(
  text: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  semanticColor: Color? = null,
  enabled: Boolean = true,
  horizontalPadding: Dp = 12.dp,
) {
  val shape = CircleShape
  val background by animateColorAsState(if (selected) CalovanColors.Elevated else Color.Transparent)
  val foreground by
    animateColorAsState(
      if (!enabled) CalovanColors.TextDisabled
      else if (selected) semanticColor ?: CalovanColors.TextPrimary else CalovanColors.TextSecondary,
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
  val background by animateColorAsState(if (selected) CalovanColors.Elevated else Color.Transparent)
  val border by
    animateColorAsState(if (selected) CalovanColors.Elevated else CalovanColors.BorderDefault)
  val foreground by
    animateColorAsState(if (selected) CalovanColors.TextPrimary else CalovanColors.TextSecondary)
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
fun <T> CalovanSegmentedControl(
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
        .background(CalovanColors.Surface)
        .drawBehind {
          val inset = SegmentInset.toPx()
          val width = (size.width - 2 * inset) / options.size.coerceAtLeast(1)
          val height = size.height - 2 * inset
          drawRoundRect(
            CalovanColors.BorderSubtle,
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
            !enabled -> CalovanColors.TextDisabled
            selected -> CalovanColors.TextPrimary
            else -> CalovanColors.TextTertiary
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

/** Lime for an action that moves on, grey for a quiet way out. */
enum class CalovanTextButtonTone {
  ACCENT,
  QUIET,
}

/**
 * A label-only action. [compact] fits it into a dense row; [contentPadding] lets a caller line the
 * label up with an edge.
 */
@Composable
fun CalovanTextButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  tone: CalovanTextButtonTone = CalovanTextButtonTone.ACCENT,
  icon: ImageVector? = null,
  compact: Boolean = false,
  contentPadding: PaddingValues? = null,
) {
  val color =
    when {
      !enabled -> CalovanColors.TextDisabled
      tone == CalovanTextButtonTone.QUIET -> CalovanColors.TextSecondary
      else -> CalovanColors.Positive
    }
  TextButton(
    onClick,
    if (compact) modifier.heightIn(min = 32.dp) else modifier,
    enabled = enabled,
    contentPadding =
      contentPadding
        ?: if (compact) PaddingValues(horizontal = 10.dp, vertical = 4.dp)
        else ButtonDefaults.TextButtonContentPadding,
  ) {
    if (icon != null) {
      Icon(icon, contentDescription = null, Modifier.size(16.dp), tint = color)
      Spacer(Modifier.width(6.dp))
    }
    Text(
      text,
      color = color,
      style =
        if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
    )
  }
}

/** A setting that turns on and off: the whole row toggles it. */
@Composable
fun CalovanSwitchRow(
  title: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  enabled: Boolean = true,
) {
  Row(
    modifier
      .fillMaxWidth()
      .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
      .padding(vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        title,
        color = if (enabled) CalovanColors.TextPrimary else CalovanColors.TextDisabled,
        style = MaterialTheme.typography.titleSmall,
      )
      if (subtitle != null) {
        Text(subtitle, color = CalovanColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
      }
    }
    Switch(
      checked = checked,
      onCheckedChange = null,
      enabled = enabled,
      colors =
        SwitchDefaults.colors(
          checkedThumbColor = CalovanColors.Canvas,
          checkedTrackColor = CalovanColors.Positive,
          checkedBorderColor = CalovanColors.Positive,
          uncheckedThumbColor = CalovanColors.TextSecondary,
          uncheckedTrackColor = CalovanColors.Elevated,
          uncheckedBorderColor = CalovanColors.Elevated,
        ),
    )
  }
}

/** The one loading spinner: a thin ring in the secondary text colour unless a tint is given. */
@Composable
fun CalovanSpinner(
  modifier: Modifier = Modifier,
  size: Dp = 20.dp,
  color: Color = CalovanColors.TextSecondary,
) {
  CircularProgressIndicator(modifier = modifier.size(size), color = color, strokeWidth = 2.dp)
}
