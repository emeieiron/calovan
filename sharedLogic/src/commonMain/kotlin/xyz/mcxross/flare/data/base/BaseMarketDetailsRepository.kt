package xyz.mcxross.flare.data.base

import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.MarketDetails
import xyz.mcxross.flare.data.MarketDetailsRepository
import xyz.mcxross.flare.venue.model.MarketTrade
import xyz.mcxross.flare.venue.model.OrderBook

data class MarketDetailsSnapshot(
  val orderBook: OrderBook?,
  val recentTrades: List<MarketTrade> = emptyList(),
)

/**
 * Venue-neutral state management, refresh locking, and stale/error transitions shared across
 * [MarketDetailsRepository] implementations.
 */
abstract class BaseMarketDetailsRepository : MarketDetailsRepository {
  protected val mutableDetails = MutableStateFlow(MarketDetails())
  protected val refreshMutex = Mutex()
  protected var lastSnapshotAtMs = 0L
  override val details: StateFlow<MarketDetails> = mutableDetails.asStateFlow()

  protected open val defaultRefreshError: String = "Order book is unavailable"
  protected open val keepPopulatedSilentOnRefresh: Boolean = false

  protected abstract suspend fun fetchSnapshot(market: String): MarketDetailsSnapshot

  override suspend fun refresh(market: String) = refreshMutex.withLock {
    mutableDetails.update { current ->
      if (current.market == market) {
        current.copy(
          loading = if (keepPopulatedSilentOnRefresh) current.orderBook == null else true,
          error = null,
        )
      } else {
        MarketDetails(market = market, loading = true)
      }
    }
    runSuspendCatching { fetchSnapshot(market) }
      .onSuccess { snapshot ->
        lastSnapshotAtMs = Clock.System.now().toEpochMilliseconds()
        mutableDetails.value =
          MarketDetails(
            market = market,
            orderBook = snapshot.orderBook,
            recentTrades = snapshot.recentTrades,
            stale = false,
          )
      }
      .onFailure { error ->
        updateFor(market) {
          it.copy(
            loading = false,
            stale = true,
            error = error.message ?: defaultRefreshError,
          )
        }
      }
    Unit
  }

  protected fun updateFor(market: String, transform: (MarketDetails) -> MarketDetails) {
    mutableDetails.update { if (it.market == market) transform(it) else it }
  }

  protected fun markRejected(market: String, reason: String?) {
    updateFor(market) { it.copy(stale = true, error = reason) }
  }

  protected fun markDisconnected(market: String, reason: String?) {
    updateFor(market) { it.copy(stale = true, error = reason ?: "Market stream disconnected") }
  }

  protected suspend fun refreshIfStaleSince(market: String, minAgeMs: Long) {
    refreshMutex.withLock {}
    if (
      mutableDetails.value.market != market ||
        Clock.System.now().toEpochMilliseconds() - lastSnapshotAtMs >= minAgeMs
    ) {
      refresh(market)
    }
  }
}
