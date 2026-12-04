package xyz.mcxross.flare.venue.phoenix

import kotlin.time.Clock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mcxross.flare.phoenix.PhoenixClient
import xyz.mcxross.flare.phoenix.model.ExchangeMarketSnapshot
import xyz.mcxross.flare.phoenix.model.ExchangeSnapshotView
import xyz.mcxross.flare.phoenix.tx.PhoenixResolvedExchangeAccounts

/**
 * In-memory cache of Phoenix's `/v1/exchange/snapshot` providing resolved exchange accounts and
 * per-market metadata (`assetId`, `marketPubkey`, `splinePubkey`, `tickSize`, `baseLotsDecimals`).
 */
internal class PhoenixExchangeStore(
  private val client: PhoenixClient,
  private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
  private val mutex = Mutex()
  private var snapshot: ExchangeSnapshotView? = null
  private var resolvedAccounts: PhoenixResolvedExchangeAccounts? = null
  private var marketsBySymbol: Map<String, ExchangeMarketSnapshot> = emptyMap()
  private var fetchedAtMs: Long = 0L

  suspend fun snapshot(forceRefresh: Boolean = false): ExchangeSnapshotView = mutex.withLock {
    val cached = snapshot
    if (!forceRefresh && cached != null && nowMs() - fetchedAtMs < SNAPSHOT_TTL_MS) {
      return@withLock cached
    }
    val fresh = client.api.getExchangeSnapshot()
    updateLocked(fresh)
    fresh
  }

  suspend fun resolvedExchange(forceRefresh: Boolean = false): PhoenixResolvedExchangeAccounts {
    snapshot(forceRefresh)
    return mutex.withLock {
      resolvedAccounts
        ?: PhoenixResolvedExchangeAccounts.fromSnapshot(requireNotNull(snapshot).exchange).also {
          resolvedAccounts = it
        }
    }
  }

  suspend fun updateFromSnapshot(view: ExchangeSnapshotView) = mutex.withLock {
    updateLocked(view)
  }

  fun cachedMarket(symbolOrId: String): ExchangeMarketSnapshot? {
    val key = normalizeKey(symbolOrId)
    return marketsBySymbol[key] ?: marketsBySymbol["$key-perp"]
  }

  suspend fun requireMarket(symbolOrId: String): ExchangeMarketSnapshot {
    cachedMarket(symbolOrId)?.let {
      return it
    }
    snapshot(forceRefresh = true)
    return cachedMarket(symbolOrId)
      ?: throw IllegalArgumentException("Phoenix market '$symbolOrId' not found")
  }

  private suspend fun updateLocked(view: ExchangeSnapshotView) {
    snapshot = view
    resolvedAccounts = PhoenixResolvedExchangeAccounts.fromSnapshot(view.exchange)
    marketsBySymbol = buildMap {
      for (m in view.markets) {
        put(normalizeKey(m.symbol), m)
        val base = m.symbol.substringBefore('-').lowercase()
        if (base.isNotEmpty() && !containsKey(base)) put(base, m)
      }
    }
    fetchedAtMs = nowMs()
  }

  private fun normalizeKey(raw: String): String = raw.trim().lowercase()

  private companion object {
    const val SNAPSHOT_TTL_MS = 5 * 60_000L
  }
}
