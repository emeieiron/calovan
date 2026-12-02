package xyz.mcxross.flare.feature.trade

import xyz.mcxross.flare.data.AccountSnapshot
import xyz.mcxross.flare.data.CanonicalMarket
import xyz.mcxross.flare.data.VenueListing
import xyz.mcxross.flare.di.VenueSetupStatus
import xyz.mcxross.flare.di.VenueSummary
import xyz.mcxross.flare.venue.VenueDescriptor

/** Concrete `(venueId, marketId)` target resolved when entering Trade from a canonical asset. */
data class ResolvedTradeTarget(
  val canonicalId: String,
  val symbol: String,
  val venueId: String,
  val marketId: String,
  val listings: List<VenueListing>,
) {
  val hasMultipleVenues: Boolean
    get() = listings.size > 1
}

/** One selectable venue row shown inside the Trade-screen venue picker sheet. */
data class TradeVenueOption(
  val listing: VenueListing,
  val venueDisplayName: String,
  val chainName: String,
  val setupStatus: VenueSetupStatus,
  val availableToTradeUsd: Double?,
  val hasOpenPosition: Boolean,
  val isSelected: Boolean,
  val isReference: Boolean,
) {
  val venueId: String
    get() = listing.venueId

  val marketId: String
    get() = listing.marketId
}

/**
 * Deterministic smart venue selector when opening a canonical market on the Trade screen:
 * 1. Venue where the user already holds an open position in that asset.
 * 2. Sole enabled venue if the asset is listed on only one venue.
 * 3. User's Settings `defaultVenueId` if listed and ready to trade.
 * 4. Enabled ready venue with the highest available trading collateral.
 * 5. User's Settings `defaultVenueId` (if listed) → canonical `referenceVenue` → first listing.
 */
object TradeVenueResolver {
  fun resolveInitialTarget(
    market: CanonicalMarket,
    defaultVenueId: String,
    enabledVenueIds: Set<String>,
    summaries: List<VenueSummary>,
    snapshots: Map<String, AccountSnapshot>,
  ): ResolvedTradeTarget {
    val enabled =
      market.listings.filter { it.venueId.lowercase() in enabledVenueIds }.ifEmpty { market.listings }
    require(enabled.isNotEmpty()) { "Canonical market ${market.canonicalId} has no listings" }

    val summaryByVenue = summaries.associateBy { it.venueId.lowercase() }

    // 1. Existing open position always wins so the user never misses their active trade.
    val withPosition =
      enabled.firstOrNull { listing ->
        val snap = snapshots[listing.venueId.lowercase()]
        snap?.positions?.any { pos -> pos.marketId.equals(listing.marketId, ignoreCase = true) } ==
          true
      }
    if (withPosition != null) {
      return toTarget(market, withPosition, enabled)
    }

    // 2. Single-venue asset routes directly with zero ambiguity.
    if (enabled.size == 1) {
      return toTarget(market, enabled.first(), enabled)
    }

    val cleanDefault = defaultVenueId.trim().lowercase()
    val defaultListing = enabled.firstOrNull { it.venueId.equals(cleanDefault, ignoreCase = true) }

    // 3. User's preferred default venue from Settings if it is ready to trade.
    if (defaultListing != null && summaryByVenue[cleanDefault]?.setupStatus == VenueSetupStatus.READY) {
      return toTarget(market, defaultListing, enabled)
    }

    // 4. Highest available trading balance among ready venues listing this asset.
    val readyWithFunds =
      enabled
        .filter { summaryByVenue[it.venueId.lowercase()]?.setupStatus == VenueSetupStatus.READY }
        .maxByOrNull { listing ->
          val key = listing.venueId.lowercase()
          snapshots[key]?.overview?.availableToTrade
            ?: summaryByVenue[key]?.accountValueUsd
            ?: -1.0
        }
    if (readyWithFunds != null) {
      val key = readyWithFunds.venueId.lowercase()
      val balance =
        snapshots[key]?.overview?.availableToTrade ?: summaryByVenue[key]?.accountValueUsd ?: 0.0
      if (balance > 0.0) {
        return toTarget(market, readyWithFunds, enabled)
      }
    }

    // 5. Fallback: user's Settings default (if listed) -> canonical referenceVenue -> first listing.
    val chosen =
      defaultListing
        ?: enabled.firstOrNull { it.venueId.equals(market.referenceVenue, ignoreCase = true) }
        ?: enabled.first()
    return toTarget(market, chosen, enabled)
  }

  fun buildOptions(
    market: CanonicalMarket,
    selectedVenueId: String,
    venues: List<VenueDescriptor>,
    summaries: List<VenueSummary>,
    snapshots: Map<String, AccountSnapshot>,
  ): List<TradeVenueOption> {
    val descriptorByVenue = venues.associateBy { it.id.lowercase() }
    val summaryByVenue = summaries.associateBy { it.venueId.lowercase() }
    val cleanSelected = selectedVenueId.trim().lowercase()

    return market.listings
      .map { listing ->
        val key = listing.venueId.lowercase()
        val descriptor = descriptorByVenue[key]
        val summary = summaryByVenue[key]
        val snap = snapshots[key]
        val hasPosition =
          snap?.positions?.any { it.marketId.equals(listing.marketId, ignoreCase = true) } == true

        TradeVenueOption(
          listing = listing,
          venueDisplayName =
            descriptor?.displayName
              ?: key.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() },
          chainName = descriptor?.chainSubtitle ?: "",
          setupStatus = summary?.setupStatus ?: VenueSetupStatus.NOT_CONFIGURED,
          availableToTradeUsd = snap?.overview?.availableToTrade ?: summary?.accountValueUsd,
          hasOpenPosition = hasPosition,
          isSelected = key == cleanSelected,
          isReference = key.equals(market.referenceVenue, ignoreCase = true),
        )
      }
      .sortedWith(
        compareByDescending<TradeVenueOption> { it.isSelected }
          .thenByDescending { it.hasOpenPosition }
          .thenByDescending { it.setupStatus == VenueSetupStatus.READY }
          .thenByDescending { it.listing.volume24h },
      )
  }

  private fun toTarget(
    market: CanonicalMarket,
    listing: VenueListing,
    enabled: List<VenueListing>,
  ): ResolvedTradeTarget =
    ResolvedTradeTarget(
      canonicalId = market.canonicalId,
      symbol = market.symbol,
      venueId = listing.venueId.lowercase(),
      marketId = listing.marketId,
      listings = enabled,
    )
}
