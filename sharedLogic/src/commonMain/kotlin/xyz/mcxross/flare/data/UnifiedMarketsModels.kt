package xyz.mcxross.flare.data

import kotlin.math.abs
import kotlin.math.max
import kotlinx.serialization.Serializable
import xyz.mcxross.flare.venue.model.Market
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.OrderBook
import xyz.mcxross.flare.venue.model.OrderCheck
import xyz.mcxross.flare.venue.model.OrderRequest
import xyz.mcxross.flare.venue.model.OrderRules

/** One venue's concrete listing for a canonical instrument (e.g., Hyperliquid's `BTC` perp). */
@Serializable
data class VenueListing(
  val venueId: String,
  val marketId: String,
  val displayName: String,
  val symbol: String,
  val kind: MarketKind,
  val category: String = "crypto",
  val quoteAsset: String? = null,
  val markPrice: Double = 0.0,
  val previousDayPrice: Double = 0.0,
  val changePercent24h: Double = 0.0,
  val volume24h: Double = 0.0,
  val openInterest: Double = 0.0,
  val fundingRateBps: Double? = null,
  val maxLeverage: Int = 1,
  val isolatedOnly: Boolean = false,
  val priceDecimals: Int = 2,
  val sizeDecimals: Int = 2,
  val updatedAtMs: Long = 0L,
)

/** Deduplicated canonical market aggregated across one or more venues. */
@Serializable
data class CanonicalMarket(
  val canonicalId: String,
  val symbol: String,
  val displayName: String,
  val kind: MarketKind,
  val category: String = "crypto",
  val quoteAsset: String? = null,
  val referenceVenue: String,
  val markPrice: Double = 0.0,
  val changePercent24h: Double = 0.0,
  val totalVolume24h: Double = 0.0,
  val totalOpenInterest: Double = 0.0,
  val bestMaxLeverage: Int = 1,
  val priceDecimals: Int = 2,
  val sizeDecimals: Int = 2,
  val updatedAtMs: Long = 0L,
  val listings: List<VenueListing> = emptyList(),
  val favorite: Boolean = false,
) {
  fun listingFor(venueId: String): VenueListing? = listings.firstOrNull {
    it.venueId.equals(venueId, ignoreCase = true)
  }

  fun hasMultipleVenues(): Boolean = listings.size > 1

  fun venueIds(): List<String> = listings.map { it.venueId }

  /**
   * Projects this canonical market into a display-only [MarketQuote] so existing row formatters and
   * sorting helpers work cleanly without coupling to any single venue's order rules.
   */
  fun toDisplayQuote(): MarketQuote {
    val referenceListing = listingFor(referenceVenue) ?: listings.firstOrNull()
    return MarketQuote(
      market =
        Market(
          id = canonicalId,
          symbol = symbol,
          displayName = displayName,
          kind = kind,
          category = category,
          priceDecimals = priceDecimals,
          sizeDecimals = sizeDecimals,
          maxLeverage = bestMaxLeverage,
          isolatedOnly = referenceListing?.isolatedOnly ?: false,
          rules = DisplayOnlyOrderRules,
          quoteAsset = quoteAsset?.takeIf { !it.equals("USDC", ignoreCase = true) },
        ),
      markPrice = markPrice,
      changePercent24h = changePercent24h,
      volume24h = totalVolume24h,
      openInterest = totalOpenInterest,
      favorite = favorite,
      fundingRateBps = referenceListing?.fundingRateBps,
    )
  }
}

private object DisplayOnlyOrderRules : OrderRules {
  override val minimumSize: String? = null

  override fun check(order: OrderRequest, orderBook: OrderBook?): OrderCheck =
    OrderCheck.Valid(order)

  override fun checkExitPrices(takeProfit: String?, stopLoss: String?): String? = null
}

@Serializable
data class VenueFeedHealth(
  val venueId: String,
  val status: String = "healthy",
  val marketCount: Int = 0,
  val lastSuccessAtMs: Long? = null,
  val lastErrorAtMs: Long? = null,
  val lastError: String? = null,
  val consecutiveFailures: Int = 0,
) {
  val isHealthy: Boolean
    get() = status.equals("healthy", ignoreCase = true)
}

@Serializable
data class UnifiedMarketsSnapshotDto(
  val schemaVersion: Int = 1,
  val generatedAtMs: Long = 0L,
  val venueHealth: Map<String, VenueFeedHealth> = emptyMap(),
  val markets: List<CanonicalMarket> = emptyList(),
)

@Serializable
data class ListingTickDeltaDto(
  val venueId: String,
  val marketId: String,
  val markPrice: Double,
  val changePercent24h: Double = 0.0,
  val fundingRateBps: Double? = null,
  val openInterest: Double = 0.0,
  val updatedAtMs: Long = 0L,
)

@Serializable
data class MarketTickDeltaDto(
  val canonicalId: String,
  val referenceVenue: String,
  val markPrice: Double,
  val changePercent24h: Double = 0.0,
  val updatedAtMs: Long = 0L,
  val listings: List<ListingTickDeltaDto> = emptyList(),
)

data class UnifiedMarketCatalog(
  val markets: List<CanonicalMarket> = emptyList(),
  val venueHealth: Map<String, VenueFeedHealth> = emptyMap(),
  val updatedAtMs: Long = 0L,
  val stale: Boolean = true,
  val error: String? = null,
  val loading: Boolean = false,
) {
  fun marketByCanonicalId(canonicalId: String): CanonicalMarket? = markets.firstOrNull {
    it.canonicalId.equals(canonicalId.trim(), ignoreCase = true)
  }

  fun marketForVenueListing(venueId: String, marketId: String): CanonicalMarket? =
    markets.firstOrNull { market ->
      market.listings.any {
        it.venueId.equals(venueId, ignoreCase = true) &&
          it.marketId.equals(marketId, ignoreCase = true)
      }
    }
}

private val SCALED_PREFIX_REGEX = Regex("^(?:k|1000)([A-Za-z0-9]+)$")

/**
 * Mirrors `flare-edge-worker`'s canonical symbol normalization so client-side fallback merges
 * produce identical canonical IDs (`perp:BTC`, `perp:1000PEPE`, `spot:SOL/USDC`).
 */
fun canonicalSymbolFor(rawSymbol: String): String {
  val trimmed = rawSymbol.trim()
  if (trimmed.isEmpty()) return ""
  val match = SCALED_PREFIX_REGEX.matchEntire(trimmed)
  if (match != null && (trimmed.startsWith("k") || trimmed.startsWith("1000"))) {
    return "1000${match.groupValues[1].uppercase()}"
  }
  return trimmed.uppercase()
}

fun normalizeCanonicalCategory(rawCategory: String?, symbol: String): String {
  return when (rawCategory?.trim()?.lowercase()) {
    "commodity",
    "commodities",
    "metals",
    "fx" -> "commodity"
    "equity",
    "equities",
    "stocks",
    "stock" -> "equity"
    "crypto" -> "crypto"
    else ->
      when (symbol.uppercase()) {
        "GOLD",
        "XAU",
        "SILVER",
        "XAG",
        "OIL" -> "commodity"
        else -> "crypto"
      }
  }
}

fun canonicalIdFor(symbol: String, kind: MarketKind, quoteAsset: String? = null): String {
  val cleanSymbol = canonicalSymbolFor(symbol)
  if (kind == MarketKind.PERP) return "perp:$cleanSymbol"
  val quote = quoteAsset?.trim()?.uppercase()?.takeIf { it.isNotEmpty() && it != "USD" } ?: "USDC"
  return "spot:$cleanSymbol/$quote"
}

/**
 * Converts a local venue [MarketQuote] into a [VenueListing] for offline/degraded fallback merges.
 */
fun MarketQuote.toVenueListing(venueId: String, updatedAtMs: Long): VenueListing {
  val cleanSymbol = canonicalSymbolFor(market.symbol)
  val quote =
    if (market.kind == MarketKind.SPOT) {
      market.quoteAsset?.trim()?.uppercase()?.takeIf { it.isNotEmpty() && it != "USD" } ?: "USDC"
    } else {
      null
    }
  return VenueListing(
    venueId = venueId.lowercase(),
    marketId = market.id,
    displayName = market.displayName,
    symbol = cleanSymbol,
    kind = market.kind,
    category = normalizeCanonicalCategory(market.category, cleanSymbol),
    quoteAsset = quote,
    markPrice = markPrice,
    previousDayPrice =
      if (markPrice > 0.0 && changePercent24h != -100.0) {
        markPrice / (1.0 + changePercent24h / 100.0)
      } else {
        markPrice
      },
    changePercent24h = changePercent24h,
    volume24h = volume24h,
    openInterest = openInterest,
    fundingRateBps = fundingRateBps,
    maxLeverage = market.maxLeverage,
    isolatedOnly = market.isolatedOnly,
    priceDecimals = market.priceDecimals,
    sizeDecimals = market.sizeDecimals,
    updatedAtMs = updatedAtMs,
  )
}

/**
 * Merges a flat list of [VenueListing]s into deduplicated [CanonicalMarket]s using the same
 * deterministic reference-price policy as `flare-edge-worker`.
 */
fun mergeListingsIntoCanonicalMarkets(
  rawListings: List<VenueListing>,
  favorites: Set<String> = emptySet(),
): List<CanonicalMarket> {
  val grouped = LinkedHashMap<String, MutableList<VenueListing>>()
  for (listing in rawListings) {
    val sym = canonicalSymbolFor(listing.symbol)
    if (sym.isEmpty()) continue
    val normalized =
      listing.copy(
        venueId = listing.venueId.lowercase(),
        symbol = sym,
        category = normalizeCanonicalCategory(listing.category, sym),
        quoteAsset =
          if (listing.kind == MarketKind.SPOT) {
            listing.quoteAsset?.trim()?.uppercase()?.takeIf { it.isNotEmpty() && it != "USD" }
              ?: "USDC"
          } else {
            null
          },
      )
    val id = canonicalIdFor(normalized.symbol, normalized.kind, normalized.quoteAsset)
    val bucket = grouped.getOrPut(id) { mutableListOf() }
    val existingIdx = bucket.indexOfFirst { it.venueId == normalized.venueId }
    if (existingIdx >= 0) {
      val prior = bucket[existingIdx]
      if (normalized.volume24h > prior.volume24h || prior.markPrice <= 0.0) {
        bucket[existingIdx] = normalized
      }
    } else {
      bucket += normalized
    }
  }

  return grouped
    .map { (canonicalId, bucket) ->
      val first = bucket.first()
      val category =
        bucket.firstOrNull { it.category == "commodity" || it.category == "equity" }?.category
          ?: first.category
      val reference = selectReferenceListing(bucket, category, first.kind)
      val orderedListings =
        bucket.sortedWith(
          compareByDescending<VenueListing> { it.venueId == reference.venueId }
            .thenByDescending { it.volume24h }
            .thenBy { it.venueId },
        )
      val displayName =
        if (first.kind == MarketKind.PERP) {
          "${first.symbol}/USD"
        } else {
          "${first.symbol}/${first.quoteAsset ?: "USDC"}"
        }
      CanonicalMarket(
        canonicalId = canonicalId,
        symbol = first.symbol,
        displayName = displayName,
        kind = first.kind,
        category = category,
        quoteAsset = first.quoteAsset,
        referenceVenue = reference.venueId,
        markPrice = reference.markPrice,
        changePercent24h = reference.changePercent24h,
        totalVolume24h = orderedListings.sumOf { max(0.0, it.volume24h) },
        totalOpenInterest = orderedListings.sumOf { max(0.0, it.openInterest) },
        bestMaxLeverage = orderedListings.maxOf { max(1, it.maxLeverage) },
        priceDecimals = reference.priceDecimals,
        sizeDecimals = reference.sizeDecimals,
        updatedAtMs = orderedListings.maxOf { it.updatedAtMs },
        listings = orderedListings,
        favorite = canonicalId in favorites,
      )
    }
    .sortedWith(
      compareByDescending<CanonicalMarket> { it.totalVolume24h }
        .thenByDescending { it.totalOpenInterest }
        .thenBy { it.canonicalId },
    )
}

private fun selectReferenceListing(
  listings: List<VenueListing>,
  category: String,
  kind: MarketKind,
): VenueListing {
  val priced = listings.filter { it.markPrice > 0.0 }
  val candidates = if (priced.isNotEmpty()) priced else listings
  return candidates
    .sortedWith { a, b ->
      val liqA = max(0.0, a.volume24h) + max(0.0, a.openInterest) * 0.25
      val liqB = max(0.0, b.volume24h) + max(0.0, b.openInterest) * 0.25
      val maxLiq = max(liqA, liqB)
      if (maxLiq > 0.0 && abs(liqA - liqB) / maxLiq > 0.2) {
        liqB.compareTo(liqA)
      } else {
        val rankDiff =
          venuePriorityRank(category, kind, a.venueId) -
            venuePriorityRank(category, kind, b.venueId)
        if (rankDiff != 0) rankDiff else liqB.compareTo(liqA)
      }
    }
    .first()
}

private fun venuePriorityRank(category: String, kind: MarketKind, venueId: String): Int {
  if (kind == MarketKind.SPOT) {
    return when (venueId.lowercase()) {
      "jupiter" -> 0
      "hyperliquid" -> 1
      "decibel" -> 2
      "phoenix" -> 3
      else -> 4
    }
  }
  if (category == "commodity" || category == "equity") {
    return when (venueId.lowercase()) {
      "decibel" -> 0
      "jupiter" -> 1
      "phoenix" -> 2
      "hyperliquid" -> 3
      else -> 4
    }
  }
  return when (venueId.lowercase()) {
    "hyperliquid" -> 0
    "decibel" -> 1
    "phoenix" -> 2
    "jupiter" -> 3
    else -> 4
  }
}
