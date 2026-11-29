package xyz.mcxross.flare.feature.trade

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.media.AudioManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.cloudflare.realtimekit.RealtimeKitClient
import com.cloudflare.realtimekit.RealtimeKitMeetingBuilder
import com.cloudflare.realtimekit.RtkMeetingRoomEventListener
import com.cloudflare.realtimekit.RtkParticipant
import com.cloudflare.realtimekit.media.AudioDevice
import com.cloudflare.realtimekit.meta.SocketConnectionState
import com.cloudflare.realtimekit.meta.SocketState
import com.cloudflare.realtimekit.models.RtkMeetingInfo
import com.cloudflare.realtimekit.participants.RtkParticipants
import com.cloudflare.realtimekit.participants.RtkParticipantsEventListener
import com.cloudflare.realtimekit.participants.RtkRemoteParticipant
import com.cloudflare.realtimekit.self.RtkSelfEventListener
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
actual fun rememberRoomVoiceController(): RoomVoiceController {
  val context = LocalContext.current
  val holder = remember(context) { mutableListOf<AndroidRoomVoiceController?>() }
  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      holder.firstOrNull()?.onMicPermissionResult(granted)
    }
  val controller =
    remember(context, permissionLauncher) {
      AndroidRoomVoiceController(
          appContext = context.applicationContext,
          activityProvider = { context.findActivity() },
          hasMicPermission = {
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
              PackageManager.PERMISSION_GRANTED
          },
          requestMicPermission = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
        )
        .also {
          holder.clear()
          holder.add(it)
        }
    }
  DisposableEffect(controller) { onDispose { controller.disconnect() } }
  return controller
}

@Composable
actual fun RoomAudioBackgroundEffect(room: TradeRoomState?) {
  val context = LocalContext.current
  val roomId = room?.roomId
  val symbol = room?.marketSymbol.orEmpty().ifBlank { "Live room" }
  val count = room?.participants?.size ?: 0
  val micMuted = room?.micMuted ?: true
  val voiceStatus = room?.voiceStatus ?: RoomVoiceStatus.IDLE
  LaunchedEffect(roomId, symbol, count, micMuted, voiceStatus) {
    val active =
      roomId != null &&
        (voiceStatus == RoomVoiceStatus.CONNECTED || voiceStatus == RoomVoiceStatus.CONNECTING)
    val hasMicPermission =
      ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    RoomAudioForegroundService.sync(
      context = context,
      active = active,
      symbol = symbol,
      participantCount = count,
      micMuted = micMuted,
      hasMicPermission = hasMicPermission,
    )
  }
  DisposableEffect(context) {
    onDispose {
      RoomAudioForegroundService.sync(
        context = context,
        active = false,
        symbol = "",
        participantCount = 0,
        micMuted = true,
        hasMicPermission = false,
      )
    }
  }
}

private class AndroidRoomVoiceController(
  private val appContext: Context,
  private val activityProvider: () -> Activity?,
  private val hasMicPermission: () -> Boolean,
  private val requestMicPermission: () -> Unit,
) : RoomVoiceController {
  override val status = MutableStateFlow(RoomVoiceStatus.IDLE)
  override val micMuted = MutableStateFlow(true)
  override val error = MutableStateFlow<String?>(null)
  override val activeSpeakerId = MutableStateFlow<String?>(null)
  override val unmutedParticipantIds = MutableStateFlow<Set<String>>(emptySet())
  override val audioDevices = MutableStateFlow<List<RoomAudioDevice>>(emptyList())
  override val selectedAudioDeviceId = MutableStateFlow<String?>(null)

  private var client: RealtimeKitClient? = null
  private var pendingUnmuteAfterJoin = false
  private var sessionGeneration = 0L
  private var cachedAudioDevices: List<AudioDevice> = emptyList()
  private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

  private val focusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
    if (
      focusChange == AudioManager.AUDIOFOCUS_LOSS ||
        focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
    ) {
      if (!micMuted.value) {
        setMuted(true)
      }
    }
  }

  private val roomListener =
    object : RtkMeetingRoomEventListener {
      override fun onMeetingEnded() {
        disconnect()
      }

      override fun onMeetingRoomLeaveCompleted() {
        status.value = RoomVoiceStatus.IDLE
        micMuted.value = true
        activeSpeakerId.value = null
        unmutedParticipantIds.value = emptySet()
      }

      override fun onSocketConnectionUpdate(socketConnectionState: SocketConnectionState) {
        when {
          socketConnectionState.socketState == SocketState.FAILED ||
            socketConnectionState.isReconnectionFailure -> {
            status.value = RoomVoiceStatus.ERROR
            micMuted.value = true
            error.value = "Room audio disconnected."
          }
          socketConnectionState.socketState == SocketState.CONNECTED &&
            status.value == RoomVoiceStatus.ERROR -> {
            status.value = RoomVoiceStatus.CONNECTED
            error.value = null
          }
        }
      }
    }

  private val selfListener =
    object : RtkSelfEventListener {
      override fun onAudioUpdate(audioEnabled: Boolean) {
        micMuted.value = !audioEnabled
        refreshUnmutedParticipants()
      }

      override fun onMeetingRoomJoinedWithoutMicPermission() {
        micMuted.value = true
      }

      override fun onAudioDevicesUpdated(devices: List<AudioDevice>) {
        updateAudioDevicesState(devices, client?.localUser?.getSelectedAudioDevice())
      }

      override fun onAudioDeviceChanged(audioDevice: AudioDevice) {
        selectedAudioDeviceId.value = audioDevice.id
      }

      override fun onRemovedFromMeeting() {
        disconnect()
      }
    }

  private val participantsListener =
    object : RtkParticipantsEventListener {
      override fun onActiveSpeakerChanged(participant: RtkRemoteParticipant?) {
        activeSpeakerId.value = participant?.let { p ->
          p.customParticipantId?.takeIf { it.isNotBlank() } ?: p.userId
        }
      }

      override fun onAudioUpdate(participant: RtkRemoteParticipant, isEnabled: Boolean) {
        refreshUnmutedParticipants()
      }

      override fun onParticipantJoin(participant: RtkRemoteParticipant) {
        refreshUnmutedParticipants()
      }

      override fun onParticipantLeave(participant: RtkRemoteParticipant) {
        val leftId =
          participant.customParticipantId?.takeIf { it.isNotBlank() } ?: participant.userId
        if (activeSpeakerId.value == leftId) activeSpeakerId.value = null
        refreshUnmutedParticipants()
      }

      override fun onAllParticipantsUpdated(allParticipants: List<RtkParticipant>) {
        refreshUnmutedParticipants()
      }

      override fun onUpdate(participants: RtkParticipants) {
        refreshUnmutedParticipants()
      }
    }

  override fun connect(authToken: String, startMuted: Boolean) {
    val activity = activityProvider()
    if (activity == null) {
      status.value = RoomVoiceStatus.ERROR
      micMuted.value = true
      error.value = "Room audio unavailable here."
      return
    }

    cleanupClient()
    val gen = ++sessionGeneration
    pendingUnmuteAfterJoin = !startMuted
    status.value = RoomVoiceStatus.CONNECTING
    micMuted.value = true
    error.value = null
    activeSpeakerId.value = null
    unmutedParticipantIds.value = emptySet()

    val created = runCatching {
      RealtimeKitMeetingBuilder.build(activity)
    }
      .getOrElse { err ->
        status.value = RoomVoiceStatus.ERROR
        error.value = err.message ?: "Room audio could not start."
        return
      }
    client = created
    created.addMeetingRoomEventListener(roomListener)
    created.addSelfEventListener(selfListener)
    created.addParticipantsEventListener(participantsListener)

    val info =
      RtkMeetingInfo(
        authToken = authToken,
        enableAudio = false,
        enableVideo = false,
      )
    created.init(
      info,
      {
        if (gen != sessionGeneration) return@init
        created.joinRoom(
          {
            if (gen != sessionGeneration) return@joinRoom
            status.value = RoomVoiceStatus.CONNECTED
            error.value = null
            runCatching {
              @Suppress("DEPRECATION")
              audioManager?.requestAudioFocus(
                focusListener,
                AudioManager.STREAM_VOICE_CALL,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
              )
              updateAudioDevicesState(
                created.localUser.getAudioDevices(),
                created.localUser.getSelectedAudioDevice(),
              )
            }
            refreshUnmutedParticipants()
            if (pendingUnmuteAfterJoin) {
              setMuted(false)
            }
          },
          { err ->
            if (gen != sessionGeneration) return@joinRoom
            status.value = RoomVoiceStatus.ERROR
            micMuted.value = true
            error.value = err.message.ifBlank { "Room audio could not join." }
          },
        )
      },
      { err ->
        if (gen != sessionGeneration) return@init
        status.value = RoomVoiceStatus.ERROR
        micMuted.value = true
        error.value = err.message.ifBlank { "Room audio could not initialize." }
      },
    )
  }

  override fun setMuted(muted: Boolean) {
    if (muted) {
      pendingUnmuteAfterJoin = false
      micMuted.value = true
      client?.localUser?.disableAudio { err ->
        if (err != null) {
          error.value = err.message.ifBlank { "Couldn’t mute microphone." }
        } else {
          refreshUnmutedParticipants()
        }
      }
      refreshUnmutedParticipants()
      return
    }

    if (!hasMicPermission()) {
      pendingUnmuteAfterJoin = true
      requestMicPermission()
      return
    }

    pendingUnmuteAfterJoin = false
    val active = client
    if (active == null || status.value != RoomVoiceStatus.CONNECTED) {
      pendingUnmuteAfterJoin = true
      return
    }
    error.value = null
    micMuted.value = false
    active.localUser.enableAudio { err ->
      if (err != null) {
        micMuted.value = true
        error.value = err.message.ifBlank { "Couldn’t enable microphone." }
      }
      refreshUnmutedParticipants()
    }
  }

  override fun selectAudioDevice(deviceId: String) {
    val active = client ?: return
    val target =
      cachedAudioDevices.firstOrNull { it.id == deviceId }
        ?: active.localUser.getAudioDevices().firstOrNull { it.id == deviceId }
        ?: return
    runCatching {
      active.localUser.setAudioDevice(target)
      selectedAudioDeviceId.value = target.id
    }
  }

  fun onMicPermissionResult(granted: Boolean) {
    if (granted) {
      error.value = null
      if (pendingUnmuteAfterJoin && status.value == RoomVoiceStatus.CONNECTED) {
        setMuted(false)
      }
    } else {
      pendingUnmuteAfterJoin = false
      micMuted.value = true
      error.value = "Allow microphone access to talk in the room."
    }
  }

  override fun disconnect() {
    sessionGeneration++
    pendingUnmuteAfterJoin = false
    cachedAudioDevices = emptyList()
    runCatching {
      @Suppress("DEPRECATION") audioManager?.abandonAudioFocus(focusListener)
    }
    cleanupClient()
    status.value = RoomVoiceStatus.IDLE
    micMuted.value = true
    error.value = null
    activeSpeakerId.value = null
    unmutedParticipantIds.value = emptySet()
    audioDevices.value = emptyList()
    selectedAudioDeviceId.value = null
  }

  private fun updateAudioDevicesState(devices: List<AudioDevice>, selected: AudioDevice?) {
    cachedAudioDevices = devices
    audioDevices.value = devices.map { device ->
      RoomAudioDevice(
        id = device.id,
        label =
          device.type.displayName.ifBlank {
            device.type.name.lowercase().replaceFirstChar(Char::uppercase)
          },
      )
    }
    selectedAudioDeviceId.value = selected?.id
  }

  private fun refreshUnmutedParticipants() {
    val active = client ?: return
    val ids = buildSet {
      if (!micMuted.value || active.localUser.audioEnabled) {
        val selfId =
          active.localUser.customParticipantId?.takeIf { it.isNotBlank() }
            ?: active.localUser.userId
        if (selfId.isNotBlank()) add(selfId)
      }
      active.participants.joined.forEach { remote ->
        if (remote.audioEnabled) {
          val id = remote.customParticipantId?.takeIf { it.isNotBlank() } ?: remote.userId
          if (id.isNotBlank()) add(id)
        }
      }
    }
    unmutedParticipantIds.value = ids
  }

  private fun cleanupClient() {
    val active = client ?: return
    client = null
    runCatching {
      active.removeMeetingRoomEventListener(roomListener)
      active.removeSelfEventListener(selfListener)
      active.removeParticipantsEventListener(participantsListener)
      active.leaveRoom({}, {})
      active.release({}, {})
    }
  }
}

private tailrec fun Context.findActivity(): Activity? =
  when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
  }
