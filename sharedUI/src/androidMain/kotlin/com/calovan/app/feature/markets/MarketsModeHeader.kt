package com.calovan.app.feature.markets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanRadius
import kotlin.math.abs

/**
 * Single typographic mode header (`Perps ▾ Spot Predictions`) with Room & Search actions.
 * Continuously interpolates title emphasis from the pager's live scroll offset, scales cleanly on
 * narrow screens so all modes stay on one line, and embeds the category dropdown directly into the
 * active mode title.
 */
@Composable
internal fun MarketsModeHeader(
  instruments: List<MarketInstrumentFilter>,
  pagerState: PagerState,
  categoryOptions: (MarketInstrumentFilter) -> List<String>,
  selectedCategories: Map<MarketInstrumentFilter, String>,
  onSelectMode: (Int) -> Unit,
  onSelectCategory: (String?, MarketInstrumentFilter) -> Unit,
  onOpenJoinRoom: () -> Unit,
  onOpenSearch: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .padding(start = 24.dp, end = 12.dp, top = 16.dp, bottom = 8.dp)
        .heightIn(min = 44.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    BoxWithConstraints(modifier = Modifier.weight(1f)) {
      val density = LocalDensity.current
      val textMeasurer = rememberTextMeasurer()
      val baseStyle = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Medium)
      val activePage =
        if (instruments.isEmpty()) 0 else pagerState.currentPage.coerceIn(instruments.indices)
      val modeItems = instruments.mapIndexed { index, instrument ->
        val options = categoryOptions(instrument)
        val hasFilter = options.size >= 2
        val isActive = index == activePage
        val selectedCategory = selectedCategories[instrument]
        val label =
          if (isActive && selectedCategory != null) {
            marketCategoryLabel(selectedCategory)
          } else {
            instrumentModeTitle(instrument)
          }
        ModeHeaderItem(
          index = index,
          instrument = instrument,
          label = label,
          options = options,
          hasFilter = hasFilter,
          isActive = isActive,
          selectedCategory = selectedCategory,
        )
      }
      val maxWidthPx = with(density) { (maxWidth - 4.dp).toPx() }.coerceAtLeast(1f)
      val fontSizeSp =
        remember(modeItems.map { it.label to it.hasFilter }, maxWidthPx, baseStyle) {
          val candidates = listOf(28, 26, 24, 22, 20, 18)
          candidates.firstOrNull { sp ->
            val style = baseStyle.copy(fontSize = sp.sp, lineHeight = (sp + 6).sp)
            val gapPx = with(density) { (sp * 0.56f).dp.toPx() }
            val chevronExtraPx =
              with(density) { (4.dp + (sp * 0.50f).coerceAtLeast(13f).dp).toPx() }
            val totalWidth =
              modeItems.foldIndexed(0f) { i, acc, item ->
                val textW = textMeasurer.measure(text = item.label, style = style).size.width
                val extra = if (item.hasFilter) chevronExtraPx else 0f
                val gap = if (i == 0) 0f else gapPx
                acc + gap + textW + extra
              }
            totalWidth <= maxWidthPx
          } ?: 18
        }
      val labelStyle = baseStyle.copy(fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp + 6).sp)
      val itemSpacing = (fontSizeSp * 0.56f).dp
      val chevronSize = (fontSizeSp * 0.50f).coerceAtLeast(13f).dp

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(itemSpacing),
      ) {
        modeItems.forEach { item ->
          var menuExpanded by remember(item.instrument) { mutableStateOf(false) }
          val interaction = remember { MutableInteractionSource() }
          Box {
            Row(
              modifier =
                Modifier.semantics {
                    selected = item.isActive
                    contentDescription =
                      if (item.isActive && item.hasFilter) {
                        "${item.label}, filter categories"
                      } else {
                        item.label
                      }
                  }
                  .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Tab,
                  ) {
                    if (item.isActive && item.hasFilter) {
                      menuExpanded = true
                    } else {
                      onSelectMode(item.index)
                    }
                  }
                  .graphicsLayer {
                    val position = pagerState.currentPage + pagerState.currentPageOffsetFraction
                    val emphasis = (1f - abs(position - item.index)).coerceIn(0f, 1f)
                    alpha = 0.35f + 0.65f * emphasis
                  },
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Text(
                text = item.label,
                style = labelStyle,
                color = CalovanColors.TextPrimary,
                maxLines = 1,
                softWrap = false,
              )
              if (item.hasFilter) {
                Icon(
                  imageVector = CalovanIcons.ChevronDown,
                  contentDescription = null,
                  tint =
                    if (item.isActive && item.selectedCategory != null) CalovanColors.Positive
                    else CalovanColors.TextSecondary,
                  modifier = Modifier.size(chevronSize).padding(top = 1.dp),
                )
              }
            }
            if (item.isActive && item.hasFilter) {
              DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = CalovanColors.Surface,
                shape = RoundedCornerShape(CalovanRadius.Md),
                border = BorderStroke(1.dp, CalovanColors.BorderSubtle),
              ) {
                val allSelected = item.selectedCategory == null
                DropdownMenuItem(
                  text = {
                    Text(
                      text = "All ${instrumentModeTitle(item.instrument)}",
                      style = MaterialTheme.typography.bodyMedium,
                      color =
                        if (allSelected) CalovanColors.TextPrimary else CalovanColors.TextSecondary,
                    )
                  },
                  trailingIcon =
                    if (allSelected) {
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
                    onSelectCategory(null, item.instrument)
                  },
                )
                item.options.forEach { option ->
                  val isSelected = item.selectedCategory == option
                  DropdownMenuItem(
                    text = {
                      Text(
                        text = marketCategoryLabel(option),
                        style = MaterialTheme.typography.bodyMedium,
                        color =
                          if (isSelected) CalovanColors.TextPrimary else CalovanColors.TextSecondary,
                      )
                    },
                    trailingIcon =
                      if (isSelected) {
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
                      onSelectCategory(option, item.instrument)
                    },
                  )
                }
              }
            }
          }
        }
      }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
      IconButton(
        onClick = onOpenJoinRoom,
        modifier = Modifier.size(44.dp).semantics { contentDescription = "Join live room" },
      ) {
        Icon(CalovanIcons.Room, null, tint = CalovanColors.TextPrimary)
      }
      IconButton(
        onClick = onOpenSearch,
        modifier = Modifier.size(44.dp).semantics { contentDescription = "Search markets" },
      ) {
        Icon(CalovanIcons.Search, null, tint = CalovanColors.TextPrimary)
      }
    }
  }
}

private data class ModeHeaderItem(
  val index: Int,
  val instrument: MarketInstrumentFilter,
  val label: String,
  val options: List<String>,
  val hasFilter: Boolean,
  val isActive: Boolean,
  val selectedCategory: String?,
)

private fun instrumentModeTitle(instrument: MarketInstrumentFilter): String =
  when (instrument) {
    MarketInstrumentFilter.PERPETUALS -> "Perps"
    MarketInstrumentFilter.SPOT -> "Spot"
    MarketInstrumentFilter.PREDICTIONS -> "Predictions"
  }
