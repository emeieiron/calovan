package com.calovan.app.feature.trade

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.calovan.app.design.rememberReducedMotion
import flare.shared.generated.resources.Res
import io.github.alexzhirkevich.compottie.LottieCompositionSpec
import io.github.alexzhirkevich.compottie.rememberLottieComposition
import io.github.alexzhirkevich.compottie.rememberLottiePainter

/** What the join sheet is doing, which the animation acts out. */
enum class RoomVoicesMood { IDLE, TYPING, READY, JOINING, FAILED }

/** Frame ranges in room_voices.json. */
private enum class Segment(val from: Float, val to: Float) {
  IDLE(0f, 180f),
  TYPING(180f, 300f),
  READY_IN(300f, 330f),
  READY(330f, 510f),
  JOINING(510f, 630f),
  ERROR(630f, 690f),
  READY_OUT(690f, 720f),
}

private const val FRAMES_PER_SECOND = 60f

/** A still that still says the right thing when animations are off. */
private fun still(mood: RoomVoicesMood): Float =
  when (mood) {
    RoomVoicesMood.IDLE, RoomVoicesMood.TYPING -> 90f
    RoomVoicesMood.READY -> 390f
    RoomVoicesMood.JOINING -> 540f
    RoomVoicesMood.FAILED -> 689f
  }

/**
 * People in a room taking turns to talk. It livens up while a code is typed, saves a lime seat for
 * you once the code is valid, ripples while joining, and falls flat if joining fails.
 */
@Composable
fun RoomVoices(mood: RoomVoicesMood, modifier: Modifier = Modifier) {
  val reducedMotion = rememberReducedMotion()
  val haptics = LocalHapticFeedback.current
  val composition by rememberLottieComposition {
    LottieCompositionSpec.JsonString(Res.readBytes("files/room_voices.json").decodeToString())
  }
  val frame = remember { Animatable(0f) }
  // Whether the seat for you is showing, which decides how the next move starts.
  var seated by remember { mutableStateOf(false) }
  var shown by remember { mutableStateOf<RoomVoicesMood?>(null) }

  LaunchedEffect(mood) {
    val previous = shown
    shown = mood
    if (previous != null && previous != mood) {
      when (mood) {
        RoomVoicesMood.READY -> haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        RoomVoicesMood.FAILED -> haptics.performHapticFeedback(HapticFeedbackType.Reject)
        else -> Unit
      }
    }
    val wasSeated = seated
    if (reducedMotion) {
      seated = mood == RoomVoicesMood.READY || mood == RoomVoicesMood.JOINING
      frame.snapTo(still(mood))
      return@LaunchedEffect
    }
    when (mood) {
      RoomVoicesMood.IDLE, RoomVoicesMood.TYPING -> {
        seated = false
        if (wasSeated) frame.playOnce(Segment.READY_OUT)
        frame.loop(if (mood == RoomVoicesMood.IDLE) Segment.IDLE else Segment.TYPING)
      }
      RoomVoicesMood.READY, RoomVoicesMood.JOINING -> {
        seated = true
        if (!wasSeated) frame.playOnce(Segment.READY_IN)
        frame.loop(if (mood == RoomVoicesMood.READY) Segment.READY else Segment.JOINING)
      }
      // Ends on its last frame: the group back in place, the voices flat.
      RoomVoicesMood.FAILED -> {
        seated = false
        frame.playOnce(Segment.ERROR)
      }
    }
  }

  Image(
    painter =
      rememberLottiePainter(
        composition = composition,
        progress = {
          val c = composition ?: return@rememberLottiePainter 0f
          ((frame.value - c.startFrame) / (c.endFrame - c.startFrame)).coerceIn(0f, 1f)
        },
      ),
    contentDescription = null,
    modifier = modifier,
  )
}

private suspend fun Animatable<Float, *>.playOnce(segment: Segment) {
  snapTo(segment.from)
  animateTo(
    segment.to,
    tween(((segment.to - segment.from) / FRAMES_PER_SECOND * 1000).toInt(), easing = LinearEasing),
  )
}

private suspend fun Animatable<Float, *>.loop(segment: Segment) {
  while (true) playOnce(segment)
}
