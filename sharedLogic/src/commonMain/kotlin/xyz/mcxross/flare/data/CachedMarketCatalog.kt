package xyz.mcxross.flare.data

import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.MarketCacheDao
import xyz.mcxross.flare.store.MarketEntity
import xyz.mcxross.flare.venue.model.Market
import xyz.mcxross.flare.venue.model.MarketKind

/**
 * Coordinates venue market snapshots across Room cache persistence, watchlist preference seeding,
 * favorite toggling, reconnect backfill throttling, and live stream updates.
 */
class CachedMarketCatalog<T>(
  private val preferences: AppPreferences,
  private val cache: MarketCacheDao,
  private val defaultPerpWatchlist: Set<String>,
  private val isDefaultSpotFavorite: (Market) -> Boolean,
  private val encodeRow: (T, updatedAtMs: Long) -> MarketEntity,
  private val decodeRow: (MarketEntity) -> T?,
  private val toQuote: (T) -> MarketQuote,
  private val onSnapshot: (List<T>) -> Unit = {},
  private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
  private val favorites = mutableSetOf<String>()
  private val mutableCatalog = MutableStateFlow(MarketCatalog())
  private val refreshMutex = Mutex()
  /** When the last live snapshot landed; guarded by [refreshMutex]. */
  private var lastSnapshotAtMs = 0L

  val catalog: StateFlow<MarketCatalog> = mutableCatalog.asStateFlow()

  suspend fun refresh(fetchLive: suspend () -> List<T>) = refreshMutex.withLock {
    mutableCatalog.update { it.copy(loading = it.quotes.isEmpty(), error = null) }
    favorites.clear()
    favorites += preferences.favoriteMarkets.first()
    // At launch the last known prices show at once, marked stale, while the live snapshot loads.
    if (mutableCatalog.value.quotes.isEmpty()) loadCached()
    runSuspendCatching { fetchLive() }
      .onSuccess { items ->
        val updatedAtMs = nowMs()
        lastSnapshotAtMs = updatedAtMs
        val rows = withContext(Dispatchers.Default) { items.map { encodeRow(it, updatedAtMs) } }
        cache.replaceMarkets(rows)
        publish(items, stale = false, updatedAtMs = updatedAtMs)
      }
      .onFailure { error ->
        loadCached()
        mutableCatalog.update {
          it.copy(
            loading = false,
            stale = true,
            error =
              if (it.quotes.isEmpty()) error.message ?: "Market data is unavailable" else null,
          )
        }
      }
    Unit
  }

  /**
   * A (re)connected stream backfills what it missed. At launch the stream connects while the first
   * snapshot is still loading, so it waits for that one and skips a second fetch if it just landed.
   */
  suspend fun backfill(fetchLive: suspend () -> List<T>) {
    refreshMutex.withLock {}
    if (nowMs() - lastSnapshotAtMs < BACKFILL_FRESH_MS) return
    refresh(fetchLive)
  }

  suspend fun toggleFavorite(marketAddress: String) = refreshMutex.withLock {
    if (!favorites.add(marketAddress)) favorites.remove(marketAddress)
    preferences.setFavoriteMarkets(favorites.toSet())
    mutableCatalog.update { state ->
      state.copy(
        quotes =
          state.quotes
            .map { quote ->
              if (quote.market.id == marketAddress) {
                quote.copy(favorite = marketAddress in favorites)
              } else {
                quote
              }
            }
            .sortedWith(QuoteOrder),
      )
    }
  }

  fun updateQuotes(updatedAtMs: Long, transform: (MarketQuote) -> MarketQuote) {
    mutableCatalog.update { current ->
      var changed = false
      val updated =
        current.quotes.map { quote ->
          val next = transform(quote)
          if (next != quote) {
            changed = true
            next
          } else {
            quote
          }
        }
      if (!changed && !current.stale && current.error == null) current
      else current.copy(quotes = updated, stale = false, error = null, updatedAtMs = updatedAtMs)
    }
  }

  fun markStale(error: String) {
    mutableCatalog.update { it.copy(stale = true, error = error) }
  }

  fun markDisconnected(reason: String?) = markStale(reason ?: "Live market stream disconnected")

  private suspend fun loadCached() {
    val rows = cache.markets()
    val items = withContext(Dispatchers.Default) { rows.mapNotNull(decodeRow) }
    if (items.isNotEmpty()) {
      publish(items, stale = true, updatedAtMs = rows.maxOfOrNull(MarketEntity::updatedAtMs))
    }
  }

  private suspend fun publish(items: List<T>, stale: Boolean, updatedAtMs: Long?) {
    onSnapshot(items)
    val quotes = items.map(toQuote)
    seedDefaultWatchlist(quotes.map(MarketQuote::market))
    mutableCatalog.value =
      MarketCatalog(
        loading = false,
        quotes =
          quotes.map { it.copy(favorite = it.market.id in favorites) }.sortedWith(QuoteOrder),
        stale = stale,
        updatedAtMs = updatedAtMs,
      )
  }

  private suspend fun seedDefaultWatchlist(markets: List<Market>) {
    var changed = false
    val perps = markets.filter { it.kind == MarketKind.PERP }
    val spots = markets.filter { it.kind == MarketKind.SPOT }

    if (perps.isNotEmpty() && perps.none { it.id in favorites }) {
      val seeded = perps.filter { it.symbol in defaultPerpWatchlist }.map { it.id }
      if (seeded.isNotEmpty()) {
        favorites += seeded
        changed = true
      }
    }

    val spotSeeded = preferences.values.first().spotWatchlistSeeded
    if (!spotSeeded && spots.isNotEmpty()) {
      val seeded = spots.filter(isDefaultSpotFavorite).map { it.id }
      if (seeded.isNotEmpty()) {
        favorites += seeded
        changed = true
      }
      preferences.setSpotWatchlistSeeded(true)
    }

    if (changed) preferences.setFavoriteMarkets(favorites.toSet())
  }

  private companion object {
    /** A stream that connects within this long of a live snapshot has nothing to backfill. */
    const val BACKFILL_FRESH_MS = 15_000L
    val QuoteOrder = compareByDescending<MarketQuote> { it.favorite }.thenBy { it.market.symbol }
  }
}
