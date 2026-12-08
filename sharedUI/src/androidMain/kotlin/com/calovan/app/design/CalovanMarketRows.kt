package com.calovan.app.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest

@Composable
fun DeltaLabel(
  value: String,
  positive: Boolean,
  modifier: Modifier = Modifier,
) {
  val colors = LocalCalovanTradingColors.current
  Text(
    text = if (positive) "▲ $value" else "▼ $value",
    color = if (positive) colors.positive else colors.negative,
    style = MaterialTheme.typography.labelMedium,
    modifier =
      modifier.semantics {
        contentDescription = if (positive) "Up $value" else "Down $value"
      },
  )
}

@Composable
fun CalovanTopBar(
  title: String,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  action: (@Composable () -> Unit)? = null,
) {
  Row(
    modifier = modifier.fillMaxWidth().padding(top = 12.dp, bottom = 24.dp).heightIn(min = 52.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.headlineLarge)
      subtitle?.let {
        Text(
          it,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    action?.invoke()
  }
}

@Composable
fun InstrumentBadge(
  text: String,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier =
      modifier
        .clip(RoundedCornerShape(4.dp))
        .background(CalovanColors.Elevated)
        .border(BorderStroke(1.dp, CalovanColors.BorderSubtle), RoundedCornerShape(4.dp))
        .padding(horizontal = 6.dp, vertical = 2.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = text,
      style =
        MaterialTheme.typography.labelSmall.copy(
          fontSize = 10.sp,
          fontWeight = FontWeight.SemiBold,
        ),
      color = CalovanColors.TextSecondary,
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MarketListRow(
  asset: AssetIdentity,
  price: String,
  delta: String,
  positive: Boolean,
  favorite: Boolean,
  onClick: () -> Unit,
  onFavorite: () -> Unit,
  modifier: Modifier = Modifier,
  badgeText: String? = null,
  showKind: Boolean = true,
  onLongPress: (() -> Unit)? = null,
) {
  val colors = LocalCalovanTradingColors.current
  val haptics = LocalHapticFeedback.current
  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(
      modifier =
        Modifier.weight(1f)
          .combinedClickable(
            role = Role.Button,
            onClick = onClick,
            onLongClickLabel = if (onLongPress != null) "Quick trade" else null,
            onLongClick =
              onLongPress?.let { handler ->
                {
                  haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                  handler()
                }
              },
          )
          .padding(vertical = 14.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier = Modifier.size(40.dp).background(CalovanColors.Elevated, CircleShape),
        contentAlignment = Alignment.Center,
      ) {
        AssetIcon(asset, 40.dp)
      }
      Spacer(Modifier.width(12.dp))
      Column(modifier = Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(asset.symbol, style = MaterialTheme.typography.labelLarge)
          if (badgeText != null) {
            Spacer(Modifier.width(6.dp))
            Box(
              modifier =
                Modifier.clip(RoundedCornerShape(4.dp))
                  .background(CalovanColors.Elevated)
                  .border(BorderStroke(1.dp, CalovanColors.BorderSubtle), RoundedCornerShape(4.dp))
                  .padding(horizontal = 5.dp, vertical = 1.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = badgeText,
                color = CalovanColors.TextSecondary,
                style = MaterialTheme.typography.labelSmall,
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }
        Text(
          if (showKind) asset.detailLabel() else asset.name,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.labelSmall,
        )
      }
      Column(horizontalAlignment = Alignment.End) {
        Text(price, style = MaterialTheme.typography.labelLarge)
        DeltaLabel(delta, positive)
      }
    }
    Spacer(Modifier.width(8.dp))
    val favoriteLabel =
      if (favorite) "Remove ${asset.symbol} from watchlist" else "Add ${asset.symbol} to watchlist"
    IconButton(
      onClick = onFavorite,
      modifier = Modifier.semantics { contentDescription = favoriteLabel },
    ) {
      Icon(
        if (favorite) CalovanIcons.StarFilled else CalovanIcons.Star,
        contentDescription = null,
        tint = if (favorite) colors.positive else colors.textTertiary,
        modifier = Modifier.size(20.dp),
      )
    }
  }
}

/**
 * An asset's logo, or its monogram until the logo shows. The request asks for exactly the drawn
 * size, so a logo already in memory resolves before its first frame, and no subcomposition is
 * needed.
 */
@Composable
internal fun AssetIcon(asset: AssetIdentity, size: Dp, modifier: Modifier = Modifier) {
  Box(
    modifier = modifier.size(size).clip(CircleShape).background(CalovanColors.Elevated),
    contentAlignment = Alignment.Center,
  ) {
    val url = asset.iconUrl
    if (url == null) {
      Text(assetMonogram(asset.symbol), style = MaterialTheme.typography.titleLarge)
    } else {
      val context = LocalPlatformContext.current
      val px = with(LocalDensity.current) { size.roundToPx() }
      val sha256 = asset.iconSha256
      val cacheKey = sha256?.let { "$url#sha256=$it" }
      val request =
        remember(url, sha256, px, context) {
          ImageRequest.Builder(context)
            .data(url)
            .apply {
              if (cacheKey != null) {
                memoryCacheKey(cacheKey)
                diskCacheKey(cacheKey)
                extras[AssetSha256ExtraKey] = sha256
              }
            }
            .size(px)
            .build()
        }
      val painter = rememberAsyncImagePainter(request, contentScale = ContentScale.Crop)
      val observed by painter.state.collectAsState()
      // Decided at draw time from the painter itself, so a logo that resolved from memory before
      // the first frame never shows its monogram; reading [observed] redraws once a load settles.
      Text(
        assetMonogram(asset.symbol),
        Modifier.clearAndSetSemantics {}
          .drawWithContent {
            observed
            if (painter.state.value !is AsyncImagePainter.State.Success) drawContent()
          },
        style = MaterialTheme.typography.titleLarge,
      )
      Image(painter, "${asset.name} icon", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
  }
}

@Composable
fun EmptyState(
  title: String,
  message: String,
  modifier: Modifier = Modifier,
  actionLabel: String? = null,
  onAction: () -> Unit = {},
) {
  Column(
    modifier = modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    if (message.isNotBlank())
      Text(
        message,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
    actionLabel?.let {
      Spacer(Modifier.height(4.dp))
      CalovanButton(text = it, onClick = onAction, style = CalovanButtonStyle.OUTLINE)
    }
  }
}

/** Compact balance formatter for the slim bottom bar: `$12.4K`, `$482`, `$0`. */
fun compactPortfolioBalance(value: Double): String {
  val absValue = kotlin.math.abs(value)
  val sign = if (value < 0.0) "-" else ""
  return when {
    absValue >= 1_000_000.0 -> "${sign}$${formatDecimal1(absValue / 1_000_000.0)}M"
    absValue >= 1_000.0 -> "${sign}$${formatDecimal1(absValue / 1_000.0)}K"
    absValue >= 100.0 -> "${sign}$${kotlin.math.round(absValue).toLong()}"
    absValue >= 0.005 -> "${sign}$${formatDecimal2(absValue)}"
    else -> "$0"
  }
}

private fun formatDecimal1(value: Double): String {
  val tenths = kotlin.math.round(value * 10.0).toLong()
  return "${tenths / 10}.${tenths % 10}"
}

private fun formatDecimal2(value: Double): String {
  val cents = kotlin.math.round(value * 100.0).toLong()
  val whole = cents / 100
  val frac = (cents % 100).toString().padStart(2, '0')
  return "$whole.$frac"
}

/** A tab: its outline icon while idle, and a filled form once selected. */
data class CalovanNavigationItem(
  val label: String,
  val icon: ImageVector,
  val selectedIcon: ImageVector = icon,
  val highlightLabel: String? = null,
  val contentDescription: String = label,
)

/** Total height of [CalovanBottomNavigation] including its 1dp top hairline divider. */
val CalovanBottomBarHeight = 59.dp

/**
 * Slim Android-native bottom bar: 58dp height on OLED black with a hairline top divider and
 * horizontal icon + label items inside a Material 3 tonal active pill. Supports live balance labels
 * and a brief lime confirmation flash (`+$250 ✓`) after a trade or prediction bet.
 */
@Composable
fun CalovanBottomNavigation(
  items: List<CalovanNavigationItem>,
  selectedIndex: Int,
  onSelected: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(modifier = modifier.fillMaxWidth().background(CalovanColors.Canvas)) {
    HorizontalDivider(thickness = 1.dp, color = CalovanColors.BorderSubtle)
    Row(
      modifier = Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 16.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      items.forEachIndexed { index, item ->
        val selected = index == selectedIndex
        val flashing = item.highlightLabel != null && !selected
        val containerColor by
          animateColorAsState(
            when {
              flashing -> CalovanColors.PositiveMuted
              selected -> CalovanColors.Elevated
              else -> CalovanColors.Canvas
            },
            tween(180),
            label = "tabContainer",
          )
        val contentColor by
          animateColorAsState(
            when {
              flashing -> CalovanColors.Positive
              selected -> CalovanColors.TextPrimary
              else -> CalovanColors.TextSecondary
            },
            tween(180),
            label = "tabColor",
          )
        Box(
          modifier =
            Modifier.weight(1f)
              .height(44.dp)
              .semantics { contentDescription = item.contentDescription }
              .selectable(
                selected = selected,
                role = Role.Tab,
              ) {
                onSelected(index)
              },
          contentAlignment = Alignment.Center,
        ) {
          Row(
            modifier =
              Modifier.height(40.dp)
                .clip(RoundedCornerShape(50))
                .background(containerColor)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            AnimatedContent(
              targetState = item.highlightLabel?.takeIf { !selected },
              transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
              label = "tabContent",
            ) { flashText ->
              if (flashText != null) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(
                    text = flashText,
                    color = CalovanColors.Positive,
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                  )
                  Icon(
                    imageVector = CalovanIcons.Check,
                    contentDescription = null,
                    tint = CalovanColors.Positive,
                    modifier = Modifier.size(16.dp),
                  )
                }
              } else {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Crossfade(selected, animationSpec = tween(180), label = "tabIcon") { filled ->
                    Icon(
                      if (filled) item.selectedIcon else item.icon,
                      contentDescription = null,
                      tint = contentColor,
                      modifier = Modifier.size(19.dp),
                    )
                  }
                  Text(
                    text = item.label,
                    color = contentColor,
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}
