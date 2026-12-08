package com.calovan.app.feature.predictions

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import com.calovan.app.design.EmptyState
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanSkeletonBox
import com.calovan.app.venue.model.PredictionCategory
import com.calovan.app.venue.model.PredictionEvent
import com.calovan.app.venue.model.PredictionMarketOption
import com.calovan.app.venue.model.PredictionMarketStatus
import com.calovan.app.venue.model.PredictionOutcomeSide
import com.calovan.app.venue.model.formatCompactUsd
import com.calovan.app.venue.model.formatPredictionCents
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max

/** The specific event outcome and side a quick bet starts from. */
data class PredictionBetTarget(
  val event: PredictionEvent,
  val marketId: String,
  val side: PredictionOutcomeSide,
)

private val YesButtonContentColor = Color(0xFF1A2410)

/**
 * Predictions as one flat, editorial scrolling feed on the OLED black canvas: metadata header,
 * edge-to-edge event artwork, question headline, live probability bar or top 3 outcomes, and
 * one-tap Yes/No buttons directly beneath.
 */
@Composable
fun PredictionFeedContent(
  events: List<PredictionEvent>,
  loading: Boolean,
  offline: Boolean,
  listState: LazyListState,
  onOpen: (eventId: String, marketId: String?) -> Unit,
  onBet: (PredictionBetTarget) -> Unit,
  modifier: Modifier = Modifier,
  topInset: Dp = 0.dp,
) {
  if (loading && events.isEmpty()) {
    Column(
      modifier = modifier.fillMaxSize().padding(top = topInset + 8.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      CalovanSkeletonBox(
        Modifier.padding(horizontal = 16.dp).width(200.dp).height(14.dp),
      )
      Box(
        Modifier.fillMaxWidth().aspectRatio(1f).background(CalovanColors.Surface).semantics {
          contentDescription = "Loading predictions"
        },
      )
      CalovanSkeletonBox(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth(0.85f).height(22.dp),
      )
    }
  } else if (events.isEmpty()) {
    Column(modifier.fillMaxSize().padding(top = topInset).padding(horizontal = 24.dp)) {
      EmptyState(
        title = if (offline) "Predictions unavailable" else "No active events yet",
        message = if (offline) "Check your connection and try again." else "",
      )
    }
  } else {
    LazyColumn(
      modifier = modifier.fillMaxSize(),
      state = listState,
      contentPadding = PaddingValues(top = topInset + 4.dp, bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(32.dp),
    ) {
      items(events, key = { it.eventId }, contentType = { "prediction-post" }) { event ->
        PredictionPostItem(
          event = event,
          onOpen = { onOpen(event.eventId, event.primaryMarket?.marketId) },
          onBet = { market, side ->
            onBet(PredictionBetTarget(event = event, marketId = market.marketId, side = side))
          },
        )
      }
    }
  }
}

@Composable
private fun PredictionPostItem(
  event: PredictionEvent,
  onOpen: () -> Unit,
  onBet: (PredictionMarketOption, PredictionOutcomeSide) -> Unit,
) {
  val outcomes = remember(event.markets) { openOutcomes(event) }
  Column(modifier = Modifier.fillMaxWidth()) {
    PredictionPostHeader(
      event = event,
      outcomes = outcomes,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(40.dp),
    )

    val imageUrl = event.imageUrl?.takeIf { it.isNotBlank() }
    if (imageUrl != null) {
      PredictionPostImage(
        url = imageUrl,
        title = event.title,
        onClick = onOpen,
      )
    }

    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 14.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Text(
        text = event.title,
        style =
          MaterialTheme.typography.titleLarge.copy(
            fontSize = 20.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Medium,
          ),
        color = CalovanColors.TextPrimary,
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen),
      )

      if (outcomes.size > 1) {
        PredictionOutcomeList(
          eventTitle = event.title,
          outcomes = outcomes,
          onOpen = onOpen,
          onBet = onBet,
        )
      } else {
        val market = outcomes.firstOrNull() ?: event.primaryMarket
        if (market != null) {
          PredictionBinarySection(
            eventTitle = event.title,
            market = market,
            onBet = onBet,
          )
        }
      }
    }
  }
}

@Composable
private fun PredictionPostHeader(
  event: PredictionEvent,
  outcomes: List<PredictionMarketOption>,
  modifier: Modifier = Modifier,
) {
  val ends = remember(outcomes) { endsText(outcomes.mapNotNull { it.closeTimeMs }.minOrNull()) }
  Row(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    if (event.isLive) {
      Box(Modifier.size(6.dp).clip(CircleShape).background(CalovanColors.Positive))
      Text(
        text = "Live",
        style = MaterialTheme.typography.labelMedium,
        color = CalovanColors.Positive,
        maxLines = 1,
      )
    }
    val showCategory = event.category != PredictionCategory.OTHER
    val metaText =
      remember(showCategory, event.category, ends) {
        buildAnnotatedString {
          if (showCategory) {
            withStyle(SpanStyle(color = CalovanColors.TextPrimary)) {
              append(event.category.label)
            }
          }
          if (ends != null) {
            withStyle(SpanStyle(color = CalovanColors.TextSecondary)) {
              if (showCategory) append(" · ")
              append(ends)
            }
          }
        }
      }
    if (metaText.isNotEmpty()) {
      Text(
        text = metaText,
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
    } else {
      Spacer(Modifier.weight(1f))
    }
    if (event.volumeUsd > 0.0) {
      Text(
        text = "${formatCompactUsd(event.volumeUsd)} vol",
        style = MaterialTheme.typography.labelMedium,
        color = CalovanColors.TextTertiary,
        maxLines = 1,
      )
    }
  }
}

/**
 * Full-bleed event artwork bounded between 4:5 (0.8) portrait and 1.91:1 landscape so posters show
 * cleanly without overwhelming the viewport. Uses OLED canvas behind loaded assets so transparent
 * marks sit straight on black.
 */
@Composable
private fun PredictionPostImage(
  url: String,
  title: String,
  onClick: () -> Unit,
) {
  val context = LocalPlatformContext.current
  val request =
    remember(url, context) {
      ImageRequest.Builder(context).data(url).size(1200).build()
    }
  val painter = rememberAsyncImagePainter(model = request, contentScale = ContentScale.Crop)
  val painterState by painter.state.collectAsState()
  var resolvedAspect by remember(url) { mutableFloatStateOf(1f) }
  val isSuccess = painterState is AsyncImagePainter.State.Success
  if (isSuccess) {
    val size = painter.intrinsicSize
    if (size.width > 0f && size.height > 0f) {
      val clamped = (size.width / size.height).coerceIn(0.8f, 1.91f)
      if (clamped != resolvedAspect) {
        resolvedAspect = clamped
      }
    }
  }
  Box(
    modifier =
      Modifier.fillMaxWidth()
        .aspectRatio(resolvedAspect)
        .background(if (isSuccess) CalovanColors.Canvas else CalovanColors.Surface)
        .clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = title },
  ) {
    Image(
      painter = painter,
      contentDescription = null,
      contentScale = ContentScale.Crop,
      modifier = Modifier.fillMaxSize(),
    )
  }
}

@Composable
private fun PredictionBinarySection(
  eventTitle: String,
  market: PredictionMarketOption,
  onBet: (PredictionMarketOption, PredictionOutcomeSide) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Row(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.Bottom,
    ) {
      Text(
        text = "${market.yesPercent}%",
        style =
          MaterialTheme.typography.headlineMedium.copy(
            fontSize = 30.sp,
            lineHeight = 34.sp,
            fontWeight = FontWeight.Medium,
            fontFeatureSettings = "tnum",
          ),
        color = CalovanColors.TextPrimary,
        modifier = Modifier.alignByBaseline(),
      )
      Text(
        text = "chance of Yes",
        style = MaterialTheme.typography.bodyMedium,
        color = CalovanColors.TextSecondary,
        modifier = Modifier.alignByBaseline(),
      )
    }

    ProbabilityBar(yes = market.yesPriceUsd)

    Row(
      modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      PredictionBetPill(
        eventTitle = eventTitle,
        market = market,
        side = PredictionOutcomeSide.YES,
        large = true,
        onClick = { onBet(market, PredictionOutcomeSide.YES) },
        modifier = Modifier.weight(1f),
      )
      PredictionBetPill(
        eventTitle = eventTitle,
        market = market,
        side = PredictionOutcomeSide.NO,
        large = true,
        onClick = { onBet(market, PredictionOutcomeSide.NO) },
        modifier = Modifier.weight(1f),
      )
    }
  }
}

@Composable
private fun PredictionOutcomeList(
  eventTitle: String,
  outcomes: List<PredictionMarketOption>,
  onOpen: () -> Unit,
  onBet: (PredictionMarketOption, PredictionOutcomeSide) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    outcomes.take(3).forEach { market ->
      Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        val thumbUrl = market.imageUrl?.takeIf { it.isNotBlank() }
        if (thumbUrl != null) {
          PredictionOutcomeThumbnail(url = thumbUrl, size = 32.dp)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
          Text(
            text = market.outcomeLabel ?: market.title,
            style = MaterialTheme.typography.titleSmall,
            color = CalovanColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "${market.yesPercent}%",
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = CalovanColors.TextSecondary,
            maxLines = 1,
          )
        }
        PredictionBetPill(
          eventTitle = eventTitle,
          market = market,
          side = PredictionOutcomeSide.YES,
          large = false,
          onClick = { onBet(market, PredictionOutcomeSide.YES) },
        )
        PredictionBetPill(
          eventTitle = eventTitle,
          market = market,
          side = PredictionOutcomeSide.NO,
          large = false,
          onClick = { onBet(market, PredictionOutcomeSide.NO) },
        )
      }
    }

    if (outcomes.size > 3) {
      Row(
        modifier =
          Modifier.fillMaxWidth().height(32.dp).clickable(role = Role.Button, onClick = onOpen),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          text = "See all ${outcomes.size} outcomes",
          style = MaterialTheme.typography.labelMedium,
          color = CalovanColors.TextSecondary,
        )
        Icon(
          imageVector = CalovanIcons.ChevronRight,
          contentDescription = null,
          tint = CalovanColors.TextSecondary,
          modifier = Modifier.size(14.dp),
        )
      }
    }
  }
}

@Composable
private fun PredictionOutcomeThumbnail(url: String, size: androidx.compose.ui.unit.Dp) {
  val context = LocalPlatformContext.current
  val request = remember(url, context) { ImageRequest.Builder(context).data(url).size(96).build() }
  val painter = rememberAsyncImagePainter(model = request, contentScale = ContentScale.Crop)
  Box(
    modifier = Modifier.size(size).clip(CircleShape).background(CalovanColors.Elevated),
  ) {
    Image(
      painter = painter,
      contentDescription = null,
      contentScale = ContentScale.Crop,
      modifier = Modifier.fillMaxSize(),
    )
  }
}

@Composable
private fun PredictionBetPill(
  eventTitle: String,
  market: PredictionMarketOption,
  side: PredictionOutcomeSide,
  large: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val haptics = LocalHapticFeedback.current
  val isYes = side == PredictionOutcomeSide.YES
  val price = if (isYes) market.yesPriceUsd else market.noPriceUsd
  val cents = formatPredictionCents(price)
  val sideWord = if (isYes) "Yes" else "No"
  val label = if (large) "$sideWord  $cents" else "$sideWord $cents"
  val targetName = market.outcomeLabel ?: eventTitle

  Box(
    modifier =
      modifier
        .then(if (large) Modifier.height(48.dp) else Modifier.width(78.dp).height(34.dp))
        .clip(CircleShape)
        .background(if (isYes) CalovanColors.Positive else CalovanColors.NegativeMuted)
        .semantics { contentDescription = "Bet $sideWord on $targetName, $cents a share" }
        .clickable(role = Role.Button) {
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onClick()
        },
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      style =
        (if (large) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium)
          .copy(fontFeatureSettings = "tnum"),
      color = if (isYes) YesButtonContentColor else CalovanColors.Negative,
      maxLines = 1,
    )
  }
}

@Composable
private fun ProbabilityBar(yes: Double) {
  val share by
    animateFloatAsState(
      targetValue = yes.toFloat().coerceIn(0.02f, 0.98f),
      animationSpec = tween(220),
      label = "probabilityBar",
    )
  Row(
    modifier = Modifier.fillMaxWidth().height(6.dp),
    horizontalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Box(
      Modifier.weight(share).fillMaxSize().clip(CircleShape).background(CalovanColors.Positive),
    )
    Box(
      Modifier.weight(1f - share)
        .fillMaxSize()
        .clip(CircleShape)
        .background(CalovanColors.Negative.copy(alpha = 0.7f)),
    )
  }
}

internal fun openOutcomes(event: PredictionEvent): List<PredictionMarketOption> =
  event.markets
    .filter { it.status == PredictionMarketStatus.OPEN }
    .sortedByDescending { it.yesPriceUsd }

private val SameYearDateFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.US)
private val OtherYearDateFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

internal fun endsText(closeTimeMs: Long?): String? {
  if (closeTimeMs == null) return null
  val nowMs = System.currentTimeMillis()
  val leftSec = (closeTimeMs - nowMs) / 1_000L
  if (leftSec <= 0L) return null
  return when {
    leftSec < 3_600L -> "Ends in ${max(1L, leftSec / 60L)}m"
    leftSec < 86_400L -> "Ends in ${leftSec / 3_600L}h"
    leftSec < 7L * 86_400L -> "Ends in ${leftSec / 86_400L}d"
    else -> {
      val zone = ZoneId.systemDefault()
      val endDate = Instant.ofEpochMilli(closeTimeMs).atZone(zone).toLocalDate()
      val sameYear = endDate.year == LocalDate.now(zone).year
      val formatted =
        endDate.format(if (sameYear) SameYearDateFormatter else OtherYearDateFormatter)
      "Ends $formatted"
    }
  }
}
