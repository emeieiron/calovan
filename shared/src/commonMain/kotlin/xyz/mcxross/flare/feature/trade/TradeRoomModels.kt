package xyz.mcxross.flare.feature.trade

import androidx.compose.runtime.Immutable
import kotlin.math.abs
import xyz.mcxross.flare.venue.model.ChartTimeframe

/**
 * A person currently inside the collaborative room. Only [MAX_VISIBLE_ROOM_AVATARS] portraits
 * render directly in the header before collapsing the remainder into a `+N` counter.
 */
@Immutable
data class RoomParticipant(
  val id: String,
  val avatarSeed: Int,
  val avatarUrl: String? = null,
  val displayName: String? = null,
  val venue: String? = null,
  val isHost: Boolean = false,
)

/**
 * Shared chart annotations synchronized across every room member in domain coordinates (`timeMs`
 * epoch milliseconds on X and USD `price` on Y) so drawings anchor to the exact same candles and
 * prices on every device and timeframe.
 */
@Immutable
sealed interface SyncedChartDrawing {
  val id: String
  val authorId: String
  val updatedAtMs: Long
  val revision: Long

  @Immutable
  data class HorizontalLevel(
    override val id: String,
    val price: Double,
    override val authorId: String,
    override val updatedAtMs: Long = 0L,
    override val revision: Long = 0L,
  ) : SyncedChartDrawing

  @Immutable
  data class TrendLine(
    override val id: String,
    val startTimeMs: Long,
    val startPrice: Double,
    val endTimeMs: Long,
    val endPrice: Double,
    override val authorId: String,
    override val updatedAtMs: Long = 0L,
    override val revision: Long = 0L,
  ) : SyncedChartDrawing

  @Immutable
  data class PositionSetup(
    override val id: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val entryPrice: Double,
    val targetPrice: Double,
    val stopPrice: Double,
    override val authorId: String,
    override val updatedAtMs: Long = 0L,
    override val revision: Long = 0L,
  ) : SyncedChartDrawing {
    val isLong: Boolean
      get() = targetPrice >= entryPrice

    val riskRewardRatio: Double?
      get() {
        val risk = abs(entryPrice - stopPrice)
        val reward = abs(targetPrice - entryPrice)
        return if (risk > 1e-9) reward / risk else null
      }

    val targetPercent: Double
      get() = if (entryPrice > 0.0) ((targetPrice - entryPrice) / entryPrice) * 100.0 else 0.0

    val stopPercent: Double
      get() = if (entryPrice > 0.0) ((stopPrice - entryPrice) / entryPrice) * 100.0 else 0.0
  }

  @Immutable
  data class Rectangle(
    override val id: String,
    val startTimeMs: Long,
    val startPrice: Double,
    val endTimeMs: Long,
    val endPrice: Double,
    override val authorId: String,
    override val updatedAtMs: Long = 0L,
    override val revision: Long = 0L,
  ) : SyncedChartDrawing

  @Immutable
  data class FibRetracement(
    override val id: String,
    val startTimeMs: Long,
    val startPrice: Double,
    val endTimeMs: Long,
    val endPrice: Double,
    override val authorId: String,
    override val updatedAtMs: Long = 0L,
    override val revision: Long = 0L,
  ) : SyncedChartDrawing

  @Immutable
  data class PriceRange(
    override val id: String,
    val startTimeMs: Long,
    val startPrice: Double,
    val endTimeMs: Long,
    val endPrice: Double,
    override val authorId: String,
    override val updatedAtMs: Long = 0L,
    override val revision: Long = 0L,
  ) : SyncedChartDrawing
}

/**
 * A live open position in the active market synced across room members and drawn directly on the
 * chart at its [entryPrice].
 */
@Immutable
data class SyncedRoomPosition(
  val id: String,
  val participantId: String,
  val avatarSeed: Int,
  val isLong: Boolean,
  val entryPrice: Double,
  val leverage: Int,
  val sizeLabel: String? = null,
  val roePercent: Double? = null,
  val isSelf: Boolean = false,
)

fun computePositionRoePercent(position: SyncedRoomPosition, markPrice: Double): Double? {
  if (
    !markPrice.isFinite() ||
      markPrice <= 0.0 ||
      !position.entryPrice.isFinite() ||
      position.entryPrice <= 0.0
  ) {
    return null
  }
  val move =
    ((markPrice - position.entryPrice) / position.entryPrice) * if (position.isLong) 1.0 else -1.0
  return move * position.leverage.coerceAtLeast(1) * 100.0
}

@Immutable
data class RoomLaserPointer(
  val participantId: String,
  val avatarSeed: Int,
  val displayName: String? = null,
  val timeMs: Long,
  val price: Double,
  val updatedAtMs: Long = 0L,
)

@Immutable
data class RoomTradeCallout(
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

enum class RoomReactionKind(val wireName: String, val label: String) {
  WATCHING("watching", "Watching"),
  SETUP("setup", "Setup"),
  TAKING("taking", "Taking"),
  FIRE("fire", "Fire");

  companion object {
    fun fromWire(value: String): RoomReactionKind? = entries.firstOrNull { it.wireName == value }
  }
}

@Immutable
data class RoomReaction(
  val id: String,
  val participantId: String,
  val avatarSeed: Int,
  val displayName: String? = null,
  val kind: RoomReactionKind,
  val drawingId: String? = null,
  val createdAtMs: Long = 0L,
)

@Immutable
data class RoomPriceAlertHit(
  val id: String,
  val participantId: String,
  val avatarSeed: Int,
  val displayName: String? = null,
  val symbol: String,
  val targetPrice: Double,
  val direction: String,
  val createdAtMs: Long = 0L,
)

@Immutable
data class RoomViewportState(
  val timeframe: ChartTimeframe,
  val rightTimeMs: Long? = null,
  val visibleCandles: Double? = null,
  val updatedAtMs: Long = 0L,
)

@Immutable
data class RoomViewportSyncTarget(
  val generation: Long,
  val rightTimeMs: Long,
  val visibleCandles: Double? = null,
  val animate: Boolean = true,
)

@Immutable
data class RoomAudioDevice(
  val id: String,
  val label: String,
)

enum class ChartDrawTool {
  POINTER,
  TREND_LINE,
  POSITION_SETUP,
  RECTANGLE,
  LEVEL,
  FIB_RETRACEMENT,
  PRICE_RANGE,
}

@Immutable
data class TradeRoomState(
  val roomId: String,
  val marketId: String? = null,
  val marketSymbol: String? = null,
  val participantId: String = "",
  val participantToken: String? = null,
  val ownerId: String = "",
  val presenterId: String = "",
  val isHost: Boolean = false,
  val connected: Boolean = true,
  val hostOnlyDraw: Boolean = false,
  val locked: Boolean = false,
  val followingPresenter: Boolean = true,
  val presenterViewport: RoomViewportState? = null,
  val sharePosition: Boolean = true,
  val hidePositionSize: Boolean = true,
  val selfDisplayName: String? = null,
  val participants: List<RoomParticipant> = emptyList(),
  val drawings: List<SyncedChartDrawing> = emptyList(),
  val positions: List<SyncedRoomPosition> = emptyList(),
  val editingLocks: Map<String, String> = emptyMap(),
  val laserPointers: Map<String, RoomLaserPointer> = emptyMap(),
  val tradeCallouts: List<RoomTradeCallout> = emptyList(),
  val activeCalloutBanner: RoomTradeCallout? = null,
  val activeAlertBanner: RoomPriceAlertHit? = null,
  val reactions: List<RoomReaction> = emptyList(),
  val canUndo: Boolean = false,
  val recentDeletedDrawing: SyncedChartDrawing? = null,
  val editingDrawings: Boolean = false,
  val activeTool: ChartDrawTool = ChartDrawTool.TREND_LINE,
  val micMuted: Boolean = false,
  val voiceStatus: RoomVoiceStatus = RoomVoiceStatus.IDLE,
  val voiceError: String? = null,
  val activeSpeakerId: String? = null,
  val unmutedParticipantIds: Set<String> = emptySet(),
  val audioDevices: List<RoomAudioDevice> = emptyList(),
  val selectedAudioDeviceId: String? = null,
  val notice: String? = null,
) {
  val isPresenter: Boolean
    get() = presenterId.isNotBlank() && presenterId == participantId

  val canEditDrawings: Boolean
    get() = !hostOnlyDraw || isHost

  val visibleAvatars: List<RoomParticipant>
    get() = participants.take(MAX_VISIBLE_ROOM_AVATARS)

  val overflowParticipantCount: Int
    get() = (participants.size - MAX_VISIBLE_ROOM_AVATARS).coerceAtLeast(0)

  fun upsertDrawing(drawing: SyncedChartDrawing): TradeRoomState {
    val index = drawings.indexOfFirst { it.id == drawing.id }
    val next =
      if (index >= 0) drawings.toMutableList().apply { this[index] = drawing }
      else drawings + drawing
    return copy(drawings = next)
  }

  fun removeDrawing(id: String): TradeRoomState =
    copy(drawings = drawings.filterNot { it.id == id })

  fun syncPositions(updated: List<SyncedRoomPosition>): TradeRoomState = copy(positions = updated)

  companion object {
    const val MAX_VISIBLE_ROOM_AVATARS = 3
  }
}
