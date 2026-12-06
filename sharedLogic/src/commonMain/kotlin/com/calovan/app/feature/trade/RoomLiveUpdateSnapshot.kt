package com.calovan.app.feature.trade

import com.calovan.app.data.MarketQuote
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * Platform-neutral live trading room snapshot driving Android Live Updates (API 36/37 promoted
 * ongoing notifications) and unit-testable presentation formatting.
 */
data class RoomLiveUpdateSnapshot(
  val roomId: String,
  val venueId: String,
  val venueName: String,
  val marketSymbol: String,
  val marketId: String?,
  val startedAtEpochMs: Long,
  val startedAtElapsedRealtimeMs: Long,
  val markPrice: Double?,
  val markPriceText: String,
  val compactPriceText: String,
  val changePercent24h: Double?,
  val connected: Boolean,
  val participantCount: Int,
  val activeSpeakerName: String?,
  val activeSpeakerIsSelf: Boolean,
  val micMuted: Boolean,
  val voiceConnected: Boolean,
  val unmutedCount: Int,
  val selfPositionLabel: String?,
  val selfPositionRoePercent: Double?,
  val calloutHeadline: String?,
  val calloutIsPositive: Boolean?,
) {
  /**
   * Compact status-bar chip string (`setShortCriticalText`), kept within Android 16's 7-character
   * budget so the Live Update chip never truncates or collapses to an icon.
   */
  val shortCriticalText: String
    get() {
      selfPositionRoePercent?.let { roe ->
        return RoomLiveUpdateFormatter.compactChipSignedPercent(roe)
      }
      if (compactPriceText.isNotEmpty() && compactPriceText.length <= 7) {
        return compactPriceText
      }
      if (!connected) {
        return "Sync…"
      }
      return marketSymbol.trim().uppercase().take(6).ifEmpty { "LIVE" }
    }

  /**
   * Structural fingerprint used to flush non-price changes immediately vs coalescing price ticks.
   */
  fun structuralKey(): String =
    listOf(
        roomId,
        venueId,
        marketSymbol,
        marketId.orEmpty(),
        connected.toString(),
        participantCount.toString(),
        activeSpeakerName.orEmpty(),
        activeSpeakerIsSelf.toString(),
        micMuted.toString(),
        voiceConnected.toString(),
        selfPositionLabel.orEmpty(),
        calloutHeadline.orEmpty(),
      )
      .joinToString("|")

  /** Deep-link URI reopening this exact room and market in Calovan. */
  fun deepLinkUri(): String {
    val cleanVenue = venueId.trim().lowercase()
    val params = buildList {
      if (cleanVenue.isNotEmpty()) add("venue=${percentEncodeQueryValue(cleanVenue)}")
      val cleanMarket = marketId?.trim()?.takeIf { it.isNotEmpty() }
      if (cleanMarket != null) add("market=${percentEncodeQueryValue(cleanMarket)}")
    }
    val base = "calovan://room/${roomId.trim()}"
    return if (params.isEmpty()) base else "$base?${params.joinToString("&")}"
  }
}

object RoomLiveUpdateFormatter {
  fun fromRoom(
    room: TradeRoomState,
    venueId: String,
    venueName: String,
    quote: MarketQuote?,
    startedAtEpochMs: Long,
    startedAtElapsedRealtimeMs: Long = 0L,
  ): RoomLiveUpdateSnapshot {
    val symbol =
      quote?.market?.symbol?.trim()?.takeIf { it.isNotEmpty() }
        ?: room.marketSymbol?.trim()?.takeIf { it.isNotEmpty() }
        ?: "ROOM"
    val markPrice = quote?.markPrice?.takeIf { it.isFinite() && it > 0.0 }
    val change24h = quote?.changePercent24h?.takeIf { it.isFinite() }

    val selfPosition =
      room.positions.firstOrNull { it.isSelf }
        ?: room.positions.firstOrNull { it.participantId == room.participantId }
    val selfPositionLabel = selfPosition?.let { pos ->
      val side = if (pos.isLong) "LONG" else "SHORT"
      val lev = pos.leverage.coerceAtLeast(1)
      "$side ${lev}×"
    }
    val selfPositionRoe = selfPosition?.let { pos ->
      val computed = markPrice?.let { computePositionRoePercent(pos, it) }
      (computed ?: pos.roePercent)?.takeIf { it.isFinite() }
    }

    val activeSpeakerId = room.activeSpeakerId?.trim()?.takeIf { it.isNotEmpty() }
    val activeSpeakerIsSelf = activeSpeakerId != null && activeSpeakerId == room.participantId
    val activeSpeakerName = activeSpeakerId?.let { speakerId ->
      val matched = room.participants.firstOrNull { it.id == speakerId }
      roomParticipantDisplayLabel(matched, speakerId)
    }

    val callout = resolveCallout(room)
    val voiceConnected =
      room.voiceStatus == RoomVoiceStatus.CONNECTED ||
        room.voiceStatus == RoomVoiceStatus.CONNECTING

    return RoomLiveUpdateSnapshot(
      roomId = room.roomId,
      venueId = venueId,
      venueName = venueName,
      marketSymbol = symbol,
      marketId = quote?.market?.id ?: room.marketId,
      startedAtEpochMs = startedAtEpochMs,
      startedAtElapsedRealtimeMs = startedAtElapsedRealtimeMs,
      markPrice = markPrice,
      markPriceText = markPrice?.let(::markPrice) ?: "",
      compactPriceText = markPrice?.let(::compactPrice) ?: "",
      changePercent24h = change24h,
      connected = room.connected,
      participantCount = room.participants.size.coerceAtLeast(1),
      activeSpeakerName = activeSpeakerName,
      activeSpeakerIsSelf = activeSpeakerIsSelf,
      micMuted = room.micMuted,
      voiceConnected = voiceConnected,
      unmutedCount = room.unmutedParticipantIds.size,
      selfPositionLabel = selfPositionLabel,
      selfPositionRoePercent = selfPositionRoe,
      calloutHeadline = callout?.first,
      calloutIsPositive = callout?.second,
    )
  }

  /**
   * Notification title (`contentTitle`), always non-empty and compact for collapsed Lock Screen.
   */
  fun contentTitle(snapshot: RoomLiveUpdateSnapshot): String =
    if (snapshot.markPriceText.isNotEmpty()) {
      "${snapshot.marketSymbol} · ${snapshot.markPriceText}"
    } else {
      "${snapshot.marketSymbol} Room"
    }

  /**
   * Concise sub-header shown beside the app label and chronometer without truncating Lock Screen.
   */
  fun subText(snapshot: RoomLiveUpdateSnapshot): String =
    if (snapshot.connected) {
      snapshot.roomId
    } else {
      "Reconnecting"
    }

  /** Concise single-line summary shown in collapsed notification state. */
  fun collapsedSummary(snapshot: RoomLiveUpdateSnapshot): String {
    snapshot.calloutHeadline
      ?.takeIf { it.isNotBlank() }
      ?.let {
        return it
      }
    val presence = presenceLine(snapshot)
    val posLabel = snapshot.selfPositionLabel
    val posRoe = snapshot.selfPositionRoePercent
    if (posLabel != null && posRoe != null) {
      return "$posLabel ${signedPercent(posRoe)} · $presence"
    }
    snapshot.changePercent24h?.let { change ->
      return "${deltaBadge(change)} · $presence"
    }
    return presence
  }

  /** Multi-line body for Android 16 (`BigTextStyle`) and legacy ongoing notification expansion. */
  fun expandedBigText(snapshot: RoomLiveUpdateSnapshot): String {
    val lines = mutableListOf<String>()
    val marketLineParts = buildList {
      snapshot.changePercent24h?.let { add("${deltaBadge(it)} (24h)") }
      val posLabel = snapshot.selfPositionLabel
      if (posLabel != null) {
        val roePart = snapshot.selfPositionRoePercent?.let { " ${signedPercent(it)}" }.orEmpty()
        add("$posLabel$roePart")
      } else if (snapshot.changePercent24h != null) {
        add(snapshot.venueName)
      }
    }
    if (marketLineParts.isNotEmpty()) {
      lines += marketLineParts.joinToString(" · ")
    }
    snapshot.calloutHeadline?.takeIf { it.isNotBlank() }?.let { lines += it }
    lines += presenceLine(snapshot)
    return lines.joinToString("\n")
  }

  fun presenceLine(snapshot: RoomLiveUpdateSnapshot): String {
    val speaker = snapshot.activeSpeakerName
    if (speaker != null) {
      val speakingText =
        if (snapshot.activeSpeakerIsSelf) "You’re speaking" else "$speaker speaking"
      return "$speakingText · ${snapshot.participantCount} live"
    }
    val micText = if (snapshot.micMuted) "Listening" else "Mic live"
    return "${snapshot.participantCount} live · $micText"
  }

  fun markPrice(price: Double): String {
    if (!price.isFinite() || price <= 0.0) return ""
    val decimals =
      when {
        price >= 1_000.0 -> 2
        price >= 10.0 -> 2
        price >= 1.0 -> 3
        price >= 0.01 -> 4
        else -> 6
      }
    return "$${formatGroupedDecimal(price, decimals)}"
  }

  /** Compact price string guaranteed <= 7 chars for status-bar chips and metric cells. */
  fun compactPrice(price: Double): String {
    if (!price.isFinite() || price <= 0.0) return ""
    return when {
      price >= 999_500.0 -> "$${formatFixed(price / 1_000_000.0, 1)}M"
      price >= 100_000.0 -> "$${formatFixed(price / 1_000.0, 0)}K"
      price >= 10_000.0 -> "$${formatFixed(price / 1_000.0, 1)}K"
      price >= 1_000.0 -> "$${formatFixed(price / 1_000.0, 2)}K"
      price >= 100.0 -> "$${formatFixed(price, 1)}"
      price >= 1.0 -> "$${formatFixed(price, 2)}"
      price >= 0.01 -> "$${formatFixed(price, 3)}"
      else -> "$${formatFixed(price, 4)}"
    }
  }

  fun signedPercent(percent: Double): String {
    val sign = if (percent >= 0.0) "+" else "−"
    val mag = abs(percent)
    val decimals = if (mag >= 100.0) 0 else 1
    return "$sign${formatFixed(mag, decimals)}%"
  }

  /** Chip-safe signed percentage (<= 7 chars) for Android 16 `setShortCriticalText`. */
  fun compactChipSignedPercent(percent: Double): String {
    val sign = if (percent >= 0.0) "+" else "-"
    val mag = abs(percent)
    val formatted =
      when {
        mag >= 1_000.0 -> "${formatFixed(mag / 1_000.0, 1)}K"
        mag >= 100.0 -> formatFixed(mag, 0)
        else -> formatFixed(mag, 1)
      }
    return "$sign$formatted%"
  }

  fun deltaBadge(percent: Double): String {
    val arrow = if (percent >= 0.0) "▲" else "▼"
    val mag = abs(percent)
    val decimals = if (mag >= 100.0) 1 else 2
    return "$arrow ${formatFixed(mag, decimals)}%"
  }

  private fun resolveCallout(room: TradeRoomState): Pair<String, Boolean?>? {
    room.activeAlertBanner?.let { alert ->
      val arrow = if (alert.direction.equals("below", ignoreCase = true)) "↓" else "↑"
      val isPositive = !alert.direction.equals("below", ignoreCase = true)
      return "${alert.symbol} hit $arrow ${compactPrice(alert.targetPrice)}" to isPositive
    }
    room.activeCalloutBanner?.let { callout ->
      val actor =
        callout.displayName?.trim()?.takeIf { it.isNotEmpty() }
          ?: roomParticipantDisplayLabel(
            room.participants.firstOrNull { it.id == callout.participantId },
            callout.participantId,
          )
      val side = if (callout.isLong) "Long" else "Short"
      val lev = callout.leverage?.takeIf { it > 0 }?.let { " ${it}×" }.orEmpty()
      val price = compactPrice(callout.price)
      val headline =
        when (callout.action.lowercase()) {
          "close" -> {
            val pnl = callout.pnlPercent?.let { " ${signedPercent(it)}" }.orEmpty()
            "$actor · Closed $side$pnl"
          }
          else -> "$actor · $side$lev @ $price"
        }
      val positive = callout.pnlPercent?.let { it >= 0.0 } ?: callout.isLong
      return headline to positive
    }
    return null
  }

  private fun formatGroupedDecimal(value: Double, decimals: Int): String {
    val scale = 10.0.pow(decimals)
    val rounded = (abs(value) * scale).roundToLong()
    val factor = scale.roundToLong()
    val whole = rounded / factor
    val frac = rounded % factor
    val wholeStr = whole.toString().reversed().chunked(3).joinToString(",").reversed()
    if (decimals == 0) return wholeStr
    val fracStr = frac.toString().padStart(decimals, '0')
    return "$wholeStr.$fracStr"
  }

  private fun formatFixed(value: Double, decimals: Int): String {
    if (decimals <= 0) return floor(abs(value) + 0.5).toLong().toString()
    val scale = 10.0.pow(decimals)
    val rounded = (abs(value) * scale).roundToLong()
    val factor = scale.roundToLong()
    val whole = rounded / factor
    val frac = rounded % factor
    return "$whole.${frac.toString().padStart(decimals, '0')}"
  }
}

private fun percentEncodeQueryValue(raw: String): String {
  val sb = StringBuilder(raw.length)
  for (byte in raw.encodeToByteArray()) {
    val c = byte.toInt() and 0xFF
    val isUnreserved =
      (c in 'a'.code..'z'.code) ||
        (c in 'A'.code..'Z'.code) ||
        (c in '0'.code..'9'.code) ||
        c == '-'.code ||
        c == '_'.code ||
        c == '.'.code ||
        c == '~'.code
    if (isUnreserved) {
      sb.append(c.toChar())
    } else {
      sb.append('%')
      sb.append("0123456789ABCDEF"[c ushr 4])
      sb.append("0123456789ABCDEF"[c and 0x0F])
    }
  }
  return sb.toString()
}
