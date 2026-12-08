package com.calovan.app.feature.trade

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.calovan.app.data.MarketQuote
import com.calovan.app.design.CalovanTextButton
import com.calovan.app.design.AssetIcon
import com.calovan.app.design.AssetIdentity
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.TradeVenueHeaderChip
import com.calovan.app.design.TradeVenuePickerSheet
import com.calovan.app.di.VenueSetupStatus
import com.calovan.app.venue.VenueDescriptor
import com.calovan.app.venue.model.MarketKind

@Composable
internal fun TradeScreenHeader(
  state: TradeUiState,
  stage: TradeStage,
  quote: MarketQuote?,
  identity: AssetIdentity?,
  kindLabel: String,
  currentVenue: VenueDescriptor,
  venueOptions: List<TradeVenueOption>,
  activeVenueStatus: VenueSetupStatus,
  onSwitchVenue: ((TradeVenueOption) -> Unit)?,
  onIntent: (TradeIntent) -> Unit,
  back: () -> Unit,
  clearFocus: () -> Unit,
  reviewingState: MutableState<Boolean>,
  showVenuePickerState: MutableState<Boolean>,
  showRoomSheetState: MutableState<Boolean>,
) {
  var reviewing by reviewingState
  var showVenuePicker by showVenuePickerState
  var showRoomSheet by showRoomSheetState
  // Static asset identity right of the chevron with the venue switcher left of the room icon,
  // keeping one unbroken surface as the chart collapses/expands for order placement.
  Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp, end = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    IconButton(
      onClick = back,
      Modifier.semantics { contentDescription = "Back" },
      enabled = !state.orderBusy,
    ) {
      Icon(
        CalovanIcons.ArrowBack,
        null,
        tint = if (!state.orderBusy) CalovanColors.TextPrimary else CalovanColors.TextDisabled,
      )
    }

    if (stage == TradeStage.REVIEW) {
      Text(
        if (state.orderBusy) "Submitting order" else "Review order",
        Modifier.weight(1f),
        style = MaterialTheme.typography.titleMedium,
        color = CalovanColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    } else if (identity != null) {
      Row(
        Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        AssetIcon(identity, 32.dp)
        Column(Modifier.weight(1f)) {
          Text(
            identity.name,
            style = MaterialTheme.typography.titleMedium,
            color = CalovanColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            "${identity.symbol} · $kindLabel",
            style = MaterialTheme.typography.labelSmall,
            color = CalovanColors.TextSecondary,
            maxLines = 1,
          )
        }
      }
    } else {
      Text(
        "Market",
        Modifier.weight(1f),
        style = MaterialTheme.typography.titleMedium,
        color = CalovanColors.TextPrimary,
        maxLines = 1,
      )
    }

    val activeRoom = state.room
    val activeElsewhere = state.activeRoomElsewhere
    if (stage == TradeStage.REVIEW && !state.orderBusy) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        if (activeRoom != null) {
          CompactMicButton(
            muted = activeRoom.micMuted,
            onClick = { onIntent(TradeIntent.ToggleRoomMic) },
          )
        }
        CalovanTextButton(
          "Edit",
          {
            clearFocus()
            reviewing = false
          },
        )
      }
    } else if (stage != TradeStage.REVIEW) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (quote != null && (venueOptions.isNotEmpty() || onSwitchVenue != null)) {
          TradeVenueHeaderChip(
            venueName = currentVenue.displayName,
            status = activeVenueStatus,
            canSwitch = venueOptions.size > 1 && onSwitchVenue != null,
            onClick = { showVenuePicker = true },
          )
        }

        when {
          stage == TradeStage.MARKET && activeRoom != null -> {
            val participants =
              activeRoom.participants.ifEmpty {
                listOf(
                  RoomParticipant(activeRoom.participantId, activeRoom.participantId.hashCode()),
                )
              }
            Row(
              Modifier.heightIn(min = 44.dp)
                .clip(CircleShape)
                .clickable { showRoomSheet = true }
                .padding(horizontal = 6.dp, vertical = 8.dp)
                .semantics { contentDescription = "Manage live room" },
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              RoomLiveDot(activeRoom.connected)
              RoomAvatarStack(participants, activeSpeakerId = activeRoom.activeSpeakerId)
            }
          }
          stage == TradeStage.MARKET && activeElsewhere != null -> {
            Row(
              Modifier.heightIn(min = 40.dp)
                .clip(CircleShape)
                .clickable { showRoomSheet = true }
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .semantics { contentDescription = "Manage live room" },
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              RoomLiveDot(activeElsewhere.connected)
              Text(
                activeElsewhere.marketSymbol ?: "Live room",
                style = MaterialTheme.typography.labelSmall,
                color = CalovanColors.TextPrimary,
                maxLines = 1,
              )
            }
          }
          stage != TradeStage.MARKET && activeRoom != null -> {
            CompactMicButton(
              muted = activeRoom.micMuted,
              onClick = { onIntent(TradeIntent.ToggleRoomMic) },
            )
          }
          else -> {
            IconButton(
              onClick = { showRoomSheet = true },
              modifier =
                Modifier.size(44.dp).semantics { contentDescription = "Start or join live room" },
            ) {
              Icon(CalovanIcons.Room, null, tint = CalovanColors.TextPrimary)
            }
          }
        }
      }
    }
  }
}

@Composable
internal fun TradeScreenSheets(
  state: TradeUiState,
  quote: MarketQuote?,
  onIntent: (TradeIntent) -> Unit,
  venueOptions: List<TradeVenueOption>,
  onSwitchVenue: ((TradeVenueOption) -> Unit)?,
  onReturnToActiveRoom: ((TradeRoomState) -> Unit)?,
  onJoinRoomInvite: ((rawInvite: String, fallbackJoin: (String) -> Unit) -> Unit)?,
  roomBaseUrl: String,
  currentVenueId: String,
  showVenuePickerState: MutableState<Boolean>,
  showTimeframesState: MutableState<Boolean>,
  showAlertsSheetState: MutableState<Boolean>,
  alertPrefillPriceState: MutableState<Double?>,
  showRoomSheetState: MutableState<Boolean>,
  autoDismissOnJoinState: MutableState<Boolean>,
) {
  var showVenuePicker by showVenuePickerState
  var showTimeframes by showTimeframesState
  var showAlertsSheet by showAlertsSheetState
  var alertPrefillPrice by alertPrefillPriceState
  var showRoomSheet by showRoomSheetState
  var autoDismissOnJoin by autoDismissOnJoinState
  if (showVenuePicker && venueOptions.isNotEmpty() && onSwitchVenue != null) {
    TradeVenuePickerSheet(
      symbol = quote?.market?.symbol ?: "Market",
      options = venueOptions,
      onSelect = { option ->
        showVenuePicker = false
        onSwitchVenue(option)
      },
      onDismiss = { showVenuePicker = false },
    )
  }
  if (showTimeframes) {
    ChartTimeframeSheet(
      state.timeframe,
      onSelect = {
        onIntent(TradeIntent.SelectTimeframe(it))
        showTimeframes = false
      },
      onDismiss = { showTimeframes = false },
    )
  }
  if (showAlertsSheet && quote != null) {
    PriceAlertsSheet(
      currentMarketId = quote.market.id,
      symbol = quote.market.symbol,
      markPrice = quote.markPrice,
      priceDecimals = quote.market.priceDecimals,
      initialPrice = alertPrefillPrice,
      inLiveRoom = state.room != null,
      alerts = state.marketAlerts,
      activeAlerts = state.activeAlerts,
      maxActiveAlerts = state.maxActiveAlerts,
      alertBusy = state.alertBusy,
      alertError = state.alertError,
      alertCreatedSeq = state.alertCreatedSeq,
      onClearError = { onIntent(TradeIntent.ClearAlertError) },
      onCreateAlert = { targetPrice, notifyRoom ->
        onIntent(TradeIntent.CreatePriceAlert(targetPrice, notifyRoom))
      },
      onDeleteAlert = { alertId -> onIntent(TradeIntent.DeletePriceAlert(alertId)) },
      onDismiss = {
        onIntent(TradeIntent.ClearAlertError)
        showAlertsSheet = false
        alertPrefillPrice = null
      },
    )
  }
  if (showRoomSheet) {
    TradeRoomSheet(
      room = state.room,
      activeRoomElsewhere = state.activeRoomElsewhere,
      marketSymbol = quote?.market?.symbol ?: "market",
      isSpot = quote?.market?.kind == MarketKind.SPOT,
      roomBaseUrl = roomBaseUrl,
      currentVenueId = currentVenueId,
      roomBusy = state.roomBusy,
      roomError = state.roomError,
      onStartRoom = {
        autoDismissOnJoin = false
        onIntent(TradeIntent.StartRoom)
      },
      onJoinRoom = { codeOrLink ->
        autoDismissOnJoin = true
        if (onJoinRoomInvite != null) {
          onJoinRoomInvite(codeOrLink) { fallback -> onIntent(TradeIntent.JoinRoom(fallback)) }
        } else {
          onIntent(TradeIntent.JoinRoom(codeOrLink))
        }
      },
      onLeaveRoom = {
        autoDismissOnJoin = false
        showRoomSheet = false
        onIntent(TradeIntent.LeaveRoom)
      },
      onEndRoomForEveryone = {
        autoDismissOnJoin = false
        showRoomSheet = false
        onIntent(TradeIntent.EndRoomForEveryone)
      },
      onReturnToActiveRoom = {
        showRoomSheet = false
        val other = state.activeRoomElsewhere
        if (other != null && onReturnToActiveRoom != null) {
          onReturnToActiveRoom(other)
        } else {
          other?.marketId?.let { targetMarket ->
            onIntent(TradeIntent.SelectMarket(targetMarket))
          }
        }
      },
      onMoveRoomHere = {
        showRoomSheet = false
        onIntent(TradeIntent.SwitchRoomToCurrentMarket)
      },
      onSetPresenter = { onIntent(TradeIntent.SetRoomPresenter(it)) },
      onFollowPresenter = {
        showRoomSheet = false
        onIntent(TradeIntent.FollowRoomPresenter)
      },
      onSetHostOnlyDraw = { onIntent(TradeIntent.SetRoomHostOnlyDraw(it)) },
      onSetRoomLocked = { onIntent(TradeIntent.SetRoomLocked(it)) },
      onClearDrawings = { onIntent(TradeIntent.ClearRoomDrawings) },
      onMuteParticipant = { onIntent(TradeIntent.MuteRoomParticipant(it)) },
      onKickParticipant = { onIntent(TradeIntent.KickRoomParticipant(it)) },
      onUpdateDisplayName = { onIntent(TradeIntent.UpdateRoomDisplayName(it)) },
      onSetSharePosition = { onIntent(TradeIntent.SetRoomSharePosition(it)) },
      onSetHidePositionSize = { onIntent(TradeIntent.SetRoomHidePositionSize(it)) },
      onSelectAudioDevice = { onIntent(TradeIntent.SelectRoomAudioDevice(it)) },
      onClearError = { onIntent(TradeIntent.ClearRoomError) },
      onDismiss = {
        autoDismissOnJoin = false
        onIntent(TradeIntent.ClearRoomError)
        showRoomSheet = false
      },
    )
  }
}
