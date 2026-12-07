package com.calovan.app.feature.trade

import com.calovan.app.venue.model.ChartTimeframe

fun RoomParticipantDto.toDomain(): RoomParticipant =
  RoomParticipant(
    id = id,
    avatarSeed = avatarSeed,
    avatarUrl = avatarUrl,
    displayName = displayName,
    venue = venue,
    isHost = role == "owner",
  )

fun RoomViewportDto.toDomain(): RoomViewportState =
  RoomViewportState(
    timeframe =
      ChartTimeframe.entries.firstOrNull { it.name == timeframe } ?: ChartTimeframe.Default,
    rightTimeMs = rightTimeMs,
    visibleCandles = visibleCandles,
    updatedAtMs = updatedAtMs,
  )

fun RoomViewportState.toDto(): RoomViewportDto =
  RoomViewportDto(
    timeframe = timeframe.name,
    rightTimeMs = rightTimeMs,
    visibleCandles = visibleCandles,
    updatedAtMs = updatedAtMs,
  )

fun RoomPositionDto.toDomain(selfId: String): SyncedRoomPosition =
  SyncedRoomPosition(
    id = id,
    participantId = participantId,
    avatarSeed = avatarSeed,
    isLong = isLong,
    entryPrice = entryPrice,
    leverage = leverage,
    sizeLabel = sizeLabel,
    roePercent = roePercent,
    isSelf = participantId == selfId,
  )

fun SyncedRoomPosition.toDto(): RoomPositionDto =
  RoomPositionDto(
    id = id,
    participantId = participantId,
    avatarSeed = avatarSeed,
    isLong = isLong,
    entryPrice = entryPrice,
    leverage = leverage,
    sizeLabel = sizeLabel,
    roePercent = roePercent,
  )

fun SyncedChartDrawing.toDto(): RoomDrawingDto =
  when (this) {
    is SyncedChartDrawing.HorizontalLevel ->
      RoomDrawingDto(
        type = "horizontal_level",
        id = id,
        authorId = authorId,
        updatedAtMs = updatedAtMs,
        revision = revision,
        price = price,
      )
    is SyncedChartDrawing.TrendLine ->
      RoomDrawingDto(
        type = "trend_line",
        id = id,
        authorId = authorId,
        updatedAtMs = updatedAtMs,
        revision = revision,
        startTimeMs = startTimeMs,
        startPrice = startPrice,
        endTimeMs = endTimeMs,
        endPrice = endPrice,
      )
    is SyncedChartDrawing.PositionSetup ->
      RoomDrawingDto(
        type = "position_setup",
        id = id,
        authorId = authorId,
        updatedAtMs = updatedAtMs,
        revision = revision,
        startTimeMs = startTimeMs,
        endTimeMs = endTimeMs,
        entryPrice = entryPrice,
        targetPrice = targetPrice,
        stopPrice = stopPrice,
      )
    is SyncedChartDrawing.Rectangle ->
      RoomDrawingDto(
        type = "rectangle",
        id = id,
        authorId = authorId,
        updatedAtMs = updatedAtMs,
        revision = revision,
        startTimeMs = startTimeMs,
        startPrice = startPrice,
        endTimeMs = endTimeMs,
        endPrice = endPrice,
      )
    is SyncedChartDrawing.FibRetracement ->
      RoomDrawingDto(
        type = "fib_retracement",
        id = id,
        authorId = authorId,
        updatedAtMs = updatedAtMs,
        revision = revision,
        startTimeMs = startTimeMs,
        startPrice = startPrice,
        endTimeMs = endTimeMs,
        endPrice = endPrice,
      )
    is SyncedChartDrawing.PriceRange ->
      RoomDrawingDto(
        type = "price_range",
        id = id,
        authorId = authorId,
        updatedAtMs = updatedAtMs,
        revision = revision,
        startTimeMs = startTimeMs,
        startPrice = startPrice,
        endTimeMs = endTimeMs,
        endPrice = endPrice,
      )
  }

fun RoomDrawingDto.toDomain(): SyncedChartDrawing? =
  when (type) {
    "horizontal_level" ->
      price?.let {
        SyncedChartDrawing.HorizontalLevel(
          id = id,
          price = it,
          authorId = authorId,
          updatedAtMs = updatedAtMs,
          revision = revision,
        )
      }
    "trend_line" ->
      if (startTimeMs != null && startPrice != null && endTimeMs != null && endPrice != null) {
        SyncedChartDrawing.TrendLine(
          id = id,
          startTimeMs = startTimeMs,
          startPrice = startPrice,
          endTimeMs = endTimeMs,
          endPrice = endPrice,
          authorId = authorId,
          updatedAtMs = updatedAtMs,
          revision = revision,
        )
      } else null
    "position_setup" ->
      if (
        startTimeMs != null &&
          endTimeMs != null &&
          entryPrice != null &&
          targetPrice != null &&
          stopPrice != null
      ) {
        SyncedChartDrawing.PositionSetup(
          id = id,
          startTimeMs = startTimeMs,
          endTimeMs = endTimeMs,
          entryPrice = entryPrice,
          targetPrice = targetPrice,
          stopPrice = stopPrice,
          authorId = authorId,
          updatedAtMs = updatedAtMs,
          revision = revision,
        )
      } else null
    "rectangle" ->
      if (startTimeMs != null && startPrice != null && endTimeMs != null && endPrice != null) {
        SyncedChartDrawing.Rectangle(
          id = id,
          startTimeMs = startTimeMs,
          startPrice = startPrice,
          endTimeMs = endTimeMs,
          endPrice = endPrice,
          authorId = authorId,
          updatedAtMs = updatedAtMs,
          revision = revision,
        )
      } else null
    "fib_retracement" ->
      if (startTimeMs != null && startPrice != null && endTimeMs != null && endPrice != null) {
        SyncedChartDrawing.FibRetracement(
          id = id,
          startTimeMs = startTimeMs,
          startPrice = startPrice,
          endTimeMs = endTimeMs,
          endPrice = endPrice,
          authorId = authorId,
          updatedAtMs = updatedAtMs,
          revision = revision,
        )
      } else null
    "price_range" ->
      if (startTimeMs != null && startPrice != null && endTimeMs != null && endPrice != null) {
        SyncedChartDrawing.PriceRange(
          id = id,
          startTimeMs = startTimeMs,
          startPrice = startPrice,
          endTimeMs = endTimeMs,
          endPrice = endPrice,
          authorId = authorId,
          updatedAtMs = updatedAtMs,
          revision = revision,
        )
      } else null
    else -> null
  }
