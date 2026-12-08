package com.calovan.app.feature.onboarding

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.calovan.app.design.CalovanButton
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanRadius
import com.calovan.app.design.CalovanSpinner
import com.calovan.app.design.ProtectFromScreenCapture
import com.calovan.app.design.rememberReducedMotion
import kotlinx.coroutines.delay

@Composable
internal fun BackupStep(state: OnboardingUiState, onIntent: (OnboardingIntent) -> Unit) {
  ProtectFromScreenCapture()
  val count = state.backupWords.size.takeIf { it > 0 } ?: 12
  StepLayout(
    title = "Your recovery phrase",
    subtitle =
      "These $count words are the only way to restore your account. Write them down in order and " +
        "keep them offline.",
    actions = {
      SetupActions(state, onIntent) {
        if (!state.backupRevealed) {
          Text(
            "Reveal your phrase and write it down to continue.",
            Modifier.fillMaxWidth(),
            color = CalovanColors.TextSecondary,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
          )
        }
        CalovanButton(
          "I’ve written it down",
          { onIntent(OnboardingIntent.ReviewBackup) },
          Modifier.fillMaxWidth(),
          enabled = state.backupRevealed && state.backupWords.isNotEmpty() && !state.busy,
        )
      }
    },
  ) {
    PhraseCard(
      words = state.backupWords,
      count = count,
      revealed = state.backupRevealed,
      working = state.busy,
      onReveal = { onIntent(OnboardingIntent.RevealBackup) },
    )
    Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      Icon(
        CalovanIcons.Shield,
        contentDescription = null,
        Modifier.size(18.dp),
        tint = CalovanColors.TextTertiary,
      )
      Text(
        "Anyone with these words controls your account. Calovan will never ask for them.",
        style = MaterialTheme.typography.bodySmall,
        color = CalovanColors.TextSecondary,
      )
    }
  }
}

/**
 * The recovery phrase, numbered down two columns the way it's written on paper. It stays covered
 * until the person asks to see it, then the words surface one after another, in the order they're
 * written.
 */
@Composable
private fun PhraseCard(
  words: List<String>,
  count: Int,
  revealed: Boolean,
  working: Boolean,
  onReveal: () -> Unit,
) {
  val reduceMotion = rememberReducedMotion()
  val shown = revealed && words.isNotEmpty()
  val reveal = remember { Animatable(if (shown) 1f else 0f) }
  LaunchedEffect(shown) {
    when {
      !shown -> reveal.snapTo(0f)
      reduceMotion -> reveal.snapTo(1f)
      else -> reveal.animateTo(1f, tween(1_100, easing = LinearEasing))
    }
  }
  val shape = RoundedCornerShape(CalovanRadius.Lg)
  Box(
    Modifier.fillMaxWidth()
      .clip(shape)
      .background(CalovanColors.Surface)
      .border(1.dp, CalovanColors.BorderSubtle, shape),
  ) {
    val rows = (count + 1) / 2
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
      for (column in 0..1) {
        Column(Modifier.weight(1f)) {
          for (row in 0 until rows) {
            val index = column * rows + row
            if (index < count)
              PhraseWord(index, words.getOrNull(index)) { wordReveal(reveal.value, index, count) }
          }
        }
      }
    }
    if (!shown) {
      Box(
        Modifier.matchParentSize()
          .background(CalovanColors.Surface.copy(alpha = 0.86f))
          .clickable(
            enabled = !working,
            role = Role.Button,
            onClickLabel = "Reveal recovery phrase",
            onClick = onReveal,
          ),
        contentAlignment = Alignment.Center,
      ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          Box(
            Modifier.size(52.dp).clip(CircleShape).background(CalovanColors.Elevated),
            contentAlignment = Alignment.Center,
          ) {
            if (working) {
              CalovanSpinner(size = 20.dp, color = CalovanColors.Positive)
            } else {
              Icon(
                CalovanIcons.Show,
                contentDescription = null,
                Modifier.size(22.dp),
                tint = CalovanColors.Positive,
              )
            }
          }
          Text(
            "Tap to reveal",
            Modifier.padding(top = 12.dp),
            style = MaterialTheme.typography.labelLarge,
          )
          Text(
            "Make sure no one can see your screen.",
            Modifier.padding(top = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = CalovanColors.TextTertiary,
          )
        }
      }
    }
  }
}

/** How far word [index] has surfaced as the reveal runs from 0 to 1. */
private fun wordReveal(progress: Float, index: Int, count: Int): Float {
  val start = index.toFloat() / count * 0.55f
  return FastOutSlowInEasing.transform(((progress - start) / 0.45f).coerceIn(0f, 1f))
}

// Word-like lengths for the covered placeholders, so the card looks like a phrase before it's
// shown.
private val PlaceholderWidths = listOf(56, 72, 48, 64, 80, 52, 68, 44, 76, 60, 50, 70)

@Composable
private fun PhraseWord(index: Int, word: String?, reveal: () -> Float) {
  Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(
      (index + 1).toString().padStart(2, '0'),
      Modifier.width(30.dp),
      style = MaterialTheme.typography.labelMedium,
      color = CalovanColors.TextTertiary,
    )
    Box(contentAlignment = Alignment.CenterStart) {
      Box(
        Modifier.width(PlaceholderWidths[index % PlaceholderWidths.size].dp)
          .height(10.dp)
          .graphicsLayer { alpha = 1f - reveal() }
          .background(CalovanColors.Elevated, RoundedCornerShape(CalovanRadius.Xxs)),
      )
      if (word != null) {
        Text(
          word,
          Modifier.graphicsLayer {
            val shown = reveal()
            alpha = shown
            translationY = (1f - shown) * 6.dp.toPx()
          },
          style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
        )
      }
    }
  }
}

@Composable
internal fun ConfirmBackupStep(state: OnboardingUiState, onIntent: (OnboardingIntent) -> Unit) {
  ProtectFromScreenCapture()
  val confirmed =
    state.confirmationIndices.isNotEmpty() &&
      state.confirmationIndices.all { state.confirmations[it] == state.backupWords.getOrNull(it) }
  StepLayout(
    title = "Confirm your phrase",
    subtitle = "Tap the right word for each position.",
    actions = {
      SetupActions(state, onIntent) {
        CalovanButton(
          "Confirm",
          { onIntent(OnboardingIntent.ConfirmBackup) },
          Modifier.fillMaxWidth(),
          enabled = confirmed,
          working = state.busy,
        )
      }
    },
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
      for (index in state.confirmationIndices) {
        WordQuestion(
          position = index + 1,
          options = state.confirmationOptions[index].orEmpty(),
          answer = state.backupWords.getOrNull(index),
          chosen = state.confirmations[index],
          enabled = !state.busy,
        ) {
          onIntent(OnboardingIntent.ChangeConfirmation(index, it))
        }
      }
    }
  }
}

/**
 * One position to confirm, with three words to choose from. The right one locks in; a wrong one
 * shakes and clears, so there's nothing to type and no typo to trip on.
 */
@Composable
private fun WordQuestion(
  position: Int,
  options: List<String>,
  answer: String?,
  chosen: String?,
  enabled: Boolean,
  onChoose: (String) -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  var missed by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(missed) {
    if (missed != null) {
      delay(700)
      missed = null
    }
  }
  Column {
    Text(
      "Word $position",
      style = MaterialTheme.typography.labelMedium,
      color = CalovanColors.TextSecondary,
    )
    Row(
      Modifier.fillMaxWidth().padding(top = 10.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      for (option in options) {
        WordChoice(
          word = option,
          correct = chosen == option,
          missed = missed == option,
          faded = chosen != null && chosen != option,
          enabled = enabled && chosen == null,
          modifier = Modifier.weight(1f),
        ) {
          if (option == answer) {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
          } else {
            haptics.performHapticFeedback(HapticFeedbackType.Reject)
            missed = option
          }
          onChoose(option)
        }
      }
    }
  }
}

@Composable
private fun WordChoice(
  word: String,
  correct: Boolean,
  missed: Boolean,
  faded: Boolean,
  enabled: Boolean,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  val reduceMotion = rememberReducedMotion()
  val shake = remember { Animatable(0f) }
  LaunchedEffect(missed) {
    if (missed && !reduceMotion) {
      shake.animateTo(
        0f,
        keyframes {
          durationMillis = 360
          -8f at 50
          8f at 110
          -6f at 170
          5f at 230
          -2f at 290
        },
      )
    }
  }
  val container by
    animateColorAsState(
      when {
        correct -> CalovanColors.PositiveMuted
        missed -> CalovanColors.NegativeMuted
        else -> CalovanColors.Surface
      },
      label = "Word container",
    )
  val border by
    animateColorAsState(
      when {
        correct -> CalovanColors.Positive
        missed -> CalovanColors.Negative
        else -> CalovanColors.BorderDefault
      },
      label = "Word border",
    )
  val content by
    animateColorAsState(
      when {
        correct -> CalovanColors.Positive
        missed -> CalovanColors.Negative
        else -> CalovanColors.TextPrimary
      },
      label = "Word text",
    )
  val shape = RoundedCornerShape(CalovanRadius.Md)
  Box(
    modifier
      .height(52.dp)
      .graphicsLayer {
        translationX = shake.value.dp.toPx()
        alpha = if (faded) 0.4f else 1f
      }
      .clip(shape)
      .background(container)
      .border(1.dp, border, shape)
      .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (correct)
        Icon(CalovanIcons.Check, contentDescription = null, Modifier.size(16.dp), tint = content)
      Text(word, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1)
    }
  }
}
