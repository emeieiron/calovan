package xyz.mcxross.flare.feature.trade

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class RoomVoiceStatus {
  IDLE,
  CONNECTING,
  CONNECTED,
  ERROR,
}

sealed interface RoomVoiceCommand {
  data class Connect(val authToken: String, val startMuted: Boolean = true) : RoomVoiceCommand

  data class SetMuted(val muted: Boolean) : RoomVoiceCommand

  data class SelectAudioDevice(val deviceId: String) : RoomVoiceCommand

  data object Disconnect : RoomVoiceCommand
}

interface RoomVoiceController {
  val status: StateFlow<RoomVoiceStatus>
  val micMuted: StateFlow<Boolean>
  val error: StateFlow<String?>
  val activeSpeakerId: StateFlow<String?>
  val unmutedParticipantIds: StateFlow<Set<String>>
  val audioDevices: StateFlow<List<RoomAudioDevice>>
  val selectedAudioDeviceId: StateFlow<String?>

  fun connect(authToken: String, startMuted: Boolean = true)

  fun setMuted(muted: Boolean)

  fun selectAudioDevice(deviceId: String)

  fun disconnect()
}

@Composable expect fun rememberRoomVoiceController(): RoomVoiceController

@Composable expect fun RoomAudioBackgroundEffect(room: TradeRoomState?)

internal class NoopRoomVoiceController : RoomVoiceController {
  override val status = MutableStateFlow(RoomVoiceStatus.IDLE)
  override val micMuted = MutableStateFlow(true)
  override val error = MutableStateFlow<String?>(null)
  override val activeSpeakerId = MutableStateFlow<String?>(null)
  override val unmutedParticipantIds = MutableStateFlow<Set<String>>(emptySet())
  override val audioDevices = MutableStateFlow<List<RoomAudioDevice>>(emptyList())
  override val selectedAudioDeviceId = MutableStateFlow<String?>(null)

  override fun connect(authToken: String, startMuted: Boolean) {
    micMuted.value = startMuted
    status.value = RoomVoiceStatus.IDLE
  }

  override fun setMuted(muted: Boolean) {
    micMuted.value = muted
  }

  override fun selectAudioDevice(deviceId: String) {
    selectedAudioDeviceId.value = deviceId
  }

  override fun disconnect() {
    status.value = RoomVoiceStatus.IDLE
    micMuted.value = true
    error.value = null
    activeSpeakerId.value = null
    unmutedParticipantIds.value = emptySet()
    audioDevices.value = emptyList()
    selectedAudioDeviceId.value = null
  }
}
