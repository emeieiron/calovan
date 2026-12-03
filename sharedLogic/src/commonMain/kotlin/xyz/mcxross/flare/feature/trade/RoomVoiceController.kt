package xyz.mcxross.flare.feature.trade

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
