package com.calovan.app.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * A pill track the thumb drags across to confirm high-intent actions such as placing an order.
 * Releasing short of the end springs the thumb back; TalkBack exposes a direct click action.
 */
@Composable
fun SlideToConfirm(
  label: String,
  tint: Color,
  onTint: Color,
  onConfirm: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  working: Boolean = false,
) {
  val reducedMotion = rememberReducedMotion()
  val haptics = LocalHapticFeedback.current
  val density = LocalDensity.current
  val scope = rememberCoroutineScope()
  val latestOnConfirm by rememberUpdatedState(onConfirm)
  val latestEnabled by rememberUpdatedState(enabled)
  val latestWorking by rememberUpdatedState(working)

  val height = 58.dp
  val inset = 4.dp
  val thumbSize = height - inset * 2
  val thumbPx = with(density) { thumbSize.toPx() }
  val insetPx = with(density) { inset.toPx() }
  val rubberBandLimitPx = with(density) { 24.dp.toPx() }
  val flingVelocityPx = with(density) { 420.dp.toPx() }

  val offset = remember { Animatable(0f) }
  var dragging by remember { mutableStateOf(false) }
  var confirmed by remember { mutableStateOf(false) }
  val settleSpec = remember {
    spring<Float>(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)
  }

  LaunchedEffect(working) {
    if (!working && confirmed) {
      confirmed = false
      offset.animateTo(0f, settleSpec)
    }
  }
  LaunchedEffect(enabled) {
    if (!enabled && !working && offset.value != 0f) {
      offset.animateTo(0f, settleSpec)
    }
  }

  val thumbScale by
    animateFloatAsState(
      targetValue = if (dragging && !reducedMotion) 1.06f else 1f,
      animationSpec = settleSpec,
      label = "slideThumbScale",
    )

  BoxWithConstraints(
    modifier =
      modifier
        .fillMaxWidth()
        .height(height)
        .clip(CircleShape)
        .background(tint.copy(alpha = if (enabled) 0.16f else 0.07f))
        .semantics(mergeDescendants = true) {
          contentDescription = label
          role = Role.Button
          onClick(label = label) {
            if (latestEnabled && !latestWorking) {
              latestOnConfirm()
              true
            } else {
              false
            }
          }
        },
    contentAlignment = Alignment.CenterStart,
  ) {
    val widthPx = with(density) { maxWidth.toPx() }
    val travelPx = (widthPx - thumbPx - insetPx * 2f).coerceAtLeast(1f)
    val currentOffset = offset.value
    val progress = (currentOffset / travelPx).coerceIn(0f, 1f)

    // Poured track fill following the thumb.
    val fillWidthDp =
      with(density) { (thumbPx + insetPx * 2f + currentOffset).coerceAtLeast(0f).toDp() }
    Box(
      modifier =
        Modifier.width(fillWidthDp)
          .fillMaxHeight()
          .clip(CircleShape)
          .background(tint.copy(alpha = if (enabled) 0.22f else 0f)),
    )

    Box(
      modifier = Modifier.fillMaxSize().padding(start = thumbSize),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = if (enabled) tint else CalovanColors.TextDisabled,
        maxLines = 1,
        modifier = Modifier.graphicsLayer { alpha = (1f - progress * 1.4f).coerceIn(0f, 1f) },
      )
    }

    Box(
      modifier =
        Modifier.offset { IntOffset((insetPx + offset.value).roundToInt(), 0) }
          .size(thumbSize)
          .graphicsLayer {
            scaleX = thumbScale
            scaleY = thumbScale
          }
          .clip(CircleShape)
          .background(if (enabled) tint else CalovanColors.Elevated)
          .pointerInput(travelPx, enabled, working) {
            if (!enabled || working) return@pointerInput
            var rawOffset = 0f
            val velocityTracker = VelocityTracker()
            detectHorizontalDragGestures(
              onDragStart = {
                rawOffset = offset.value
                velocityTracker.resetTracking()
                dragging = true
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              },
              onHorizontalDrag = { change, dragAmount ->
                change.consume()
                velocityTracker.addPosition(change.uptimeMillis, change.position)
                rawOffset = (rawOffset + dragAmount).coerceAtLeast(0f)
                val target =
                  if (rawOffset <= travelPx) {
                    rawOffset
                  } else {
                    val over = rawOffset - travelPx
                    travelPx + rubberBand(over, rubberBandLimitPx)
                  }
                scope.launch { offset.snapTo(target) }
              },
              onDragCancel = {
                dragging = false
                scope.launch { offset.animateTo(0f, settleSpec) }
              },
              onDragEnd = {
                dragging = false
                val velocityX = velocityTracker.calculateVelocity().x
                val flung = velocityX >= flingVelocityPx
                if (
                  offset.value >= travelPx * 0.92f || (flung && offset.value >= travelPx * 0.6f)
                ) {
                  confirmed = true
                  haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                  scope.launch { offset.animateTo(travelPx, settleSpec) }
                  latestOnConfirm()
                } else {
                  scope.launch { offset.animateTo(0f, settleSpec) }
                }
              },
            )
          },
      contentAlignment = Alignment.Center,
    ) {
      if (working) {
        CircularProgressIndicator(
          color = onTint,
          strokeWidth = 2.dp,
          modifier = Modifier.size(20.dp),
        )
      } else {
        Icon(
          imageVector = CalovanIcons.ArrowForward,
          contentDescription = null,
          tint = if (enabled) onTint else CalovanColors.TextDisabled,
          modifier = Modifier.size(20.dp),
        )
      }
    }
  }
}

private fun rubberBand(distance: Float, limit: Float): Float {
  if (distance <= 0f || limit <= 0f) return 0f
  return (limit * distance) / (distance + limit)
}
