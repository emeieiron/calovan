package com.calovan.app.feature.trade

import com.calovan.app.core.runSuspendCatching
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class ActiveRoomVoice(
  private val roomClient: TradeRoomClient?,
  private val scope: CoroutineScope,
  private val mutableRoom: MutableStateFlow<TradeRoomState?>,
  private val mutableVoiceCommands: MutableSharedFlow<RoomVoiceCommand>,
) {
  var voiceJob: Job? = null
  var voiceRefreshJob: Job? = null
  var voiceReconnectJob: Job? = null

  var lastVoiceTokenRoomId: String? = null

  fun toggleMic() {
    val room = mutableRoom.value ?: return
    val token = room.participantToken
    val client = roomClient
    if (token == null || client == null) {
      mutableRoom.update { it?.copy(micMuted = !it.micMuted) }
      return
    }
    when (room.voiceStatus) {
      RoomVoiceStatus.CONNECTED ->
        mutableVoiceCommands.tryEmit(RoomVoiceCommand.SetMuted(!room.micMuted))
      RoomVoiceStatus.CONNECTING -> Unit
      RoomVoiceStatus.IDLE,
      RoomVoiceStatus.ERROR -> connectVoice(room.roomId, token, startMuted = false)
    }
  }

  fun selectAudioDevice(deviceId: String) {
    mutableVoiceCommands.tryEmit(RoomVoiceCommand.SelectAudioDevice(deviceId))
  }

  fun updateVoiceState(
    status: RoomVoiceStatus,
    muted: Boolean,
    error: String?,
    activeSpeakerId: String?,
    unmutedParticipantIds: Set<String>,
    audioDevices: List<RoomAudioDevice>,
    selectedAudioDeviceId: String?,
  ) {
    mutableRoom.update { room ->
      room?.copy(
        voiceStatus = status,
        micMuted = muted,
        voiceError = error,
        activeSpeakerId = activeSpeakerId,
        unmutedParticipantIds = unmutedParticipantIds,
        audioDevices = audioDevices,
        selectedAudioDeviceId = selectedAudioDeviceId,
      )
    }
    when (status) {
      RoomVoiceStatus.CONNECTED,
      RoomVoiceStatus.IDLE -> {
        voiceReconnectJob?.cancel()
        voiceReconnectJob = null
      }
      RoomVoiceStatus.CONNECTING -> Unit
      RoomVoiceStatus.ERROR -> {
        val active = mutableRoom.value
        val token = active?.participantToken
        if (
          active != null && active.connected && token != null && voiceReconnectJob?.isActive != true
        ) {
          voiceReconnectJob = scope.launch {
            delay(VOICE_RECONNECT_DELAY_MS)
            val current =
              mutableRoom.value?.takeIf {
                it.roomId == active.roomId &&
                  it.connected &&
                  it.voiceStatus == RoomVoiceStatus.ERROR
              } ?: return@launch
            connectVoice(current.roomId, token, startMuted = current.micMuted)
          }
        }
      }
    }
  }

  fun connectVoiceListenOnly(roomId: String, participantToken: String) {
    connectVoice(roomId, participantToken, startMuted = true)
  }

  private fun connectVoice(roomId: String, participantToken: String, startMuted: Boolean) {
    val client = roomClient ?: return
    if (
      voiceJob?.isActive == true &&
        lastVoiceTokenRoomId == roomId &&
        mutableRoom.value?.voiceStatus == RoomVoiceStatus.CONNECTING
    ) {
      return
    }
    lastVoiceTokenRoomId = roomId
    voiceJob?.cancel()
    mutableRoom.update { state ->
      state
        ?.takeIf { it.roomId == roomId }
        ?.copy(voiceStatus = RoomVoiceStatus.CONNECTING, voiceError = null)
    }
    voiceJob = scope.launch {
      runSuspendCatching { client.requestVoiceToken(roomId, participantToken) }
        .onSuccess { voice ->
          val active = mutableRoom.value
          if (active?.roomId == roomId) {
            mutableVoiceCommands.tryEmit(
              RoomVoiceCommand.Connect(voice.token, startMuted = startMuted),
            )
            scheduleVoiceTokenRefresh(roomId, participantToken, voice.expiresOn)
          }
        }
        .onFailure { err ->
          mutableRoom.update { state ->
            state
              ?.takeIf { it.roomId == roomId }
              ?.copy(
                voiceStatus = RoomVoiceStatus.ERROR,
                micMuted = true,
                voiceError = err.message ?: "Room audio could not connect.",
              )
          }
        }
    }
  }

  private fun scheduleVoiceTokenRefresh(
    roomId: String,
    participantToken: String,
    expiresOnIso: String,
  ) {
    voiceRefreshJob?.cancel()
    val nowMs = Clock.System.now().toEpochMilliseconds()
    val expiresAtMs = runCatching { Instant.parse(expiresOnIso).toEpochMilliseconds() }.getOrNull()
    val delayMs =
      if (expiresAtMs != null) {
        (expiresAtMs - nowMs - VOICE_TOKEN_REFRESH_MARGIN_MS).coerceIn(
          MIN_VOICE_REFRESH_DELAY_MS,
          MAX_VOICE_REFRESH_DELAY_MS,
        )
      } else {
        DEFAULT_VOICE_REFRESH_DELAY_MS
      }
    voiceRefreshJob = scope.launch {
      delay(delayMs)
      val active = mutableRoom.value?.takeIf { it.roomId == roomId } ?: return@launch
      connectVoice(roomId, participantToken, startMuted = active.micMuted)
    }
  }

  private companion object {
    const val VOICE_TOKEN_REFRESH_MARGIN_MS = 120_000L
    const val MIN_VOICE_REFRESH_DELAY_MS = 30_000L
    const val MAX_VOICE_REFRESH_DELAY_MS = 12 * 60_000L
    const val DEFAULT_VOICE_REFRESH_DELAY_MS = 12 * 60_000L
    const val VOICE_RECONNECT_DELAY_MS = 3_000L
  }
}
