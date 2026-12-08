package com.calovan.app.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calovan.app.venue.VenueDescriptor
import com.valentinilk.shimmer.shimmer

/** A single label/value rhythm for account, market, and transaction details. */
@Composable
fun DetailRow(
  label: String,
  value: String,
  modifier: Modifier = Modifier,
  valueColor: Color = Color.Unspecified,
  /** Shimmers in place of [value] while it is still being read. */
  loading: Boolean = false,
) {
  Row(
    modifier.fillMaxWidth().padding(vertical = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Text(
      label,
      Modifier.weight(1f),
      style = MaterialTheme.typography.bodyMedium,
      color = CalovanColors.TextSecondary,
    )
    if (loading) {
      val shimmer = rememberCalovanShimmer()
      val reducedMotion = rememberReducedMotion()
      CalovanSkeletonBox(
        Modifier.width(120.dp)
          .height(20.dp)
          .then(if (reducedMotion) Modifier else Modifier.shimmer(shimmer))
          .semantics { contentDescription = "Loading $label" },
      )
    } else Text(value, style = MaterialTheme.typography.bodyMedium, color = valueColor)
  }
  HorizontalDivider(color = CalovanColors.BorderSubtle)
}

@Composable
fun ActionRow(
  title: String,
  subtitle: String? = null,
  icon: ImageVector? = null,
  enabled: Boolean = true,
  onClick: () -> Unit,
) {
  Row(
    Modifier.fillMaxWidth()
      .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
      .padding(vertical = 18.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    if (icon != null)
      Icon(icon, null, tint = CalovanColors.TextSecondary, modifier = Modifier.size(22.dp))
    Column(Modifier.weight(1f)) {
      Text(
        title,
        style = MaterialTheme.typography.bodyLarge,
        color = if (enabled) CalovanColors.TextPrimary else CalovanColors.TextDisabled,
      )
      if (subtitle != null)
        Text(
          subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = CalovanColors.TextSecondary,
        )
    }
    Icon(
      CalovanIcons.ChevronRight,
      null,
      tint = CalovanColors.TextTertiary,
      modifier = Modifier.size(20.dp),
    )
  }
  HorizontalDivider(color = CalovanColors.BorderSubtle)
}

@Composable
fun SwitchRow(
  title: String,
  subtitle: String?,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  Row(
    modifier
      .fillMaxWidth()
      .toggleable(
        value = checked,
        enabled = enabled,
        role = Role.Switch,
        onValueChange = onCheckedChange,
      )
      .padding(vertical = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Column(Modifier.weight(1f)) {
      Text(
        title,
        style = MaterialTheme.typography.bodyLarge,
        color = if (enabled) CalovanColors.TextPrimary else CalovanColors.TextDisabled,
      )
      if (subtitle != null)
        Text(
          subtitle,
          Modifier.padding(top = 4.dp),
          style = MaterialTheme.typography.bodySmall,
          color = CalovanColors.TextSecondary,
        )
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

@Composable
fun SectionLabel(title: String, modifier: Modifier = Modifier) {
  Text(
    title,
    modifier.padding(top = 32.dp, bottom = 12.dp),
    style = MaterialTheme.typography.titleLarge,
  )
}

/**
 * Widens a child past its parent's horizontal [gutter] so it runs to the screen edges, for charts
 * inside padded screens. The child still takes up only the parent's width in the layout.
 */
fun Modifier.fullBleed(gutter: Dp = 24.dp): Modifier = layout { measurable, constraints ->
  if (!constraints.hasBoundedWidth) {
    val placeable = measurable.measure(constraints)
    return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
  }
  val inset = gutter.roundToPx()
  val width = constraints.maxWidth + inset * 2
  val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
  layout(constraints.maxWidth, placeable.height) { placeable.place(-inset, 0) }
}

val LocalTransactionExplorer =
  staticCompositionLocalOf<TransactionExplorer> { error("No TransactionExplorer provided") }

/** The exchange this build trades on, for the words and limits screens show about it. */
val LocalVenue = staticCompositionLocalOf<VenueDescriptor> { error("No venue provided") }

/** Shared completion state: a settled receipt has one unambiguous exit. */
@Composable
fun TransactionReceipt(message: String, hash: String, onDone: () -> Unit, enabled: Boolean = true) {
  val explorer = LocalTransactionExplorer.current
  val browser = LocalUriHandler.current
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
    Icon(
      CalovanIcons.CheckCircle,
      contentDescription = null,
      tint = CalovanColors.Positive,
      modifier = Modifier.size(48.dp),
    )
    Text(message, style = MaterialTheme.typography.bodyLarge)
    explorer.url(hash)?.let { url ->
      ActionRow(
        explorer.label,
        icon = CalovanIcons.External,
        onClick = { runCatching { browser.openUri(url) } },
      )
    }
    CalovanButton("Done", onDone, Modifier.fillMaxWidth(), enabled = enabled)
  }
}

@Composable
fun BackBar(
  title: String,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  backEnabled: Boolean = true,
  action: (@Composable () -> Unit)? = null,
  titleDecoration: (@Composable () -> Unit)? = null,
) {
  Row(
    modifier.fillMaxWidth().heightIn(min = 56.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    IconButton(
      onClick = onBack,
      Modifier.semantics { contentDescription = "Back" },
      enabled = backEnabled,
    ) {
      Icon(
        CalovanIcons.ArrowBack,
        null,
        tint = if (backEnabled) CalovanColors.TextPrimary else CalovanColors.TextDisabled,
      )
    }
    if (titleDecoration == null) {
      Text(title, Modifier.weight(1f), style = BackBarTitleStyle())
    } else {
      Row(
        Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(title, style = BackBarTitleStyle())
        titleDecoration()
      }
    }
    action?.invoke()
  }
}

val CalovanSheetShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)

/**
 * [title] is left out when the content carries its own heading, as an outcome does. [dismissible]
 * false holds the sheet open, for while the action it confirms is running. [heightFraction] gives
 * the sheet a fixed share of the screen height instead of fitting its content; the content can then
 * use weights to distribute the room.
 */
/** The height a sheet takes when its content needs most of the screen. */
const val CalovanSheetFullHeight = 0.94f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalovanSheet(
  title: String?,
  onDismiss: () -> Unit,
  dismissible: Boolean = true,
  heightFraction: Float? = null,
  secure: Boolean = false,
  content: @Composable ColumnScope.() -> Unit,
) {
  val canDismiss by rememberUpdatedState(dismissible)
  val protect = secure && LocalProtectSecrets.current
  if (protect) ProtectFromScreenCapture()
  ModalBottomSheet(
    onDismissRequest = { if (canDismiss) onDismiss() },
    sheetState =
      rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || canDismiss },
      ),
    sheetGesturesEnabled = dismissible,
    dragHandle = null,
    shape = CalovanSheetShape,
    containerColor = CalovanColors.Canvas,
    contentColor = CalovanColors.TextPrimary,
    tonalElevation = 0.dp,
    scrimColor = Color.Black.copy(alpha = 0.64f),
    properties = calovanSheetProperties(dismissible = dismissible, secure = protect),
  ) {
    // The sheet pads its content above the navigation bar, so that inset is part of the height.
    val density = LocalDensity.current
    val windowHeight = LocalWindowInfo.current.containerSize.height
    val bottomInset = WindowInsets.safeDrawing.getBottom(density)
    val fixedHeight = heightFraction?.let {
      with(density) { (windowHeight * it - bottomInset).toDp() }
    }
    Column(Modifier.fillMaxWidth().then(fixedHeight?.let { Modifier.height(it) } ?: Modifier)) {
      BottomSheetDefaults.DragHandle(Modifier.align(Alignment.CenterHorizontally))
      Column(
        Modifier.fillMaxWidth()
          .then(if (fixedHeight != null) Modifier.weight(1f) else Modifier)
          .padding(horizontal = 24.dp)
          .padding(bottom = 24.dp)
          .imePadding(),
      ) {
        if (title != null) {
          Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(bottom = 16.dp),
          )
        }
        content()
      }
    }
  }
}

/**
 * Every confirmation in Flare: what will happen, the action, and a quiet way out, at the bottom
 * where the thumb already is. While [working] the sheet stays open and the button becomes the
 * progress indicator; [error] explains a failure in place so the action can be retried.
 */
@Composable
fun CalovanConfirmSheet(
  title: String,
  message: String,
  confirmLabel: String,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
  /** Null leaves dismissal to the sheet itself: a swipe down or a tap outside. */
  dismissLabel: String? = "Cancel",
  destructive: Boolean = true,
  working: Boolean = false,
  error: String? = null,
  details: @Composable ColumnScope.() -> Unit = {},
) {
  CalovanSheet(title, onDismiss, dismissible = !working) {
    Text(message, color = CalovanColors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
    details()
    error?.let { ActionNotice(it, Modifier.padding(top = 16.dp), NoticeTone.ALERT) }
    CalovanButton(
      confirmLabel,
      onConfirm,
      Modifier.fillMaxWidth().padding(top = 24.dp),
      style = if (destructive) CalovanButtonStyle.DESTRUCTIVE else CalovanButtonStyle.PRIMARY,
      working = working,
    )
    if (dismissLabel != null)
      CalovanTextButton(
        dismissLabel,
        onDismiss,
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(top = 4.dp),
        enabled = !working,
        tone = CalovanTextButtonTone.QUIET,
      )
  }
}

/** Between the compact label it once was and the larger title iOS uses. */
@Composable
private fun BackBarTitleStyle() =
  MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp, lineHeight = 24.sp)
