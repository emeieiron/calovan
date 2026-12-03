package xyz.mcxross.flare.feature.trade

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.design.ActionNotice
import xyz.mcxross.flare.design.FlareButton
import xyz.mcxross.flare.design.FlareButtonStyle
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareIcons
import xyz.mcxross.flare.design.FlareSheet
import xyz.mcxross.flare.design.FlareTextField
import xyz.mcxross.flare.design.LocalVenue
import xyz.mcxross.flare.design.NoticeTone
import xyz.mcxross.flare.design.rememberPlatformSharer

@Suppress("DEPRECATION")
@Composable
fun TradeRoomSheet(
  room: TradeRoomState?,
  activeRoomElsewhere: TradeRoomState? = null,
  marketSymbol: String,
  isSpot: Boolean = false,
  roomBaseUrl: String = FlareRuntimeConfig.DEFAULT_ROOM_BASE_URL,
  currentVenueId: String = "",
  roomBusy: Boolean,
  roomError: String?,
  onStartRoom: () -> Unit,
  onJoinRoom: (String) -> Unit,
  onLeaveRoom: () -> Unit,
  onEndRoomForEveryone: () -> Unit = onLeaveRoom,
  onReturnToActiveRoom: () -> Unit = {},
  onMoveRoomHere: () -> Unit = {},
  onSetPresenter: (String) -> Unit = {},
  onFollowPresenter: () -> Unit = {},
  onSetHostOnlyDraw: (Boolean) -> Unit = {},
  onSetRoomLocked: (Boolean) -> Unit = {},
  onClearDrawings: () -> Unit = {},
  onMuteParticipant: (String) -> Unit = {},
  onKickParticipant: (String) -> Unit = {},
  onUpdateDisplayName: (String) -> Unit = {},
  onSetSharePosition: (Boolean) -> Unit = {},
  onSetHidePositionSize: (Boolean) -> Unit = {},
  onSelectAudioDevice: (String) -> Unit = {},
  onClearError: () -> Unit,
  onDismiss: () -> Unit,
) {
  FlareSheet(
    title = "Live room",
    onDismiss = onDismiss,
    dismissible = !roomBusy,
  ) {
    if (room == null && activeRoomElsewhere != null) {
      val otherSymbol = activeRoomElsewhere.marketSymbol ?: activeRoomElsewhere.marketId ?: "other"
      Text(
        "You’re currently in a live $otherSymbol room (${activeRoomElsewhere.roomId}).",
        color = FlareColors.TextSecondary,
        style = MaterialTheme.typography.bodyMedium,
      )
      FlareButton(
        text = "Return to $otherSymbol room",
        onClick = onReturnToActiveRoom,
        modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
      )
      if (activeRoomElsewhere.isHost) {
        FlareButton(
          text = "Move room to $marketSymbol",
          onClick = onMoveRoomHere,
          modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
          style = FlareButtonStyle.OUTLINE,
        )
      }
      FlareButton(
        text = "Leave $otherSymbol room",
        onClick = onLeaveRoom,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        style = FlareButtonStyle.DESTRUCTIVE,
      )
    } else if (room == null) {
      var inviteInput by remember { mutableStateOf("") }
      val parsedInvite = remember(inviteInput) { parseRoomInvite(inviteInput) }

      Text(
        if (isSpot) "Annotate $marketSymbol together and talk live."
        else "Annotate $marketSymbol together, sync open positions, and talk live.",
        color = FlareColors.TextSecondary,
        style = MaterialTheme.typography.bodyMedium,
      )
      if (roomError != null) {
        ActionNotice(roomError, Modifier.padding(top = 14.dp), NoticeTone.ALERT)
      }
      FlareButton(
        text = "Start $marketSymbol room",
        onClick = onStartRoom,
        modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
        enabled = !roomBusy,
        working = roomBusy,
      )
      Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        HorizontalDivider(Modifier.weight(1f), color = FlareColors.BorderSubtle)
        Text(
          "or join",
          color = FlareColors.TextTertiary,
          style = MaterialTheme.typography.labelSmall,
        )
        HorizontalDivider(Modifier.weight(1f), color = FlareColors.BorderSubtle)
      }
      FlareTextField(
        value = inviteInput,
        onValueChange = {
          inviteInput = it
          if (roomError != null) onClearError()
        },
        placeholder = "Room code or invite link",
        enabled = !roomBusy,
      )
      FlareButton(
        text = "Join room",
        onClick = { parsedInvite?.let { onJoinRoom(inviteInput) } },
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        style = FlareButtonStyle.OUTLINE,
        enabled = parsedInvite != null && !roomBusy,
        working = roomBusy,
      )
    } else {
      val clipboard = LocalClipboardManager.current
      val sharer = rememberPlatformSharer()
      val venueId = LocalVenue.current.id
      val inviteUrl =
        remember(room.roomId, roomBaseUrl, venueId) {
          formatRoomInviteUrl(room.roomId, baseUrl = roomBaseUrl, venueId = venueId)
        }
      var copied by remember { mutableStateOf(false) }
      LaunchedEffect(copied) {
        if (copied) {
          delay(2_000)
          copied = false
        }
      }
      var aliasDraft by
        remember(room.roomId, room.selfDisplayName) {
          mutableStateOf(room.selfDisplayName.orEmpty())
        }

      Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          RoomLiveDot(connected = room.connected)
          val count = room.participants.size.coerceAtLeast(1)
          val peopleLabel = if (count == 1) "1 trader" else "$count traders"
          val lockTag = if (room.locked) " · Locked" else ""
          Text(
            if (room.connected) "Connected · $peopleLabel$lockTag" else "Reconnecting…",
            color = FlareColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
          )
        }

        Column(
          modifier =
            Modifier.fillMaxWidth()
              .padding(top = 16.dp)
              .clip(RoundedCornerShape(16.dp))
              .background(FlareColors.Surface)
              .border(1.dp, FlareColors.BorderSubtle, RoundedCornerShape(16.dp))
              .padding(horizontal = 16.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(Modifier.weight(1f)) {
              Text(
                "Room code",
                color = FlareColors.TextTertiary,
                style = MaterialTheme.typography.labelSmall,
              )
              Text(
                room.roomId,
                color = FlareColors.TextPrimary,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
              )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
              TextButton(
                onClick = {
                  clipboard.setText(AnnotatedString(inviteUrl))
                  copied = true
                },
              ) {
                Icon(
                  if (copied) FlareIcons.Check else FlareIcons.Copy,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(if (copied) "Copied" else "Copy")
              }
              TextButton(
                onClick = {
                  sharer.share(
                    subject = "Join $marketSymbol room on Flare",
                    text = "Trade $marketSymbol with me on Flare (room ${room.roomId}): $inviteUrl",
                  )
                },
              ) {
                Icon(
                  FlareIcons.Share,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Share")
              }
            }
          }
          Text(
            inviteUrl,
            color = FlareColors.TextTertiary,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }

        // Presenter row
        val presenterParticipant = room.participants.firstOrNull { it.id == room.presenterId }
        val presenterLabel =
          if (room.isPresenter) "You are presenting"
          else "${participantDisplayLabel(presenterParticipant, room.presenterId)} presenting"
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .padding(top = 12.dp)
              .defaultMinSize(minHeight = 42.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(FlareColors.Surface)
              .border(1.dp, FlareColors.BorderSubtle, RoundedCornerShape(12.dp))
              .padding(horizontal = 14.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            presenterLabel,
            color = FlareColors.TextSecondary,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
          )
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!room.isPresenter && !room.followingPresenter) {
              TextButton(
                onClick = onFollowPresenter,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.heightIn(min = 32.dp),
              ) {
                Text("Follow")
              }
            }
            if (!room.isPresenter && (room.isHost || !room.hostOnlyDraw)) {
              TextButton(
                onClick = { onSetPresenter(room.participantId) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.heightIn(min = 32.dp),
              ) {
                Text("Present")
              }
            }
          }
        }

        // Alias & Position Privacy
        Column(
          modifier = Modifier.fillMaxWidth().padding(top = 22.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text(
            "Your name & privacy",
            color = FlareColors.TextTertiary,
            style = MaterialTheme.typography.labelSmall,
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            FlareTextField(
              value = aliasDraft,
              onValueChange = { aliasDraft = it.take(32) },
              placeholder = "Display name (optional)",
              modifier = Modifier.weight(1f),
            )
            if (aliasDraft.trim() != room.selfDisplayName.orEmpty()) {
              TextButton(onClick = { onUpdateDisplayName(aliasDraft) }) { Text("Save") }
            }
          }
          if (!isSpot) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
              RoomSwitchRow(
                title = "Share my position",
                checked = room.sharePosition,
                onCheckedChange = onSetSharePosition,
              )
              if (room.sharePosition) {
                RoomSwitchRow(
                  title = "Hide position size",
                  checked = room.hidePositionSize,
                  onCheckedChange = onSetHidePositionSize,
                )
              }
            }
          }
        }

        // Host Moderation Controls
        if (room.isHost) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(top = 22.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              "Host controls",
              color = FlareColors.TextTertiary,
              style = MaterialTheme.typography.labelSmall,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
              RoomSwitchRow(
                title = "Host-only drawing",
                checked = room.hostOnlyDraw,
                onCheckedChange = onSetHostOnlyDraw,
              )
              RoomSwitchRow(
                title = "Lock room",
                checked = room.locked,
                onCheckedChange = onSetRoomLocked,
              )
            }
            if (room.drawings.isNotEmpty()) {
              FlareButton(
                text = "Clear all drawings (${room.drawings.size})",
                onClick = onClearDrawings,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                style = FlareButtonStyle.OUTLINE,
              )
            }
          }
        }

        // Audio output selector when multiple routes (e.g. Speaker / Bluetooth) exist
        if (room.audioDevices.size > 1) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(top = 22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
              "Audio output",
              color = FlareColors.TextTertiary,
              style = MaterialTheme.typography.labelSmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              room.audioDevices.forEach { device ->
                val selected = device.id == room.selectedAudioDeviceId
                Box(
                  modifier =
                    Modifier.clip(CircleShape)
                      .background(if (selected) FlareColors.Elevated else FlareColors.Surface)
                      .border(
                        1.dp,
                        if (selected) FlareColors.Positive else FlareColors.BorderDefault,
                        CircleShape,
                      )
                      .clickable { onSelectAudioDevice(device.id) }
                      .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                  Text(
                    device.label,
                    color = if (selected) FlareColors.TextPrimary else FlareColors.TextSecondary,
                    style = MaterialTheme.typography.labelMedium,
                  )
                }
              }
            }
          }
        }

        if (room.participants.isNotEmpty()) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(top = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Text(
              "In room",
              color = FlareColors.TextTertiary,
              style = MaterialTheme.typography.labelSmall,
            )
            room.participants.take(12).forEach { participant ->
              val isSelf = participant.id == room.participantId
              val isParticipantHost = participant.isHost || participant.id == room.ownerId
              val isPresenting = participant.id == room.presenterId
              val isUnmuted =
                if (isSelf) !room.micMuted else participant.id in room.unmutedParticipantIds
              val isSpeaking = participant.id == room.activeSpeakerId
              val baseName = participantDisplayLabel(participant, participant.id)
              val venue = participant.venue
              val venueTag =
                if (
                  !isSelf &&
                    !venue.isNullOrBlank() &&
                    !venue.equals(currentVenueId, ignoreCase = true)
                ) {
                  venue.replaceFirstChar { it.uppercaseChar() }
                } else {
                  null
                }
              val suffix =
                listOfNotNull(
                    if (isSelf) "You" else null,
                    if (isParticipantHost) "Host" else null,
                    if (isPresenting) "Presenting" else null,
                    venueTag,
                  )
                  .joinToString(" · ")
              val fullLabel = if (suffix.isEmpty()) baseName else "$baseName ($suffix)"

              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                RoomAvatar(
                  participant = participant,
                  size = 26.dp,
                  ringColor = FlareColors.Canvas,
                  speaking = isSpeaking,
                )
                Text(
                  fullLabel,
                  color = FlareColors.TextPrimary,
                  style = MaterialTheme.typography.bodyMedium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                Icon(
                  if (isUnmuted) FlareIcons.Mic else FlareIcons.MicOff,
                  contentDescription = if (isUnmuted) "Mic active" else "Muted",
                  modifier = Modifier.size(16.dp),
                  tint = if (isUnmuted) FlareColors.Positive else FlareColors.TextTertiary,
                )
                if (room.isHost && !isSelf) {
                  if (!isPresenting) {
                    TextButton(onClick = { onSetPresenter(participant.id) }) {
                      Text("Present", style = MaterialTheme.typography.labelSmall)
                    }
                  }
                  if (isUnmuted) {
                    IconButton(
                      onClick = { onMuteParticipant(participant.id) },
                      modifier = Modifier.size(32.dp),
                    ) {
                      Icon(
                        FlareIcons.MicOff,
                        contentDescription = "Mute participant",
                        modifier = Modifier.size(15.dp),
                        tint = FlareColors.TextSecondary,
                      )
                    }
                  }
                  IconButton(
                    onClick = { onKickParticipant(participant.id) },
                    modifier = Modifier.size(32.dp),
                  ) {
                    Icon(
                      FlareIcons.Close,
                      contentDescription = "Remove participant",
                      modifier = Modifier.size(15.dp),
                      tint = FlareColors.Negative,
                    )
                  }
                }
              }
            }
          }
        }

        room.voiceError?.let {
          ActionNotice(it, Modifier.padding(top = 14.dp), NoticeTone.ALERT)
        }

        if (room.isHost) {
          FlareButton(
            text = "Leave room",
            onClick = onLeaveRoom,
            modifier = Modifier.fillMaxWidth().padding(top = 22.dp),
            style = FlareButtonStyle.OUTLINE,
          )
          FlareButton(
            text = "End room for everyone",
            onClick = onEndRoomForEveryone,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            style = FlareButtonStyle.DESTRUCTIVE,
          )
        } else {
          FlareButton(
            text = "Leave room",
            onClick = onLeaveRoom,
            modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
            style = FlareButtonStyle.DESTRUCTIVE,
          )
        }
      }
    }
  }
}

@Composable
private fun RoomSwitchRow(
  title: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .clickable(role = Role.Switch) { onCheckedChange(!checked) }
        .padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      title,
      color = FlareColors.TextPrimary,
      style = MaterialTheme.typography.bodyMedium,
      modifier = Modifier.weight(1f),
    )
    Switch(
      checked = checked,
      onCheckedChange = null,
      colors =
        SwitchDefaults.colors(
          checkedThumbColor = FlareColors.Canvas,
          checkedTrackColor = FlareColors.Positive,
          checkedBorderColor = FlareColors.Positive,
          uncheckedThumbColor = FlareColors.TextSecondary,
          uncheckedTrackColor = FlareColors.Elevated,
          uncheckedBorderColor = FlareColors.Elevated,
        ),
    )
  }
}

private fun participantDisplayLabel(participant: RoomParticipant?, fallbackId: String): String {
  val custom = participant?.displayName?.trim()?.takeIf { it.isNotEmpty() }
  if (custom != null) return custom
  val id = (participant?.id ?: fallbackId).substringBefore(':')
  return if (id.length <= 14) id else "${id.take(6)}…${id.takeLast(4)}"
}

@Composable
fun JoinRoomSheet(
  joining: Boolean,
  error: String?,
  onJoin: (String) -> Unit,
  onClearError: () -> Unit,
  onDismiss: () -> Unit,
) {
  var inviteInput by remember { mutableStateOf("") }
  val parsed = remember(inviteInput) { parseRoomInvite(inviteInput) }

  FlareSheet(
    title = "Join live room",
    onDismiss = onDismiss,
    dismissible = !joining,
  ) {
    Text(
      "Enter a room code or paste an invite link.",
      color = FlareColors.TextSecondary,
      style = MaterialTheme.typography.bodyMedium,
    )
    if (error != null) {
      ActionNotice(error, Modifier.padding(top = 14.dp), NoticeTone.ALERT)
    }
    FlareTextField(
      value = inviteInput,
      onValueChange = {
        inviteInput = it
        if (error != null) onClearError()
      },
      modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
      placeholder = "Room code or invite link",
      enabled = !joining,
    )
    FlareButton(
      text = "Join room",
      onClick = { parsed?.let { onJoin(inviteInput) } },
      modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
      enabled = parsed != null && !joining,
      working = joining,
    )
  }
}
