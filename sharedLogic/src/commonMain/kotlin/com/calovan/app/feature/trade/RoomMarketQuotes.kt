package com.calovan.app.feature.trade

import com.calovan.app.data.MarketQuote
import com.calovan.app.venue.model.MarketKind

fun normalizeRoomBaseSymbol(raw: String): String =
  raw.trim().uppercase().substringBefore('-').substringBefore('/').substringBefore('_')

/**
 * Returns true when [quote] represents the same underlying market as [room], whether compared by
 * venue-specific `marketId` or cross-venue base symbol (e.g. Decibel hex address vs Phoenix
 * `SOL-PERP` vs Hyperliquid `SOL`).
 */
fun matchesRoomMarket(room: TradeRoomState, quote: MarketQuote?): Boolean {
  if (quote == null) return true
  if (!room.marketId.isNullOrBlank() && quote.market.id.equals(room.marketId, ignoreCase = true)) {
    return true
  }
  val roomSymbol =
    room.marketSymbol?.trim()?.takeIf { it.isNotEmpty() }
      ?: room.marketId?.trim()?.takeIf {
        it.isNotEmpty() && !it.startsWith("0x", ignoreCase = true)
      }
      ?: return false
  if (quote.market.symbol.equals(roomSymbol, ignoreCase = true)) {
    return true
  }
  val targetBase = normalizeRoomBaseSymbol(roomSymbol)
  val quoteBase = normalizeRoomBaseSymbol(quote.market.symbol)
  return targetBase.isNotEmpty() && targetBase == quoteBase
}

/**
 * Returns true when a navigation route's [targetMarketIdOrSymbol] points to the same market as
 * [room] (handling venue-specific IDs, canonical IDs like `perp:SOL`, and base symbols).
 */
fun matchesRoomTarget(room: TradeRoomState, targetMarketIdOrSymbol: String?): Boolean {
  val raw = targetMarketIdOrSymbol?.trim()?.takeIf { it.isNotEmpty() } ?: return true
  if (room.marketId?.equals(raw, ignoreCase = true) == true) return true
  if (room.marketSymbol?.equals(raw, ignoreCase = true) == true) return true
  if (raw.startsWith("0x", ignoreCase = true)) return false
  val cleanedTarget = raw.substringAfter(':', raw)
  val roomSymbol =
    room.marketSymbol?.trim()?.takeIf { it.isNotEmpty() }
      ?: room.marketId?.trim()?.takeIf {
        it.isNotEmpty() && !it.startsWith("0x", ignoreCase = true)
      }
      ?: return false
  val targetBase = normalizeRoomBaseSymbol(cleanedTarget)
  val roomBase = normalizeRoomBaseSymbol(roomSymbol)
  return targetBase.isNotEmpty() && targetBase == roomBase
}

/**
 * Resolves a room's [marketId] or [marketSymbol] onto the current venue's market catalog so cross-
 * venue invites still land on the matching instrument cleanly.
 */
fun resolveRoomMarketQuote(
  quotes: List<MarketQuote>,
  marketId: String?,
  marketSymbol: String?,
): MarketQuote? {
  if (quotes.isEmpty()) return null
  if (!marketId.isNullOrBlank()) {
    quotes
      .firstOrNull { it.market.id == marketId }
      ?.let {
        return it
      }
    quotes
      .firstOrNull { it.market.id.equals(marketId, ignoreCase = true) }
      ?.let {
        return it
      }
  }
  val candidateSymbol =
    marketSymbol?.trim()?.takeIf { it.isNotEmpty() }
      ?: marketId?.trim()?.let(::normalizeRoomBaseSymbol)?.takeIf { it.isNotEmpty() }
      ?: return null
  val exactSymbolMatches = quotes.filter {
    it.market.symbol.equals(candidateSymbol, ignoreCase = true)
  }
  if (exactSymbolMatches.isNotEmpty()) {
    return exactSymbolMatches.firstOrNull { it.market.kind == MarketKind.PERP }
      ?: exactSymbolMatches.firstOrNull()
  }
  val normalizedTarget = normalizeRoomBaseSymbol(candidateSymbol)
  if (normalizedTarget.isEmpty()) return null
  val baseSymbolMatches = quotes.filter {
    normalizeRoomBaseSymbol(it.market.symbol) == normalizedTarget
  }
  return baseSymbolMatches.firstOrNull { it.market.kind == MarketKind.PERP }
    ?: baseSymbolMatches.firstOrNull()
}
