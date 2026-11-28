package xyz.mcxross.flare.feature.trade

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

interface IosRoomVoiceDelegate {
  fun connect(authToken: String, startMuted: Boolean)

  fun setMuted(muted: Boolean)

  fun selectAudioDevice(deviceId: String)

  fun disconnect()
}

/**
 * Singleton callback bridge between Swift's RealtimeKit iOS SDK adapter and shared Kotlin state.
 */
object IosRoomVoiceBridge {
  private var delegate: IosRoomVoiceDelegate? = null
  private val mutableStatus = MutableStateFlow(RoomVoiceStatus.IDLE)
  private val mutableMicMuted = MutableStateFlow(true)
  private val mutableError = MutableStateFlow<String?>(null)
  private val mutableActiveSpeakerId = MutableStateFlow<String?>(null)
  private val mutableUnmutedIds = MutableStateFlow<Set<String>>(emptySet())
  private val mutableAudioDevices = MutableStateFlow<List<RoomAudioDevice>>(emptyList())
  private val mutableSelectedAudioDeviceId = MutableStateFlow<String?>(null)

  val status: StateFlow<RoomVoiceStatus> = mutableStatus
  val micMuted: StateFlow<Boolean> = mutableMicMuted
  val error: StateFlow<String?> = mutableError
  val activeSpeakerId: StateFlow<String?> = mutableActiveSpeakerId
  val unmutedParticipantIds: StateFlow<Set<String>> = mutableUnmutedIds
  val audioDevices: StateFlow<List<RoomAudioDevice>> = mutableAudioDevices
  val selectedAudioDeviceId: StateFlow<String?> = mutableSelectedAudioDeviceId

  fun register(delegate: IosRoomVoiceDelegate) {
    this.delegate = delegate
  }

  fun connect(authToken: String, startMuted: Boolean) {
    val active = delegate ?: return
    active.connect(authToken, startMuted)
  }

  fun setMuted(muted: Boolean) {
    val active = delegate
    if (active == null) {
      mutableMicMuted.value = muted
      return
    }
    active.setMuted(muted)
  }

  fun selectAudioDevice(deviceId: String) {
    val active = delegate
    if (active == null) {
      mutableSelectedAudioDeviceId.value = deviceId
      return
    }
    active.selectAudioDevice(deviceId)
  }

  fun disconnect() {
    delegate?.disconnect()
    mutableStatus.value = RoomVoiceStatus.IDLE
    mutableMicMuted.value = true
    mutableError.value = null
    mutableActiveSpeakerId.value = null
    mutableUnmutedIds.value = emptySet()
    mutableAudioDevices.value = emptyList()
    mutableSelectedAudioDeviceId.value = null
  }

  fun onStatusChanged(statusName: String, error: String? = null) {
    mutableStatus.value =
      when (statusName.uppercase()) {
        "CONNECTING" -> RoomVoiceStatus.CONNECTING
        "CONNECTED" -> RoomVoiceStatus.CONNECTED
        "ERROR" -> RoomVoiceStatus.ERROR
        else -> RoomVoiceStatus.IDLE
      }
    mutableError.value = error
  }

  fun onMicMutedChanged(muted: Boolean) {
    mutableMicMuted.value = muted
  }

  fun onActiveSpeakerChanged(participantId: String?) {
    mutableActiveSpeakerId.value = participantId?.takeIf { it.isNotBlank() }
  }

  fun onUnmutedParticipantsChanged(ids: List<String>) {
    mutableUnmutedIds.value = ids.filter { it.isNotBlank() }.toSet()
  }

  fun onAudioDevicesChanged(
    deviceIds: List<String>,
    deviceLabels: List<String>,
    selectedId: String?,
  ) {
    val count = minOf(deviceIds.size, deviceLabels.size)
    mutableAudioDevices.value =
      (0 until count).map { i -> RoomAudioDevice(id = deviceIds[i], label = deviceLabels[i]) }
    mutableSelectedAudioDeviceId.value = selectedId?.takeIf { it.isNotBlank() }
  }
}

@Composable
actual fun rememberRoomVoiceController(): RoomVoiceController {
  val controller = remember { IosRoomVoiceController() }
  DisposableEffect(controller) { onDispose { controller.disconnect() } }
  return controller
}

@Composable actual fun RoomAudioBackgroundEffect(room: TradeRoomState?) = Unit

private class IosRoomVoiceController : RoomVoiceController {
  override val status: StateFlow<RoomVoiceStatus> = IosRoomVoiceBridge.status
  override val micMuted: StateFlow<Boolean> = IosRoomVoiceBridge.micMuted
  override val error: StateFlow<String?> = IosRoomVoiceBridge.error
  override val activeSpeakerId: StateFlow<String?> = IosRoomVoiceBridge.activeSpeakerId
  override val unmutedParticipantIds: StateFlow<Set<String>> =
    IosRoomVoiceBridge.unmutedParticipantIds
  override val audioDevices: StateFlow<List<RoomAudioDevice>> = IosRoomVoiceBridge.audioDevices
  override val selectedAudioDeviceId: StateFlow<String?> = IosRoomVoiceBridge.selectedAudioDeviceId

  override fun connect(authToken: String, startMuted: Boolean) {
    IosRoomVoiceBridge.connect(authToken, startMuted)
  }

  override fun setMuted(muted: Boolean) {
    IosRoomVoiceBridge.setMuted(muted)
  }

  override fun selectAudioDevice(deviceId: String) {
    IosRoomVoiceBridge.selectAudioDevice(deviceId)
  }

  override fun disconnect() {
    IosRoomVoiceBridge.disconnect()
  }
}
