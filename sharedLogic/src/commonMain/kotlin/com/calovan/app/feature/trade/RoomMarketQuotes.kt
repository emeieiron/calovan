package com.calovan.app.feature.trade

import com.calovan.app.data.MarketQuote
import com.calovan.app.venue.model.MarketKind

private fun normalizeBaseSymbol(raw: String): String =
  raw.trim().uppercase().substringBefore('-').substringBefore('/').substringBefore('_')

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
      ?: marketId?.trim()?.let(::normalizeBaseSymbol)?.takeIf { it.isNotEmpty() }
      ?: return null
  val exactSymbolMatches = quotes.filter {
    it.market.symbol.equals(candidateSymbol, ignoreCase = true)
  }
  if (exactSymbolMatches.isNotEmpty()) {
    return exactSymbolMatches.firstOrNull { it.market.kind == MarketKind.PERP }
      ?: exactSymbolMatches.firstOrNull()
  }
  val normalizedTarget = normalizeBaseSymbol(candidateSymbol)
  if (normalizedTarget.isEmpty()) return null
  val baseSymbolMatches = quotes.filter {
    normalizeBaseSymbol(it.market.symbol) == normalizedTarget
  }
  return baseSymbolMatches.firstOrNull { it.market.kind == MarketKind.PERP }
    ?: baseSymbolMatches.firstOrNull()
}
