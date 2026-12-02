package xyz.mcxross.flare.feature.portfolio

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.AccountSnapshot
import xyz.mcxross.flare.data.UnifiedMarketCatalog
import xyz.mcxross.flare.di.FlareAppHost
import xyz.mcxross.flare.di.VenueSetupStatus
import xyz.mcxross.flare.di.VenueSummary
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.model.Position
import xyz.mcxross.flare.venue.model.SpotBalance
import xyz.mcxross.flare.venue.model.totalValue

data class VenuePortfolioCard(
  val descriptor: VenueDescriptor,
  val setupStatus: VenueSetupStatus,
  val hasWallet: Boolean,
  val ownerAddress: String?,
  val selectedSubaccount: String?,
  val equityUsd: Double?,
  val availableToTradeUsd: Double?,
  val openPositionCount: Int,
  val actionHint: String?,
) {
  val venueId: String
    get() = descriptor.id

  val displayName: String
    get() = descriptor.displayName
}

data class MultiVenuePositionItem(
  val venueId: String,
  val venueDisplayName: String,
  val canonicalId: String?,
  val symbol: String,
  val position: Position,
  val markPrice: Double,
  val unrealizedPnlUsd: Double,
) {
  val stableKey: String
    get() = "$venueId:${position.marketId}"
}

data class MultiVenueSpotItem(
  val venueId: String,
  val venueDisplayName: String,
  val balance: SpotBalance,
) {
  val stableKey: String
    get() = "$venueId:${balance.assetId}"
}

data class UnifiedPortfolioUiState(
  val loading: Boolean = true,
  val anyConfiguredVenue: Boolean = false,
  val totalEquityUsd: Double? = null,
  val totalUnrealizedPnlUsd: Double = 0.0,
  val totalAvailableToTradeUsd: Double = 0.0,
  val venueCards: List<VenuePortfolioCard> = emptyList(),
  val positions: List<MultiVenuePositionItem> = emptyList(),
  val spotBalances: List<MultiVenueSpotItem> = emptyList(),
)

/**
 * Multi-venue portfolio aggregator combining equity, per-venue status cards (preserving Decibel
 * smart-account top-up & Hyperliquid deposit-gate cues), open positions, and spot balances across
 * all configured venues without eagerly initializing unconfigured venues.
 */
class UnifiedPortfolioViewModel(
  private val host: FlareAppHost,
) : ViewModel() {
  private val refreshing = MutableStateFlow(false)

  val uiState: StateFlow<UnifiedPortfolioUiState> =
    combine(
        host.observeVenueSummaries(),
        host.observeVenueAccountSnapshots(),
        host.unifiedMarketsRepository.catalog,
        refreshing,
      ) { summaries, snapshots, catalog, isRefreshing ->
        buildState(summaries, snapshots, catalog, isRefreshing)
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = UnifiedPortfolioUiState(),
      )

  init {
    refresh()
  }

  fun refresh() {
    viewModelScope.launch {
      refreshing.value = true
      try {
        host.warmConfiguredVenues()
        coroutineScope {
          host.registry
            .cachedContainers()
            .map { container ->
              async {
                val repo = container.koinApplication.koin.getOrNull<AccountRepository>()
                runSuspendCatching { repo?.refresh() }
              }
            }
            .awaitAll()
        }
      } finally {
        refreshing.value = false
      }
    }
  }

  private fun buildState(
    summaries: List<VenueSummary>,
    snapshots: Map<String, AccountSnapshot>,
    catalog: UnifiedMarketCatalog,
    isRefreshing: Boolean,
  ): UnifiedPortfolioUiState {
    val anyConfigured = summaries.any { it.hasWallet }
    val cards =
      summaries.map { summary ->
        val snap = snapshots[summary.venueId]
        val overview = snap?.overview
        val equity = overview?.totalValue() ?: summary.accountValueUsd
        val available = overview?.availableToTrade
        val actionHint =
          when {
            !summary.hasWallet -> "Set up wallet"
            summary.setupStatus == VenueSetupStatus.AWAITING_FUNDS ->
              if (summary.venueId == "hyperliquid") "Deposit USDC to enable trading" else "Fund account"
            summary.setupStatus == VenueSetupStatus.NEEDS_SETUP -> "Finish setup"
            summary.descriptor.capabilities.inAppDeposit && (equity ?: 0.0) <= 0.0 ->
              "Top up trading account"
            else -> null
          }
        VenuePortfolioCard(
          descriptor = summary.descriptor,
          setupStatus = summary.setupStatus,
          hasWallet = summary.hasWallet,
          ownerAddress = summary.ownerAddress,
          selectedSubaccount = summary.selectedSubaccount,
          equityUsd = equity,
          availableToTradeUsd = available,
          openPositionCount = snap?.positions?.size ?: 0,
          actionHint = actionHint,
        )
      }

    val loadedEquities = cards.mapNotNull { it.equityUsd }
    val totalEquity = if (loadedEquities.isEmpty()) null else loadedEquities.sum()
    val totalAvailable =
      snapshots.values.sumOf { snap -> (snap.overview?.availableToTrade ?: 0.0).coerceAtLeast(0.0) }

    val allPositions = mutableListOf<MultiVenuePositionItem>()
    val allSpots = mutableListOf<MultiVenueSpotItem>()
    var totalPnl = 0.0

    for (summary in summaries) {
      val snap = snapshots[summary.venueId] ?: continue
      for (position in snap.positions) {
        val canonical = catalog.marketForVenueListing(summary.venueId, position.marketId)
        val listing = canonical?.listingFor(summary.venueId)
        val mark = listing?.markPrice ?: canonical?.markPrice ?: position.entryPrice
        val signedSize = position.size.toDoubleOrNull() ?: 0.0
        val pnl = (mark - position.entryPrice) * signedSize + position.unrealizedFunding
        totalPnl += pnl
        val fallbackSymbol =
          position.marketId
            .substringBefore('/')
            .substringBefore('-')
            .takeIf { it.length <= 12 }
            ?: position.marketId.take(8)
        allPositions +=
          MultiVenuePositionItem(
            venueId = summary.venueId,
            venueDisplayName = summary.descriptor.displayName,
            canonicalId = canonical?.canonicalId,
            symbol = canonical?.symbol ?: fallbackSymbol,
            position = position,
            markPrice = mark,
            unrealizedPnlUsd = pnl,
          )
      }
      val spotAssets = snap.overview?.balances?.spot?.assets.orEmpty()
      for (asset in spotAssets) {
        if (asset.amount > 0.0 || asset.valueUsd > 0.01) {
          allSpots +=
            MultiVenueSpotItem(
              venueId = summary.venueId,
              venueDisplayName = summary.descriptor.displayName,
              balance = asset,
            )
        }
      }
    }

    val sortedPositions =
      allPositions.sortedByDescending { item ->
        kotlin.math.abs((item.position.size.toDoubleOrNull() ?: 0.0) * item.markPrice)
      }
    val sortedSpots = allSpots.sortedByDescending { it.balance.valueUsd }

    val anyLoading = isRefreshing || snapshots.values.any { it.loading }
    return UnifiedPortfolioUiState(
      loading = anyLoading && totalEquity == null && anyConfigured,
      anyConfiguredVenue = anyConfigured,
      totalEquityUsd = totalEquity,
      totalUnrealizedPnlUsd = totalPnl,
      totalAvailableToTradeUsd = totalAvailable,
      venueCards = cards,
      positions = sortedPositions,
      spotBalances = sortedSpots,
    )
  }
}
