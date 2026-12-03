package xyz.mcxross.flare.feature.orders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.AccountHistorySnapshot
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.AccountSnapshot
import xyz.mcxross.flare.data.CancelOrdersUpdate
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.data.TradingRepository
import xyz.mcxross.flare.data.UnifiedMarketCatalog
import xyz.mcxross.flare.di.FlareAppHost
import xyz.mcxross.flare.di.VenueSummary
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.venue.model.Fill
import xyz.mcxross.flare.venue.model.FundMovement
import xyz.mcxross.flare.venue.model.FundingPayment
import xyz.mcxross.flare.venue.model.OpenOrder
import xyz.mcxross.flare.venue.model.OrderHistoryEntry

enum class OrdersSection(val label: String) {
  OPEN("Open"),
  TWAP("TWAP"),
  ORDERS("Orders"),
  TRADES("Trades"),
  RECAPS("Recaps"),
  FUNDING("Funding"),
  TRANSFERS("Transfers"),
  PREDICTIONS("Predictions"),
}

data class MultiVenueOpenOrder(
  val venueId: String,
  val venueDisplayName: String,
  val canonicalId: String?,
  val symbol: String,
  val order: OpenOrder,
) {
  val cancelKey: String
    get() = "$venueId:${order.orderId}"
}

data class MultiVenueOrderHistory(
  val venueId: String,
  val venueDisplayName: String,
  val symbol: String,
  val entry: OrderHistoryEntry,
)

data class MultiVenueFill(
  val venueId: String,
  val venueDisplayName: String,
  val symbol: String,
  val fill: Fill,
)

data class MultiVenueFunding(
  val venueId: String,
  val venueDisplayName: String,
  val symbol: String,
  val payment: FundingPayment,
)

data class MultiVenueTransfer(
  val venueId: String,
  val venueDisplayName: String,
  val movement: FundMovement,
)

data class UnifiedOrdersUiState(
  val loading: Boolean = false,
  val selectedSection: OrdersSection = OrdersSection.OPEN,
  /** Null shows all venues; otherwise filters to one `venueId` (e.g. `"hyperliquid"`). */
  val selectedVenueFilter: String? = null,
  val availableVenues: List<VenueSummary> = emptyList(),
  val openOrders: List<MultiVenueOpenOrder> = emptyList(),
  val orderHistory: List<MultiVenueOrderHistory> = emptyList(),
  val trades: List<MultiVenueFill> = emptyList(),
  val funding: List<MultiVenueFunding> = emptyList(),
  val transfers: List<MultiVenueTransfer> = emptyList(),
  val cancellingKeys: Set<String> = emptySet(),
  val error: String? = null,
) {
  companion object {
    val Empty = UnifiedOrdersUiState()
  }
}

/**
 * Multi-venue Orders & Activity aggregator merging open orders, order history, fills, funding, and
 * transfers across every configured venue with venue-accurate order cancellation.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UnifiedOrdersViewModel(
  private val host: FlareAppHost,
) : ViewModel() {
  private val selectedSection = MutableStateFlow(OrdersSection.OPEN)
  private val selectedVenueFilter = MutableStateFlow<String?>(null)
  private val cancellingKeys = MutableStateFlow<Set<String>>(emptySet())
  private val errorMessage = MutableStateFlow<String?>(null)
  private val historyTick = MutableStateFlow(0)

  private val historiesFlow: Flow<Map<String, AccountHistorySnapshot>> = historyTick.flatMapLatest {
    val pairs =
      host.venues.mapNotNull { venue ->
        val container = host.cachedContainerFor(venue)
        val repo =
          container?.koinApplication?.koin?.getOrNull<AccountRepository>() ?: return@mapNotNull null
        venue.descriptor.id to repo.history
      }
    if (pairs.isEmpty()) flowOf(emptyMap())
    else combine(pairs.map { (id, flow) -> flow.map { id to it } }) { it.toMap() }
  }

  private val dataBundle =
    combine(
      host.observeVenueSummaries(),
      host.observeVenueAccountSnapshots(),
      historiesFlow,
      host.unifiedMarketsRepository.catalog,
    ) { summaries, snapshots, histories, catalog ->
      DataBundle(summaries, snapshots, histories, catalog)
    }

  private val controlBundle =
    combine(selectedSection, selectedVenueFilter, cancellingKeys, errorMessage) {
      section,
      venueFilter,
      cancelling,
      error ->
      ControlBundle(section, venueFilter, cancelling, error)
    }

  val uiState: StateFlow<UnifiedOrdersUiState> =
    combine(dataBundle, controlBundle) { data, ctrl -> buildState(data, ctrl) }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = UnifiedOrdersUiState(),
      )

  private data class DataBundle(
    val summaries: List<VenueSummary>,
    val snapshots: Map<String, AccountSnapshot>,
    val histories: Map<String, AccountHistorySnapshot>,
    val catalog: UnifiedMarketCatalog,
  )

  private data class ControlBundle(
    val section: OrdersSection,
    val venueFilter: String?,
    val cancelling: Set<String>,
    val error: String?,
  )

  init {
    refresh()
  }

  fun selectSection(section: OrdersSection) {
    selectedSection.value = section
    if (section != OrdersSection.OPEN) {
      refreshHistory()
    }
  }

  fun selectVenueFilter(venueId: String?) {
    selectedVenueFilter.value = venueId?.trim()?.lowercase()?.takeIf(String::isNotEmpty)
  }

  fun dismissError() {
    errorMessage.value = null
  }

  fun refresh() {
    viewModelScope.launch {
      host.warmConfiguredVenues()
      historyTick.update { it + 1 }
      refreshHistoryNow()
    }
  }

  fun refreshHistory() {
    viewModelScope.launch { refreshHistoryNow() }
  }

  fun cancelOrder(item: MultiVenueOpenOrder) {
    val venue = host.venueById(item.venueId) ?: return
    val key = item.cancelKey
    if (key in cancellingKeys.value) return

    viewModelScope.launch {
      cancellingKeys.update { it + key }
      errorMessage.value = null
      try {
        val container = host.peekContainer(venue)
        val accounts = container.koinApplication.koin.getOrNull<AccountRepository>()
        val trading = container.koinApplication.koin.getOrNull<TradingRepository>()
        val account = accounts?.snapshot?.value?.account
        if (trading == null || account.isNullOrBlank()) {
          errorMessage.value = "Account not ready on ${item.venueDisplayName}."
          return@launch
        }
        val prompt =
          VaultPrompt(
            title = "Cancel ${item.symbol} order",
            subtitle = "Confirm cancelling this order on ${item.venueDisplayName}.",
          )
        trading
          .cancelOrders(
            account = account,
            orders = listOf(item.order),
            prompt = prompt,
            feePayment = FeePayment.WALLET_FALLBACK,
          )
          .collect { update ->
            if (update is CancelOrdersUpdate.Failed) {
              errorMessage.value = update.failure.message
            }
          }
        runSuspendCatching { accounts.refresh() }
      } catch (error: Throwable) {
        errorMessage.value = error.message ?: "Could not cancel order."
      } finally {
        cancellingKeys.update { it - key }
      }
    }
  }

  private suspend fun refreshHistoryNow() = coroutineScope {
    host.registry
      .cachedContainers()
      .map { container ->
        async {
          val repo = container.koinApplication.koin.getOrNull<AccountRepository>()
          runSuspendCatching { repo?.refreshHistory() }
        }
      }
      .awaitAll()
  }

  private fun buildState(data: DataBundle, ctrl: ControlBundle): UnifiedOrdersUiState {
    val displayNames = data.summaries.associate { it.venueId to it.descriptor.displayName }
    val filter = ctrl.venueFilter

    fun symbolFor(venueId: String, marketId: String): Pair<String?, String> {
      val canonical = data.catalog.marketForVenueListing(venueId, marketId)
      val symbol =
        canonical?.symbol
          ?: marketId.substringBefore('/').substringBefore('-').takeIf { it.length <= 12 }
          ?: marketId.take(8)
      return canonical?.canonicalId to symbol
    }

    val openOrders =
      data.snapshots
        .filterKeys { filter == null || it == filter }
        .flatMap { (venueId, snap) ->
          val display = displayNames[venueId] ?: venueId
          snap.openOrders.map { order ->
            val (canonicalId, symbol) = symbolFor(venueId, order.marketId)
            MultiVenueOpenOrder(venueId, display, canonicalId, symbol, order)
          }
        }
        .sortedByDescending { it.order.timeMs }

    val orderHistory =
      data.histories
        .filterKeys { filter == null || it == filter }
        .flatMap { (venueId, hist) ->
          val display = displayNames[venueId] ?: venueId
          hist.orders.map { entry ->
            val (_, symbol) = symbolFor(venueId, entry.order.marketId)
            MultiVenueOrderHistory(venueId, display, symbol, entry)
          }
        }
        .sortedByDescending { it.entry.order.timeMs }

    val trades =
      data.histories
        .filterKeys { filter == null || it == filter }
        .flatMap { (venueId, hist) ->
          val display = displayNames[venueId] ?: venueId
          hist.trades.map { fill ->
            val (_, symbol) = symbolFor(venueId, fill.marketId)
            MultiVenueFill(venueId, display, symbol, fill)
          }
        }
        .sortedByDescending { it.fill.timeMs }

    val funding =
      data.histories
        .filterKeys { filter == null || it == filter }
        .flatMap { (venueId, hist) ->
          val display = displayNames[venueId] ?: venueId
          hist.funding.map { payment ->
            val (_, symbol) = symbolFor(venueId, payment.marketId)
            MultiVenueFunding(venueId, display, symbol, payment)
          }
        }
        .sortedByDescending { it.payment.timeMs }

    val transfers =
      data.histories
        .filterKeys { filter == null || it == filter }
        .flatMap { (venueId, hist) ->
          val display = displayNames[venueId] ?: venueId
          hist.transfers.map { movement -> MultiVenueTransfer(venueId, display, movement) }
        }
        .sortedByDescending { it.movement.timeMs }

    val loading =
      data.snapshots.values.any { it.loading } || data.histories.values.any { it.loading }

    return UnifiedOrdersUiState(
      loading = loading,
      selectedSection = ctrl.section,
      selectedVenueFilter = filter,
      availableVenues = data.summaries.filter { it.hasWallet },
      openOrders = openOrders,
      orderHistory = orderHistory,
      trades = trades,
      funding = funding,
      transfers = transfers,
      cancellingKeys = ctrl.cancelling,
      error = ctrl.error,
    )
  }
}
