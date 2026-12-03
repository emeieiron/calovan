package xyz.mcxross.flare.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.valentinilk.shimmer.shimmer

/**
 * A uniform, elevated input field matching Flare's dark-mode fintech design system. Eliminates
 * generic Android outline styling and floating notch cuts.
 */
@Composable
fun FlareTextField(
  value: String,
  onValueChange: (String) -> Unit,
  modifier: Modifier = Modifier,
  label: String? = null,
  placeholder: String? = null,
  leadingIcon: (@Composable () -> Unit)? = null,
  trailingIcon: (@Composable () -> Unit)? = null,
  supportingText: String? = null,
  isError: Boolean = false,
  enabled: Boolean = true,
  readOnly: Boolean = false,
  singleLine: Boolean = true,
  minLines: Int = 1,
  maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
  keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
  keyboardActions: KeyboardActions = KeyboardActions.Default,
  visualTransformation: VisualTransformation = VisualTransformation.None,
  interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
  val focused by interactionSource.collectIsFocusedAsState()
  val borderColor by
    animateColorAsState(
      when {
        !enabled -> FlareColors.BorderSubtle.copy(alpha = 0.5f)
        isError -> FlareColors.Negative
        focused -> FlareColors.Positive
        else -> FlareColors.BorderSubtle
      },
    )
  val containerColor = if (enabled) FlareColors.Elevated else FlareColors.Surface

  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    if (label != null) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color =
          when {
            !enabled -> FlareColors.TextDisabled
            isError -> FlareColors.Negative
            focused -> FlareColors.TextPrimary
            else -> FlareColors.TextSecondary
          },
      )
    }
    BasicTextField(
      value = value,
      onValueChange = onValueChange,
      modifier =
        Modifier.fillMaxWidth()
          .clip(RoundedCornerShape(14.dp))
          .background(containerColor)
          .border(1.dp, borderColor, RoundedCornerShape(14.dp))
          .padding(horizontal = 14.dp, vertical = if (singleLine) 14.dp else 12.dp),
      enabled = enabled,
      readOnly = readOnly,
      singleLine = singleLine,
      minLines = minLines,
      maxLines = maxLines,
      keyboardOptions = keyboardOptions,
      keyboardActions = keyboardActions,
      visualTransformation = visualTransformation,
      interactionSource = interactionSource,
      textStyle =
        MaterialTheme.typography.bodyLarge.copy(
          color = if (enabled) FlareColors.TextPrimary else FlareColors.TextDisabled,
        ),
      cursorBrush = SolidColor(if (isError) FlareColors.Negative else FlareColors.Positive),
      decorationBox = { innerTextField ->
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
        ) {
          if (leadingIcon != null) {
            Box(modifier = Modifier.padding(end = 10.dp), contentAlignment = Alignment.Center) {
              leadingIcon()
            }
          }
          Box(modifier = Modifier.weight(1f)) {
            if (value.isEmpty() && placeholder != null) {
              Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyLarge,
                color = FlareColors.TextTertiary,
              )
            }
            innerTextField()
          }
          if (trailingIcon != null) {
            Box(modifier = Modifier.padding(start = 10.dp), contentAlignment = Alignment.Center) {
              trailingIcon()
            }
          }
        }
      },
    )
    if (supportingText != null) {
      Text(
        text = supportingText,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) FlareColors.Negative else FlareColors.TextSecondary,
      )
    }
  }
}

/**
 * A dedicated financial amount input matching Flare's trading card aesthetic. Integrates label,
 * available balance, numeric field, unit badge, and optional MAX button.
 */
@Composable
fun FlareAmountField(
  value: String,
  onValueChange: (String) -> Unit,
  modifier: Modifier = Modifier,
  label: String = "Amount",
  unit: String? = null,
  availableText: String? = null,
  onMaxClick: (() -> Unit)? = null,
  placeholder: String = "0.00",
  supportingText: String? = null,
  isError: Boolean = false,
  enabled: Boolean = true,
  valueHint: String? = null,
  compact: Boolean = false,
  interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
  loading: Boolean = false,
) {
  val focused by interactionSource.collectIsFocusedAsState()
  val labelColor by
    animateColorAsState(
      when {
        !enabled -> FlareColors.TextDisabled
        isError -> FlareColors.Negative
        focused -> FlareColors.TextPrimary
        else -> FlareColors.TextTertiary
      },
    )
  val shape = RoundedCornerShape(if (compact) 14.dp else 18.dp)
  val valueStyle =
    if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge

  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    BasicTextField(
      value = value,
      onValueChange = onValueChange,
      modifier =
        Modifier.fillMaxWidth()
          .clip(shape)
          .background(FlareColors.Surface)
          .then(if (isError) Modifier.border(1.dp, FlareColors.Negative, shape) else Modifier)
          .padding(
            horizontal = if (compact) 14.dp else 16.dp,
            vertical = if (compact) 12.dp else 14.dp,
          ),
      enabled = enabled,
      singleLine = true,
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
      interactionSource = interactionSource,
      textStyle =
        valueStyle.copy(
          color = if (enabled) FlareColors.TextPrimary else FlareColors.TextDisabled,
        ),
      cursorBrush = SolidColor(if (isError) FlareColors.Negative else FlareColors.Positive),
      decorationBox = { innerTextField ->
        Column(verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = labelColor)
            if (availableText != null) {
              Text(
                text = availableText,
                style = MaterialTheme.typography.labelSmall,
                color = FlareColors.Positive,
                modifier =
                  if (onMaxClick != null) {
                    Modifier.clip(RoundedCornerShape(4.dp))
                      .clickable(enabled = enabled, onClick = onMaxClick)
                  } else {
                    Modifier
                  },
              )
            }
          }
          Row(modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.weight(1f).alignByBaseline()) {
              if (value.isEmpty() && !loading) {
                Text(text = placeholder, style = valueStyle, color = FlareColors.TextDisabled)
              }
              Box(Modifier.alpha(if (loading) 0f else 1f)) { innerTextField() }
              if (loading) {
                FlareSkeletonBox(
                  Modifier.width(100.dp)
                    .height(if (compact) 24.dp else 32.dp)
                    .then(
                      if (rememberReducedMotion()) Modifier
                      else Modifier.shimmer(rememberFlareShimmer()),
                    )
                    .semantics { contentDescription = "Loading amount" },
                )
              }
            }
            if (onMaxClick != null) {
              Box(
                modifier =
                  Modifier.align(Alignment.CenterVertically)
                    .padding(start = 10.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(FlareColors.Surface)
                    .border(1.dp, FlareColors.BorderDefault, RoundedCornerShape(8.dp))
                    .clickable(enabled = enabled, onClick = onMaxClick)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = "MAX",
                  style = MaterialTheme.typography.labelMedium,
                  color = FlareColors.Positive,
                  fontWeight = FontWeight.SemiBold,
                )
              }
            }
            if (unit != null) {
              Text(
                text = unit,
                style = MaterialTheme.typography.labelMedium,
                color = FlareColors.TextTertiary,
                modifier = Modifier.padding(start = 10.dp).alignByBaseline(),
              )
            }
          }
          if (valueHint != null) {
            Text(
              text = valueHint,
              style = MaterialTheme.typography.bodySmall,
              color = FlareColors.TextTertiary,
            )
          }
        }
      },
    )
    if (supportingText != null) {
      Text(
        text = supportingText,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) FlareColors.Negative else FlareColors.TextSecondary,
      )
    }
  }
}

/** A borderless pill on the same surface as every other field; only the cursor is lime. */
@Composable
fun FlareSearchField(
  value: String,
  onValueChange: (String) -> Unit,
  placeholder: String,
  leadingIcon: ImageVector,
  modifier: Modifier = Modifier,
  focusRequester: FocusRequester? = null,
) {
  val keyboard = LocalSoftwareKeyboardController.current
  BasicTextField(
    value = value,
    onValueChange = onValueChange,
    modifier = modifier.then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier),
    singleLine = true,
    textStyle = MaterialTheme.typography.bodyLarge.copy(color = FlareColors.TextPrimary),
    cursorBrush = SolidColor(FlareColors.Positive),
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
    decorationBox = { innerTextField ->
      Row(
        Modifier.fillMaxWidth()
          .heightIn(min = 44.dp)
          .clip(CircleShape)
          .background(FlareColors.Surface)
          .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          leadingIcon,
          contentDescription = null,
          tint = FlareColors.TextTertiary,
          modifier = Modifier.size(18.dp),
        )
        Box(Modifier.weight(1f).padding(horizontal = 10.dp)) {
          if (value.isEmpty()) {
            Text(
              placeholder,
              style = MaterialTheme.typography.bodyLarge,
              color = FlareColors.TextTertiary,
              maxLines = 1,
            )
          }
          innerTextField()
        }
        if (value.isNotEmpty()) {
          IconButton(
            onClick = { onValueChange("") },
            modifier = Modifier.size(40.dp).semantics { contentDescription = "Clear search" },
          ) {
            Box(
              Modifier.size(18.dp).background(FlareColors.BorderDefault, CircleShape),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                FlareIcons.Close,
                contentDescription = null,
                tint = FlareColors.TextPrimary,
                modifier = Modifier.size(12.dp),
              )
            }
          }
        }
      }
    },
  )
}

@Composable
fun PriceDisplay(
  price: String,
  modifier: Modifier = Modifier,
  semanticLabel: String = "Price $price",
) {
  Text(
    price,
    modifier = modifier.semantics { contentDescription = semanticLabel },
    style = MaterialTheme.typography.displaySmall,
  )
}

@Composable
fun QuantitySelector(
  quantity: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  OutlinedButton(
    onClick = onClick,
    modifier = modifier.heightIn(min = 52.dp),
    enabled = enabled,
    shape = CircleShape,
    border = BorderStroke(1.dp, FlareColors.BorderDefault),
  ) {
    Text(quantity, style = MaterialTheme.typography.labelLarge)
  }
}
