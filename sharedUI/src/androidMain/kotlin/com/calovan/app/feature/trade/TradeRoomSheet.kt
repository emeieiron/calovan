package com.calovan.app.feature.trade

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.calovan.app.core.CalovanRuntimeConfig
import com.calovan.app.design.CalovanTextButton
import com.calovan.app.design.ActionNotice
import com.calovan.app.design.CalovanButton
import com.calovan.app.design.CalovanButtonStyle
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanRadius
import com.calovan.app.design.CalovanSheet
import com.calovan.app.design.CalovanSwitchRow
import com.calovan.app.design.CalovanTextField
import com.calovan.app.design.LocalVenue
import com.calovan.app.design.NoticeTone
import com.calovan.app.design.rememberPlatformSharer
import kotlinx.coroutines.delay

@Suppress("DEPRECATION")
@Composable
fun TradeRoomSheet(
  room: TradeRoomState?,
  activeRoomElsewhere: TradeRoomState? = null,
  marketSymbol: String,
  isSpot: Boolean = false,
  roomBaseUrl: String = CalovanRuntimeConfig.DEFAULT_ROOM_BASE_URL,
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
  CalovanSheet(
    title = "Live room",
    onDismiss = onDismiss,
    dismissible = !roomBusy,
  ) {
    if (room == null && activeRoomElsewhere != null) {
      val otherSymbol = activeRoomElsewhere.marketSymbol ?: activeRoomElsewhere.marketId ?: "other"
      val otherVenueId =
        (activeRoomElsewhere.activeVenueId ?: activeRoomElsewhere.hostVenueId)
          ?.takeIf { it.isNotBlank() && !it.equals(currentVenueId, ignoreCase = true) }
      val returnLabel =
        if (otherVenueId != null) "Return to $otherSymbol on ${formatRoomVenueLabel(otherVenueId)}"
        else "Return to $otherSymbol room"
      Text(
        "You’re currently in a live $otherSymbol room (${activeRoomElsewhere.roomId}).",
        color = CalovanColors.TextSecondary,
        style = MaterialTheme.typography.bodyMedium,
      )
      CalovanButton(
        text = returnLabel,
        onClick = onReturnToActiveRoom,
        modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
      )
      if (activeRoomElsewhere.isHost) {
        CalovanButton(
          text = "Move room to $marketSymbol",
          onClick = onMoveRoomHere,
          modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
          style = CalovanButtonStyle.OUTLINE,
        )
      }
      CalovanButton(
        text = "Leave $otherSymbol room",
        onClick = onLeaveRoom,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        style = CalovanButtonStyle.DESTRUCTIVE,
      )
    } else if (room == null) {
      var inviteInput by remember { mutableStateOf("") }
      val parsedInvite = remember(inviteInput) { parseRoomInvite(inviteInput) }

      Text(
        if (isSpot) "Annotate $marketSymbol together and talk live."
        else "Annotate $marketSymbol together, sync open positions, and talk live.",
        color = CalovanColors.TextSecondary,
        style = MaterialTheme.typography.bodyMedium,
      )
      if (roomError != null) {
        ActionNotice(roomError, Modifier.padding(top = 14.dp), NoticeTone.ALERT)
      }
      CalovanButton(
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
        HorizontalDivider(Modifier.weight(1f), color = CalovanColors.BorderSubtle)
        Text(
          "or join",
          color = CalovanColors.TextTertiary,
          style = MaterialTheme.typography.labelSmall,
        )
        HorizontalDivider(Modifier.weight(1f), color = CalovanColors.BorderSubtle)
      }
      CalovanTextField(
        value = inviteInput,
        onValueChange = {
          inviteInput = it
          if (roomError != null) onClearError()
        },
        placeholder = "Room code or invite link",
        enabled = !roomBusy,
      )
      CalovanButton(
        text = "Join room",
        onClick = { parsedInvite?.let { onJoinRoom(inviteInput) } },
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        style = CalovanButtonStyle.OUTLINE,
        enabled = parsedInvite != null && !roomBusy,
        working = roomBusy,
      )
    } else {
      val clipboard = LocalClipboardManager.current
      val sharer = rememberPlatformSharer()
      val venueId = LocalVenue.current.id
      val shareVenueId = room.hostVenueId?.takeIf { it.isNotBlank() } ?: venueId
      val inviteUrl =
        remember(room.roomId, roomBaseUrl, shareVenueId) {
          formatRoomInviteUrl(room.roomId, baseUrl = roomBaseUrl, venueId = shareVenueId)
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
            color = CalovanColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
          )
        }
        val hostVenueId = room.hostVenueId?.takeIf { it.isNotBlank() }
        val localVenueId = currentVenueId.ifBlank { venueId }
        if (hostVenueId != null && !hostVenueId.equals(localVenueId, ignoreCase = true)) {
          Text(
            "Hosted on ${formatRoomVenueLabel(hostVenueId)} · viewing on ${formatRoomVenueLabel(localVenueId)}",
            color = CalovanColors.TextTertiary,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(top = 6.dp),
          )
        }

        Column(
          modifier =
            Modifier.fillMaxWidth()
              .padding(top = 16.dp)
              .clip(RoundedCornerShape(CalovanRadius.Md))
              .background(CalovanColors.Surface)
              .border(1.dp, CalovanColors.BorderSubtle, RoundedCornerShape(CalovanRadius.Md))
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
                color = CalovanColors.TextTertiary,
                style = MaterialTheme.typography.labelSmall,
              )
              Text(
                room.roomId,
                color = CalovanColors.TextPrimary,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
              )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
              CalovanTextButton(
                if (copied) "Copied" else "Copy",
                onClick = {
                  clipboard.setText(AnnotatedString(inviteUrl))
                  copied = true
                },
                icon = if (copied) CalovanIcons.Check else CalovanIcons.Copy,
              )
              CalovanTextButton(
                "Share",
                onClick = {
                  sharer.share(
                    subject = "Join $marketSymbol room on Calovan",
                    text =
                      "Trade $marketSymbol with me on Calovan (room ${room.roomId}): $inviteUrl",
                  )
                },
                icon = CalovanIcons.Share,
              )
            }
          }
          Text(
            inviteUrl,
            color = CalovanColors.TextTertiary,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }

        // Presenter row
        val presenterParticipant = room.participants.firstOrNull { it.id == room.presenterId }
        val presenterLabel =
          if (room.isPresenter) "You are presenting"
          else "${roomParticipantDisplayLabel(presenterParticipant, room.presenterId)} presenting"
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .padding(top = 12.dp)
              .defaultMinSize(minHeight = 42.dp)
              .clip(RoundedCornerShape(CalovanRadius.Sm))
              .background(CalovanColors.Surface)
              .border(1.dp, CalovanColors.BorderSubtle, RoundedCornerShape(CalovanRadius.Sm))
              .padding(horizontal = 14.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            presenterLabel,
            color = CalovanColors.TextSecondary,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
          )
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!room.isPresenter && !room.followingPresenter) {
              CalovanTextButton("Follow", onFollowPresenter, compact = true)
            }
            if (!room.isPresenter && (room.isHost || !room.hostOnlyDraw)) {
              CalovanTextButton(
                "Present",
                { onSetPresenter(room.participantId) },
                compact = true,
              )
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
            color = CalovanColors.TextTertiary,
            style = MaterialTheme.typography.labelSmall,
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            CalovanTextField(
              value = aliasDraft,
              onValueChange = { aliasDraft = it.take(32) },
              placeholder = "Display name (optional)",
              modifier = Modifier.weight(1f),
            )
            if (aliasDraft.trim() != room.selfDisplayName.orEmpty()) {
              CalovanTextButton("Save", { onUpdateDisplayName(aliasDraft) })
            }
          }
          if (!isSpot) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
              CalovanSwitchRow(
                title = "Share my position",
                checked = room.sharePosition,
                onCheckedChange = onSetSharePosition,
              )
              if (room.sharePosition) {
                CalovanSwitchRow(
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
              color = CalovanColors.TextTertiary,
              style = MaterialTheme.typography.labelSmall,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
              CalovanSwitchRow(
                title = "Host-only drawing",
                checked = room.hostOnlyDraw,
                onCheckedChange = onSetHostOnlyDraw,
              )
              CalovanSwitchRow(
                title = "Lock room",
                checked = room.locked,
                onCheckedChange = onSetRoomLocked,
              )
            }
            if (room.drawings.isNotEmpty()) {
              CalovanButton(
                text = "Clear all drawings (${room.drawings.size})",
                onClick = onClearDrawings,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                style = CalovanButtonStyle.OUTLINE,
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
              color = CalovanColors.TextTertiary,
              style = MaterialTheme.typography.labelSmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              room.audioDevices.forEach { device ->
                val selected = device.id == room.selectedAudioDeviceId
                Box(
                  modifier =
                    Modifier.clip(CircleShape)
                      .background(if (selected) CalovanColors.Elevated else CalovanColors.Surface)
                      .border(
                        1.dp,
                        if (selected) CalovanColors.Positive else CalovanColors.BorderDefault,
                        CircleShape,
                      )
                      .clickable { onSelectAudioDevice(device.id) }
                      .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                  Text(
                    device.label,
                    color = if (selected) CalovanColors.TextPrimary else CalovanColors.TextSecondary,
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
              color = CalovanColors.TextTertiary,
              style = MaterialTheme.typography.labelSmall,
            )
            room.participants.take(12).forEach { participant ->
              val isSelf = participant.id == room.participantId
              val isParticipantHost = participant.isHost || participant.id == room.ownerId
              val isPresenting = participant.id == room.presenterId
              val isUnmuted =
                if (isSelf) !room.micMuted else participant.id in room.unmutedParticipantIds
              val isSpeaking = participant.id == room.activeSpeakerId
              val baseName = roomParticipantDisplayLabel(participant, participant.id)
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
                  ringColor = CalovanColors.Canvas,
                  speaking = isSpeaking,
                )
                Text(
                  fullLabel,
                  color = CalovanColors.TextPrimary,
                  style = MaterialTheme.typography.bodyMedium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                Icon(
                  if (isUnmuted) CalovanIcons.Mic else CalovanIcons.MicOff,
                  contentDescription = if (isUnmuted) "Mic active" else "Muted",
                  modifier = Modifier.size(16.dp),
                  tint = if (isUnmuted) CalovanColors.Positive else CalovanColors.TextTertiary,
                )
                if (room.isHost && !isSelf) {
                  if (!isPresenting) {
                    CalovanTextButton(
                      "Present",
                      { onSetPresenter(participant.id) },
                      compact = true,
                    )
                  }
                  if (isUnmuted) {
                    IconButton(
                      onClick = { onMuteParticipant(participant.id) },
                      modifier = Modifier.size(32.dp),
                    ) {
                      Icon(
                        CalovanIcons.MicOff,
                        contentDescription = "Mute participant",
                        modifier = Modifier.size(15.dp),
                        tint = CalovanColors.TextSecondary,
                      )
                    }
                  }
                  IconButton(
                    onClick = { onKickParticipant(participant.id) },
                    modifier = Modifier.size(32.dp),
                  ) {
                    Icon(
                      CalovanIcons.Close,
                      contentDescription = "Remove participant",
                      modifier = Modifier.size(15.dp),
                      tint = CalovanColors.Negative,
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
          CalovanButton(
            text = "Leave room",
            onClick = onLeaveRoom,
            modifier = Modifier.fillMaxWidth().padding(top = 22.dp),
            style = CalovanButtonStyle.OUTLINE,
          )
          CalovanButton(
            text = "End room for everyone",
            onClick = onEndRoomForEveryone,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            style = CalovanButtonStyle.DESTRUCTIVE,
          )
        } else {
          CalovanButton(
            text = "Leave room",
            onClick = onLeaveRoom,
            modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
            style = CalovanButtonStyle.DESTRUCTIVE,
          )
        }
      }
    }
  }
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
  val mood =
    when {
      error != null -> RoomVoicesMood.FAILED
      joining -> RoomVoicesMood.JOINING
      parsed != null -> RoomVoicesMood.READY
      inviteInput.isEmpty() -> RoomVoicesMood.IDLE
      else -> RoomVoicesMood.TYPING
    }

  CalovanSheet(
    title = null,
    onDismiss = onDismiss,
    dismissible = !joining,
  ) {
    RoomVoices(mood, Modifier.padding(bottom = 16.dp).fillMaxWidth().height(112.dp))
    Text(
      "Join live room",
      style = MaterialTheme.typography.headlineSmall,
      modifier = Modifier.padding(bottom = 12.dp),
    )
    Text(
      "Enter a room code or paste an invite link.",
      color = CalovanColors.TextSecondary,
      style = MaterialTheme.typography.bodyMedium,
    )
    if (error != null) {
      ActionNotice(error, Modifier.padding(top = 14.dp), NoticeTone.ALERT)
    }
    CalovanTextField(
      value = inviteInput,
      onValueChange = {
        inviteInput = it
        if (error != null) onClearError()
      },
      modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
      placeholder = "Room code or invite link",
      enabled = !joining,
    )
    CalovanButton(
      text = "Join room",
      onClick = { parsed?.let { onJoin(inviteInput) } },
      modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
      enabled = parsed != null && !joining,
      working = joining,
    )
  }
}

private fun formatRoomVenueLabel(venueId: String): String =
  when (venueId.trim().lowercase()) {
    "decibel" -> "Decibel"
    "hyperliquid" -> "Hyperliquid"
    "jupiter" -> "Jupiter"
    "phoenix" -> "Phoenix"
    else -> venueId.trim().replaceFirstChar { it.uppercaseChar() }
  }
