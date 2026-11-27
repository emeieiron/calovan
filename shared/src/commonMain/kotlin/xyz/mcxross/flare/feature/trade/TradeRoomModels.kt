package xyz.mcxross.flare.feature.trade

import androidx.compose.runtime.Immutable
import kotlin.math.abs

/**
 * A person currently inside the collaborative room. Only [MAX_VISIBLE_ROOM_AVATARS] portraits
 * render directly in the header before collapsing the remainder into a `+N` counter.
 */
@Immutable
data class RoomParticipant(
  val id: String,
  val avatarSeed: Int,
  val avatarUrl: String? = null,
)

/**
 * Shared chart annotations synchronized across every room member in normalized chart viewport
 * coordinates (`0.0..1.0` across plot width and height) so placed tools stay fixed on screen while
 * chart history scrolls underneath and read live prices from the visible scale.
 */
@Immutable
sealed interface SyncedChartDrawing {
  val id: String
  val authorId: String
  val updatedAtMs: Long

  @Immutable
  data class HorizontalLevel(
    override val id: String,
    val y: Double,
    override val authorId: String,
    override val updatedAtMs: Long = 0L,
  ) : SyncedChartDrawing

  @Immutable
  data class TrendLine(
    override val id: String,
    val startX: Double,
    val startY: Double,
    val endX: Double,
    val endY: Double,
    override val authorId: String,
    override val updatedAtMs: Long = 0L,
  ) : SyncedChartDrawing

  @Immutable
  data class PositionSetup(
    override val id: String,
    val startX: Double,
    val endX: Double,
    val entryY: Double,
    val targetY: Double,
    val stopY: Double,
    override val authorId: String,
    override val updatedAtMs: Long = 0L,
  ) : SyncedChartDrawing {
    val isLong: Boolean
      get() = targetY <= entryY

    val riskRewardRatio: Double?
      get() {
        val risk = abs(stopY - entryY)
        val reward = abs(entryY - targetY)
        return if (risk > 1e-9) reward / risk else null
      }

    fun targetPercent(entryPrice: Double, targetPrice: Double): Double =
      if (entryPrice > 0.0) ((targetPrice - entryPrice) / entryPrice) * 100.0 else 0.0

    fun stopPercent(entryPrice: Double, stopPrice: Double): Double =
      if (entryPrice > 0.0) ((stopPrice - entryPrice) / entryPrice) * 100.0 else 0.0
  }

  @Immutable
  data class Rectangle(
    override val id: String,
    val startX: Double,
    val startY: Double,
    val endX: Double,
    val endY: Double,
    override val authorId: String,
    override val updatedAtMs: Long = 0L,
  ) : SyncedChartDrawing

  @Immutable
  data class FibRetracement(
    override val id: String,
    val startX: Double,
    val startY: Double,
    val endX: Double,
    val endY: Double,
    override val authorId: String,
    override val updatedAtMs: Long = 0L,
  ) : SyncedChartDrawing

  @Immutable
  data class PriceRange(
    override val id: String,
    val startX: Double,
    val startY: Double,
    val endX: Double,
    val endY: Double,
    override val authorId: String,
    override val updatedAtMs: Long = 0L,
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
  val sizeLabel: String,
  val isSelf: Boolean = false,
)

enum class ChartDrawTool {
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
  val connected: Boolean = true,
  val participants: List<RoomParticipant> = emptyList(),
  val drawings: List<SyncedChartDrawing> = emptyList(),
  val positions: List<SyncedRoomPosition> = emptyList(),
  val editingDrawings: Boolean = false,
  val activeTool: ChartDrawTool = ChartDrawTool.TREND_LINE,
  val micMuted: Boolean = false,
) {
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
