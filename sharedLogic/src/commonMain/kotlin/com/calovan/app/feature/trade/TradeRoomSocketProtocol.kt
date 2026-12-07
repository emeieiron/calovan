package com.calovan.app.feature.trade

import com.calovan.app.venue.model.ChartTimeframe
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive

@Serializable
private data class UpsertDrawingEnvelope(
  val type: String = "upsert_drawing",
  val drawing: RoomDrawingDto,
)

@Serializable
private data class RemoveDrawingEnvelope(
  val type: String = "remove_drawing",
  val drawingId: String,
)

@Serializable
private data class ClearDrawingsEnvelope(
  val type: String = "clear_drawings",
)

@Serializable
private data class SyncPositionEnvelope(
  val type: String = "sync_position",
  val position: RoomPositionDto? = null,
)

@Serializable
private data class SyncViewportEnvelope(
  val type: String = "sync_viewport",
  val viewport: RoomViewportDto,
)

@Serializable
private data class SetPresenterEnvelope(
  val type: String = "set_presenter",
  val participantId: String,
)

@Serializable
private data class SetSettingsEnvelope(
  val type: String = "set_settings",
  val hostOnlyDraw: Boolean? = null,
  val locked: Boolean? = null,
)

@Serializable
private data class SwitchMarketEnvelope(
  val type: String = "switch_market",
  val marketId: String,
  val marketSymbol: String? = null,
  val timeframe: String? = null,
)

@Serializable
private data class EditingLockEnvelope(
  val type: String = "editing_lock",
  val drawingId: String? = null,
)

@Serializable
private data class UpdateProfileEnvelope(
  val type: String = "update_profile",
  val displayName: String? = null,
)

@Serializable
private data class ParticipantActionEnvelope(
  val type: String,
  val participantId: String,
)

@Serializable
private data class PointerMoveEnvelope(
  val type: String = "pointer_move",
  val timeMs: Long? = null,
  val price: Double? = null,
)

@Serializable
private data class TradeCalloutEnvelope(
  val type: String = "trade_callout",
  val action: String,
  val isLong: Boolean,
  val price: Double,
  val leverage: Int? = null,
  val pnlPercent: Double? = null,
  val marketSymbol: String? = null,
)

@Serializable
private data class ReactEnvelope(
  val type: String = "react",
  val kind: String,
  val drawingId: String? = null,
)

@Serializable
private data class PriceAlertHitEnvelope(
  val type: String = "price_alert_hit",
  val symbol: String,
  val targetPrice: Double,
  val direction: String,
)

@Serializable
private data class PresencePayloadDto(
  val participants: List<RoomParticipantDto> = emptyList(),
)

@Serializable
private data class DrawingUpsertedPayloadDto(
  val drawing: RoomDrawingDto,
)

@Serializable
private data class DrawingRemovedPayloadDto(
  val drawingId: String,
)

@Serializable
private data class PositionsUpdatedPayloadDto(
  val positions: List<RoomPositionDto> = emptyList(),
)

@Serializable
private data class ViewportUpdatedPayloadDto(
  val presenterId: String = "",
  val viewport: RoomViewportDto,
)

@Serializable
private data class RoomMetaUpdatedPayloadDto(
  val ownerId: String = "",
  val presenterId: String = "",
  val settings: RoomSettingsDto = RoomSettingsDto(),
)

@Serializable
private data class MarketChangedPayloadDto(
  val marketId: String,
  val marketSymbol: String? = null,
  val viewport: RoomViewportDto = RoomViewportDto(),
)

@Serializable
private data class EditingLockPayloadDto(
  val participantId: String = "",
  val drawingId: String? = null,
)

@Serializable
private data class ForceMutePayloadDto(
  val by: String = "",
)

@Serializable
private data class PointerUpdatedPayloadDto(
  val participantId: String = "",
  val avatarSeed: Int = 0,
  val displayName: String? = null,
  val timeMs: Long? = null,
  val price: Double? = null,
  val updatedAtMs: Long = 0L,
)

@Serializable
private data class RoomTradeCalloutDto(
  val id: String,
  val participantId: String,
  val avatarSeed: Int,
  val displayName: String? = null,
  val venue: String? = null,
  val action: String,
  val isLong: Boolean,
  val price: Double,
  val leverage: Int? = null,
  val pnlPercent: Double? = null,
  val marketSymbol: String? = null,
  val createdAtMs: Long = 0L,
)

@Serializable
private data class TradeCalloutPayloadDto(
  val callout: RoomTradeCalloutDto,
)

@Serializable
private data class RoomReactionDto(
  val id: String,
  val participantId: String,
  val avatarSeed: Int,
  val displayName: String? = null,
  val kind: String,
  val drawingId: String? = null,
  val createdAtMs: Long = 0L,
)

@Serializable
private data class ReactionAddedPayloadDto(
  val reaction: RoomReactionDto,
)

@Serializable
private data class RoomPriceAlertHitDto(
  val id: String,
  val participantId: String,
  val avatarSeed: Int,
  val displayName: String? = null,
  val symbol: String,
  val targetPrice: Double,
  val direction: String,
  val createdAtMs: Long = 0L,
)

@Serializable
private data class PriceAlertHitPayloadDto(
  val alert: RoomPriceAlertHitDto,
)

sealed interface RoomSocketCommand {
  data class UpsertDrawing(val drawing: SyncedChartDrawing) : RoomSocketCommand

  data class RemoveDrawing(val drawingId: String) : RoomSocketCommand

  data object ClearDrawings : RoomSocketCommand

  data class SyncPosition(val position: SyncedRoomPosition?) : RoomSocketCommand

  data class SyncViewport(val viewport: RoomViewportState) : RoomSocketCommand

  data class SetPresenter(val participantId: String) : RoomSocketCommand

  data class SetSettings(val hostOnlyDraw: Boolean? = null, val locked: Boolean? = null) :
    RoomSocketCommand

  data class SwitchMarket(
    val marketId: String,
    val marketSymbol: String? = null,
    val timeframe: ChartTimeframe? = null,
  ) : RoomSocketCommand

  data class EditingLock(val drawingId: String?) : RoomSocketCommand

  data class UpdateProfile(val displayName: String?) : RoomSocketCommand

  data class MuteParticipant(val participantId: String) : RoomSocketCommand

  data class KickParticipant(val participantId: String) : RoomSocketCommand

  data class PointerMove(val timeMs: Long?, val price: Double?) : RoomSocketCommand

  data class TradeCallout(
    val action: String,
    val isLong: Boolean,
    val price: Double,
    val leverage: Int? = null,
    val pnlPercent: Double? = null,
    val marketSymbol: String? = null,
  ) : RoomSocketCommand

  data class React(val kind: String, val drawingId: String? = null) : RoomSocketCommand

  data class PriceAlertHit(
    val symbol: String,
    val targetPrice: Double,
    val direction: String,
  ) : RoomSocketCommand
}

sealed interface RoomSocketEvent {
  data class Snapshot(val snapshot: RoomSnapshotDto) : RoomSocketEvent

  data class Presence(val participants: List<RoomParticipant>) : RoomSocketEvent

  data class DrawingUpserted(val drawing: SyncedChartDrawing) : RoomSocketEvent

  data class DrawingRemoved(val drawingId: String) : RoomSocketEvent

  data object DrawingsCleared : RoomSocketEvent

  data class PositionsUpdated(val positions: List<SyncedRoomPosition>) : RoomSocketEvent

  data class ViewportUpdated(
    val presenterId: String,
    val viewport: RoomViewportState,
  ) : RoomSocketEvent

  data class RoomMetaUpdated(
    val ownerId: String,
    val presenterId: String,
    val settings: RoomSettingsDto,
  ) : RoomSocketEvent

  data class MarketChanged(
    val marketId: String,
    val marketSymbol: String?,
    val viewport: RoomViewportState,
  ) : RoomSocketEvent

  data class EditingLock(val participantId: String, val drawingId: String?) : RoomSocketEvent

  data class ForceMute(val by: String) : RoomSocketEvent

  data class PointerUpdated(
    val participantId: String,
    val pointer: RoomLaserPointer?,
  ) : RoomSocketEvent

  data class TradeCalloutReceived(val callout: RoomTradeCallout) : RoomSocketEvent

  data class ReactionAdded(val reaction: RoomReaction) : RoomSocketEvent

  data class PriceAlertHitReceived(val alert: RoomPriceAlertHit) : RoomSocketEvent

  data object RoomEnded : RoomSocketEvent

  data class ServerError(
    val message: String,
    val code: String? = null,
    val drawingId: String? = null,
  ) : RoomSocketEvent
}

enum class RoomSessionCloseReason {
  Transient,
  RoomEnded,
  Kicked,
  Unauthorized,
}

internal val RoomJson = Json {
  ignoreUnknownKeys = true
  explicitNulls = true
  encodeDefaults = true
}

internal fun encodeRoomSocketCommand(command: RoomSocketCommand): String =
  when (command) {
    is RoomSocketCommand.UpsertDrawing ->
      RoomJson.encodeToString(UpsertDrawingEnvelope(drawing = command.drawing.toDto()))
    is RoomSocketCommand.RemoveDrawing ->
      RoomJson.encodeToString(RemoveDrawingEnvelope(drawingId = command.drawingId))
    RoomSocketCommand.ClearDrawings -> RoomJson.encodeToString(ClearDrawingsEnvelope())
    is RoomSocketCommand.SyncPosition ->
      RoomJson.encodeToString(SyncPositionEnvelope(position = command.position?.toDto()))
    is RoomSocketCommand.SyncViewport ->
      RoomJson.encodeToString(SyncViewportEnvelope(viewport = command.viewport.toDto()))
    is RoomSocketCommand.SetPresenter ->
      RoomJson.encodeToString(SetPresenterEnvelope(participantId = command.participantId))
    is RoomSocketCommand.SetSettings ->
      RoomJson.encodeToString(
        SetSettingsEnvelope(hostOnlyDraw = command.hostOnlyDraw, locked = command.locked),
      )
    is RoomSocketCommand.SwitchMarket ->
      RoomJson.encodeToString(
        SwitchMarketEnvelope(
          marketId = command.marketId,
          marketSymbol = command.marketSymbol,
          timeframe = command.timeframe?.name,
        ),
      )
    is RoomSocketCommand.EditingLock ->
      RoomJson.encodeToString(EditingLockEnvelope(drawingId = command.drawingId))
    is RoomSocketCommand.UpdateProfile ->
      RoomJson.encodeToString(UpdateProfileEnvelope(displayName = command.displayName))
    is RoomSocketCommand.MuteParticipant ->
      RoomJson.encodeToString(
        ParticipantActionEnvelope(type = "mute_participant", participantId = command.participantId),
      )
    is RoomSocketCommand.KickParticipant ->
      RoomJson.encodeToString(
        ParticipantActionEnvelope(type = "kick_participant", participantId = command.participantId),
      )
    is RoomSocketCommand.PointerMove ->
      RoomJson.encodeToString(PointerMoveEnvelope(timeMs = command.timeMs, price = command.price))
    is RoomSocketCommand.TradeCallout ->
      RoomJson.encodeToString(
        TradeCalloutEnvelope(
          action = command.action,
          isLong = command.isLong,
          price = command.price,
          leverage = command.leverage,
          pnlPercent = command.pnlPercent,
          marketSymbol = command.marketSymbol,
        ),
      )
    is RoomSocketCommand.React ->
      RoomJson.encodeToString(ReactEnvelope(kind = command.kind, drawingId = command.drawingId))
    is RoomSocketCommand.PriceAlertHit ->
      RoomJson.encodeToString(
        PriceAlertHitEnvelope(
          symbol = command.symbol,
          targetPrice = command.targetPrice,
          direction = command.direction,
        ),
      )
  }

internal fun decodeRoomSocketEvent(rawText: String, selfId: String): RoomSocketEvent? {
  val element =
    runCatching { RoomJson.parseToJsonElement(rawText) as? JsonObject }.getOrNull() ?: return null
  return when (element["type"]?.jsonPrimitive?.content) {
    "snapshot" -> RoomSocketEvent.Snapshot(RoomJson.decodeFromJsonElement<RoomSnapshotDto>(element))
    "presence" -> {
      val payload = RoomJson.decodeFromJsonElement<PresencePayloadDto>(element)
      RoomSocketEvent.Presence(payload.participants.map { it.toDomain() })
    }
    "drawing_upserted" -> {
      val payload = RoomJson.decodeFromJsonElement<DrawingUpsertedPayloadDto>(element)
      payload.drawing.toDomain()?.let(RoomSocketEvent::DrawingUpserted)
    }
    "drawing_removed" -> {
      val payload = RoomJson.decodeFromJsonElement<DrawingRemovedPayloadDto>(element)
      RoomSocketEvent.DrawingRemoved(payload.drawingId)
    }
    "drawings_cleared" -> RoomSocketEvent.DrawingsCleared
    "positions_updated" -> {
      val payload = RoomJson.decodeFromJsonElement<PositionsUpdatedPayloadDto>(element)
      RoomSocketEvent.PositionsUpdated(payload.positions.map { it.toDomain(selfId) })
    }
    "viewport_updated" -> {
      val payload = RoomJson.decodeFromJsonElement<ViewportUpdatedPayloadDto>(element)
      RoomSocketEvent.ViewportUpdated(payload.presenterId, payload.viewport.toDomain())
    }
    "room_meta_updated" -> {
      val payload = RoomJson.decodeFromJsonElement<RoomMetaUpdatedPayloadDto>(element)
      RoomSocketEvent.RoomMetaUpdated(payload.ownerId, payload.presenterId, payload.settings)
    }
    "market_changed" -> {
      val payload = RoomJson.decodeFromJsonElement<MarketChangedPayloadDto>(element)
      RoomSocketEvent.MarketChanged(
        payload.marketId,
        payload.marketSymbol,
        payload.viewport.toDomain(),
      )
    }
    "editing_lock" -> {
      val payload = RoomJson.decodeFromJsonElement<EditingLockPayloadDto>(element)
      RoomSocketEvent.EditingLock(payload.participantId, payload.drawingId)
    }
    "force_mute" -> {
      val payload = RoomJson.decodeFromJsonElement<ForceMutePayloadDto>(element)
      RoomSocketEvent.ForceMute(payload.by)
    }
    "pointer_updated" -> {
      val payload = RoomJson.decodeFromJsonElement<PointerUpdatedPayloadDto>(element)
      val t = payload.timeMs
      val p = payload.price
      val pointer =
        if (t != null && p != null) {
          RoomLaserPointer(
            participantId = payload.participantId,
            avatarSeed = payload.avatarSeed,
            displayName = payload.displayName,
            timeMs = t,
            price = p,
            updatedAtMs = payload.updatedAtMs,
          )
        } else null
      RoomSocketEvent.PointerUpdated(payload.participantId, pointer)
    }
    "trade_callout" -> {
      val dto = RoomJson.decodeFromJsonElement<TradeCalloutPayloadDto>(element).callout
      RoomSocketEvent.TradeCalloutReceived(
        RoomTradeCallout(
          id = dto.id,
          participantId = dto.participantId,
          avatarSeed = dto.avatarSeed,
          displayName = dto.displayName,
          venue = dto.venue,
          action = dto.action,
          isLong = dto.isLong,
          price = dto.price,
          leverage = dto.leverage,
          pnlPercent = dto.pnlPercent,
          marketSymbol = dto.marketSymbol,
          createdAtMs = dto.createdAtMs,
        ),
      )
    }
    "reaction_added" -> {
      val dto = RoomJson.decodeFromJsonElement<ReactionAddedPayloadDto>(element).reaction
      val kind = RoomReactionKind.fromWire(dto.kind) ?: return null
      RoomSocketEvent.ReactionAdded(
        RoomReaction(
          id = dto.id,
          participantId = dto.participantId,
          avatarSeed = dto.avatarSeed,
          displayName = dto.displayName,
          kind = kind,
          drawingId = dto.drawingId,
          createdAtMs = dto.createdAtMs,
        ),
      )
    }
    "price_alert_hit" -> {
      val dto = RoomJson.decodeFromJsonElement<PriceAlertHitPayloadDto>(element).alert
      RoomSocketEvent.PriceAlertHitReceived(
        RoomPriceAlertHit(
          id = dto.id,
          participantId = dto.participantId,
          avatarSeed = dto.avatarSeed,
          displayName = dto.displayName,
          symbol = dto.symbol,
          targetPrice = dto.targetPrice,
          direction = dto.direction,
          createdAtMs = dto.createdAtMs,
        ),
      )
    }
    "room_ended" -> RoomSocketEvent.RoomEnded
    "error" -> {
      val msg = element["message"]?.jsonPrimitive?.content ?: "Room error"
      val code = element["code"]?.jsonPrimitive?.content
      val drawingId = element["drawingId"]?.jsonPrimitive?.content
      RoomSocketEvent.ServerError(message = msg, code = code, drawingId = drawingId)
    }
    else -> null
  }
}
