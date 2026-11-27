package xyz.mcxross.flare.venue.decibel

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.AccountHistoryKind
import xyz.mcxross.flare.data.AccountHistorySnapshot
import xyz.mcxross.flare.data.AccountSnapshot
import xyz.mcxross.flare.decibel.DecibelClient
import xyz.mcxross.flare.decibel.model.FundMovement as DecibelFundMovement
import xyz.mcxross.flare.decibel.model.FundingPayment as DecibelFundingPayment
import xyz.mcxross.flare.decibel.model.MarketTrade as DecibelMarketTrade
import xyz.mcxross.flare.decibel.model.Order
import xyz.mcxross.flare.decibel.model.Page
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.venue.model.Fill

internal class DecibelAccountHistory(
  private val client: DecibelClient,
  private val sessions: AptosSessionRepository,
  private val preferences: AppPreferences,
  private val readSession: DecibelReadSession,
) {
  private val mutableHistory = MutableStateFlow(AccountHistorySnapshot())
  private val historyMutex = Mutex()
  private val historyRefresh =
    RefreshCoordinator<Pair<String, Set<AccountHistoryKind>>>(historyMutex)

  val history: StateFlow<AccountHistorySnapshot> = mutableHistory.asStateFlow()

  fun reset(account: String? = null) {
    mutableHistory.value = AccountHistorySnapshot(account = account)
  }

  fun markError(account: String, message: String) {
    mutableHistory.update {
      it.copy(account = account, loading = false, stale = true, error = message)
    }
  }

  fun markStale(account: String) {
    mutableHistory.update { if (it.account == account) it.copy(stale = true) else it }
  }

  fun afterStreamFailure(reason: String) {
    mutableHistory.update { it.afterStreamFailure(reason) }
  }

  fun recordStreamTrades(trades: List<DecibelMarketTrade>) {
    mutableHistory.update { current ->
      current.copy(
        trades =
          (trades.map { it.toFill() } + current.trades)
            .distinctBy(Fill::id)
            .sortedByDescending(Fill::timeMs)
            .take(maxOf(HISTORY_PAGE_SIZE, current.trades.size)),
      )
    }
  }

  suspend fun refreshHistory() {
    refreshHistory(AccountHistoryKind.entries.toSet(), shareInFlight = false)
  }

  suspend fun refreshHistory(
    kinds: Set<AccountHistoryKind>,
    maxAgeMs: Long = 0L,
    shareInFlight: Boolean = true,
  ) {
    val account = preferences.values.first().selectedSubaccount
    if (account == null) {
      mutableHistory.value = AccountHistorySnapshot(error = "No trading account is selected")
      return
    }
    historyRefresh.run(account to kinds, maxAgeMs, shareInFlight) {
      val fullRefresh = kinds.size == AccountHistoryKind.entries.size
      if (fullRefresh)
        mutableHistory.update {
          val current = if (it.account == account) it else AccountHistorySnapshot(account = account)
          current.copy(loading = current.stale, error = null)
        }
      val result = runSuspendCatching {
        val activeSession = readSession.ensureReadSession(account)
        sessions
          .bind(
            activeSession,
            flow {
              emit(
                coroutineScope {
                  kinds
                    .map { kind ->
                      async {
                        when (kind) {
                          AccountHistoryKind.ORDERS ->
                            HistoryResult.Orders(
                              client.accounts.orderHistory(account, HISTORY_PAGE_SIZE, 0),
                            )
                          AccountHistoryKind.TRADES ->
                            HistoryResult.Trades(
                              client.accounts.tradeHistory(account, HISTORY_PAGE_SIZE, 0),
                            )
                          AccountHistoryKind.FUNDING ->
                            HistoryResult.Funding(
                              client.accounts.fundingHistory(account, HISTORY_PAGE_SIZE, 0),
                            )
                          AccountHistoryKind.TRANSFERS ->
                            HistoryResult.Transfers(
                              client.accounts.fundHistory(account, HISTORY_PAGE_SIZE, 0),
                            )
                        }
                      }
                    }
                    .map { it.await() }
                },
              )
            },
          )
          .first()
      }
      result
        .onSuccess { pages ->
          if (preferences.values.first().selectedSubaccount != account) return@onSuccess
          mutableHistory.update { current ->
            pages
              .fold(
                if (current.account == account) current
                else AccountHistorySnapshot(account = account),
              ) { state, page ->
                when (page) {
                  is HistoryResult.Orders -> {
                    val window =
                      refreshedHistoryWindow(
                        state.orders,
                        page.page.items.map { it.toOrderHistoryEntry() },
                        state.ordersHasMore,
                        page.page.hasMore(0),
                      ) {
                        it.order.orderId to it.order.marketId
                      }
                    state.copy(orders = window.items, ordersHasMore = window.hasMore)
                  }
                  is HistoryResult.Trades -> {
                    val window =
                      refreshedHistoryWindow(
                        state.trades,
                        page.page.items.map { it.toFill() },
                        state.tradesHasMore,
                        page.page.hasMore(0),
                        key = Fill::id,
                      )
                    state.copy(trades = window.items, tradesHasMore = window.hasMore)
                  }
                  is HistoryResult.Funding -> {
                    val window =
                      refreshedHistoryWindow(
                        state.funding,
                        page.page.items.map { it.toFundingPayment() },
                        state.fundingHasMore,
                        page.page.hasMore(0),
                      ) {
                        it.marketId to it.timeMs
                      }
                    state.copy(funding = window.items, fundingHasMore = window.hasMore)
                  }
                  is HistoryResult.Transfers -> {
                    val window =
                      refreshedHistoryWindow(
                        state.transfers,
                        page.page.items.map { it.toFundMovement() },
                        state.transfersHasMore,
                        page.page.hasMore(0),
                      ) {
                        listOf(it.reference, it.kind, it.timeMs, it.amount)
                      }
                    state.copy(transfers = window.items, transfersHasMore = window.hasMore)
                  }
                }
              }
              .copy(
                loading = false,
                stale = if (fullRefresh) false else current.stale,
                error = if (fullRefresh) null else current.error,
              )
          }
        }
        .onFailure { error ->
          if (preferences.values.first().selectedSubaccount == account)
            mutableHistory.update {
              it.copy(
                loading = false,
                stale = true,
                error = error.message ?: "Account history is unavailable",
              )
            }
        }
      result.isSuccess
    }
  }

  suspend fun loadMoreHistory(kind: AccountHistoryKind) = historyMutex.withLock {
    val current = mutableHistory.value
    val account = current.account ?: return@withLock
    val shouldLoad =
      when (kind) {
        AccountHistoryKind.ORDERS -> current.ordersHasMore
        AccountHistoryKind.TRADES -> current.tradesHasMore
        AccountHistoryKind.FUNDING -> current.fundingHasMore
        AccountHistoryKind.TRANSFERS -> current.transfersHasMore
      }
    if (!shouldLoad || current.loading || current.loadingMore) return@withLock
    mutableHistory.update { it.copy(loadingMore = true, error = null) }
    runSuspendCatching {
      when (kind) {
        AccountHistoryKind.ORDERS ->
          HistoryResult.Orders(
            client.accounts.orderHistory(account, HISTORY_PAGE_SIZE, current.orders.size),
          )
        AccountHistoryKind.TRADES ->
          HistoryResult.Trades(
            client.accounts.tradeHistory(account, HISTORY_PAGE_SIZE, current.trades.size),
          )
        AccountHistoryKind.FUNDING ->
          HistoryResult.Funding(
            client.accounts.fundingHistory(account, HISTORY_PAGE_SIZE, current.funding.size),
          )
        AccountHistoryKind.TRANSFERS ->
          HistoryResult.Transfers(
            client.accounts.fundHistory(account, HISTORY_PAGE_SIZE, current.transfers.size),
          )
      }
    }
      .onSuccess { result ->
        mutableHistory.update { state ->
          when (result) {
            is HistoryResult.Orders ->
              state.copy(
                orders = state.orders + result.page.items.map { it.toOrderHistoryEntry() },
                ordersHasMore = result.page.hasMore(state.orders.size),
                loadingMore = false,
              )
            is HistoryResult.Trades ->
              state.copy(
                trades = state.trades + result.page.items.map { it.toFill() },
                tradesHasMore = result.page.hasMore(state.trades.size),
                loadingMore = false,
              )
            is HistoryResult.Funding ->
              state.copy(
                funding = state.funding + result.page.items.map { it.toFundingPayment() },
                fundingHasMore = result.page.hasMore(state.funding.size),
                loadingMore = false,
              )
            is HistoryResult.Transfers ->
              state.copy(
                transfers = state.transfers + result.page.items.map { it.toFundMovement() },
                transfersHasMore = result.page.hasMore(state.transfers.size),
                loadingMore = false,
              )
          }
        }
      }
      .onFailure { error ->
        mutableHistory.update {
          it.copy(
            loadingMore = false,
            error = error.message ?: "Unable to load more account history",
          )
        }
      }
  }

  private companion object {
    const val HISTORY_PAGE_SIZE = 50
  }
}

// Losing a live transport does not invalidate a successful REST snapshot, including empty history.
internal fun AccountSnapshot.afterStreamFailure(reason: String): AccountSnapshot =
  if (overview != null) this else copy(stale = true, error = error ?: reason)

internal fun AccountHistorySnapshot.afterStreamFailure(reason: String): AccountHistorySnapshot =
  if (!stale) this else copy(error = error ?: reason)

private sealed interface HistoryResult {
  data class Orders(val page: Page<Order>) : HistoryResult

  data class Trades(val page: Page<DecibelMarketTrade>) : HistoryResult

  data class Funding(val page: Page<DecibelFundingPayment>) : HistoryResult

  data class Transfers(val page: Page<DecibelFundMovement>) : HistoryResult
}

private fun <T> Page<T>.hasMore(offset: Int): Boolean {
  val knownTotal = totalCount
  return items.size == 50 && (knownTotal == null || (offset + items.size).toLong() < knownTotal)
}
