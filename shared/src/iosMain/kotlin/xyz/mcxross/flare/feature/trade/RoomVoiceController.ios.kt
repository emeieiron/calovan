package xyz.mcxross.flare.feature.trade

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember

@Composable
actual fun rememberRoomVoiceController(): RoomVoiceController {
  val controller = remember { NoopRoomVoiceController() }
  DisposableEffect(controller) { onDispose { controller.disconnect() } }
  return controller
}
