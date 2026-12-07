package com.calovan.app.feature.trade

/** A finished trade or room, shown once as a shareable recap. */
data class SessionRecap(
  val id: String,
  /** "TRADE" or "ROOM". */
  val kind: String,
  val symbol: String,
  val marketId: String,
  val side: String?,
  val leverage: Int?,
  val entryPrice: Double?,
  val exitPrice: Double?,
  val sizeLabel: String?,
  val pnlUsd: Double?,
  val roePercent: Double?,
  val rMultiple: Double?,
  val roomCode: String?,
  val participantCount: Int?,
  val drawingCount: Int?,
  val durationSeconds: Long?,
  val createdAtMs: Long,
)
