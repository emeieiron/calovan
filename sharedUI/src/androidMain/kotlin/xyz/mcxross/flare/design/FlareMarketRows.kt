package xyz.mcxross.flare.design

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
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
  val colors = LocalFlareTradingColors.current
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
fun FlareTopBar(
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
        .background(FlareColors.Elevated)
        .border(BorderStroke(1.dp, FlareColors.BorderSubtle), RoundedCornerShape(4.dp))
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
      color = FlareColors.TextSecondary,
    )
  }
}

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
) {
  val colors = LocalFlareTradingColors.current
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .clickable(role = Role.Button, onClick = onClick)
        .padding(vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier = Modifier.size(40.dp).background(FlareColors.Elevated, CircleShape),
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
                .background(FlareColors.Elevated)
                .border(BorderStroke(1.dp, FlareColors.BorderSubtle), RoundedCornerShape(4.dp))
                .padding(horizontal = 5.dp, vertical = 1.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = badgeText,
              color = FlareColors.TextSecondary,
              style = MaterialTheme.typography.labelSmall,
              fontSize = 9.sp,
              fontWeight = FontWeight.SemiBold,
            )
          }
        }
      }
      Text(
        asset.detailLabel(),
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
    Spacer(Modifier.width(8.dp))
    val favoriteLabel =
      if (favorite) "Remove ${asset.symbol} from watchlist" else "Add ${asset.symbol} to watchlist"
    IconButton(
      onClick = onFavorite,
      modifier = Modifier.semantics { contentDescription = favoriteLabel },
    ) {
      Icon(
        if (favorite) FlareIcons.StarFilled else FlareIcons.Star,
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
    modifier = modifier.size(size).clip(CircleShape).background(FlareColors.Elevated),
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
      FlareButton(text = it, onClick = onAction, style = FlareButtonStyle.OUTLINE)
    }
  }
}

/** A tab: its outline icon while idle, and a filled form once selected. */
data class FlareNavigationItem(
  val label: String,
  val icon: ImageVector,
  val selectedIcon: ImageVector = icon,
)

@Composable
fun FlareBottomNavigation(
  items: List<FlareNavigationItem>,
  selectedIndex: Int,
  onSelected: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier.fillMaxWidth().height(72.dp).background(FlareColors.Canvas),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    items.forEachIndexed { index, item ->
      val selected = index == selectedIndex
      val color by
        animateColorAsState(
          if (selected) FlareColors.TextPrimary else FlareColors.TextTertiary,
          tween(180),
          label = "tabColor",
        )
      Column(
        modifier =
          Modifier.weight(1f).heightIn(min = 52.dp).selectable(
            selected = selected,
            role = Role.Tab,
          ) {
            onSelected(index)
          },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Crossfade(selected, animationSpec = tween(180), label = "tabIcon") { filled ->
          Icon(
            if (filled) item.selectedIcon else item.icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(22.dp),
          )
        }
        Spacer(Modifier.height(5.dp))
        Text(item.label, color = color, style = MaterialTheme.typography.labelSmall)
      }
    }
  }
}
