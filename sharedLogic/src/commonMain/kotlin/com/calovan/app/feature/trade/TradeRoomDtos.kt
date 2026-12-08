package com.calovan.app.feature.trade

import com.calovan.app.venue.model.ChartTimeframe
import kotlinx.serialization.Serializable

@Serializable
data class CreateRoomRequestDto(
  val marketId: String,
  val marketSymbol: String? = null,
  val participantId: String,
  val avatarSeed: Int,
  val displayName: String? = null,
  val avatarUrl: String? = null,
  val venue: String? = null,
  val timeframe: String? = null,
)

@Serializable
data class JoinRoomRequestDto(
  val participantId: String,
  val avatarSeed: Int,
  val displayName: String? = null,
  val avatarUrl: String? = null,
  val venue: String? = null,
)

@Serializable
data class RoomParticipantDto(
  val id: String,
  val avatarSeed: Int,
  val displayName: String? = null,
  val avatarUrl: String? = null,
  val venue: String? = null,
  val role: String = "editor",
)

@Serializable
data class RoomViewportDto(
  val timeframe: String = ChartTimeframe.Default.name,
  val rightTimeMs: Long? = null,
  val visibleCandles: Double? = null,
  val updatedAtMs: Long = 0L,
)

@Serializable
data class RoomSettingsDto(
  val hostOnlyDraw: Boolean = false,
  val locked: Boolean = false,
)

@Serializable
data class RoomDrawingDto(
  val type: String,
  val id: String,
  val authorId: String = "",
  val updatedAtMs: Long = 0L,
  val revision: Long = 0L,
  val price: Double? = null,
  val startTimeMs: Long? = null,
  val startPrice: Double? = null,
  val endTimeMs: Long? = null,
  val endPrice: Double? = null,
  val entryPrice: Double? = null,
  val targetPrice: Double? = null,
  val stopPrice: Double? = null,
)

@Serializable
data class RoomPositionDto(
  val id: String,
  val participantId: String,
  val avatarSeed: Int,
  val isLong: Boolean,
  val entryPrice: Double,
  val leverage: Int,
  val sizeLabel: String? = null,
  val roePercent: Double? = null,
)

@Serializable
data class RoomSnapshotDto(
  val roomId: String,
  val marketId: String,
  val marketSymbol: String? = null,
  val venue: String? = null,
  val ownerId: String = "",
  val presenterId: String = "",
  val settings: RoomSettingsDto = RoomSettingsDto(),
  val viewport: RoomViewportDto = RoomViewportDto(),
  val participants: List<RoomParticipantDto> = emptyList(),
  val drawings: List<RoomDrawingDto> = emptyList(),
  val positions: List<RoomPositionDto> = emptyList(),
)

@Serializable
data class RoomJoinResponseDto(
  val roomId: String,
  val marketId: String,
  val marketSymbol: String? = null,
  val venue: String? = null,
  val participantId: String,
  val participantToken: String,
  val role: String = "editor",
  val endsAt: Long,
  val snapshot: RoomSnapshotDto,
)

@Serializable
data class RoomMetaDto(
  val roomId: String,
  val marketId: String,
  val marketSymbol: String? = null,
  val venue: String? = null,
  val participantCount: Int = 0,
  val endsAt: Long,
)

@Serializable
data class RoomVoiceTokenDto(
  val token: String,
  val expiresOn: String,
)
