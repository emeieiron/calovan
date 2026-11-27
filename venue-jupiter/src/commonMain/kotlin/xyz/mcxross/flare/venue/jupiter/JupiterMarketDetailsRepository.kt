package xyz.mcxross.flare.venue.jupiter

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.MarketDetails
import xyz.mcxross.flare.data.MarketDetailsRepository
import xyz.mcxross.flare.jupiter.JupiterClient
import xyz.mcxross.flare.venue.model.OrderBook
import xyz.mcxross.flare.venue.model.OrderBookLevel

class JupiterMarketDetailsRepository(
  private val client: JupiterClient,
) : MarketDetailsRepository {
  private val mutableDetails = MutableStateFlow(MarketDetails())
  private val refreshMutex = Mutex()
  override val details: StateFlow<MarketDetails> = mutableDetails.asStateFlow()

  override suspend fun refresh(market: String) = refreshMutex.withLock {
    mutableDetails.update { current ->
      if (current.market == market) current.copy(loading = true, error = null)
      else MarketDetails(market = market, loading = true)
    }
    val spec =
      JupiterMarketRegistry.findByIdOrMint(market)
        ?: run {
          mutableDetails.value =
            MarketDetails(
              market = market,
              loading = false,
              stale = true,
              error = "Unknown Jupiter market",
            )
          return@withLock
        }

    runSuspendCatching {
      when (spec.backend) {
        JupiterExecutionBackend.GUM_PERPS -> {
          val ob = client.gum.orderbook(spec.symbol, depth = GUM_ORDERBOOK_DEPTH)
          OrderBook(
            marketId = market,
            bids = ob.bids.toLevels(),
            asks = ob.asks.toLevels(),
          )
        }
        JupiterExecutionBackend.JLP_PERPS -> {
          val mark = client.perps.marketStats(spec.baseMint).price.toDoubleOrNull() ?: 0.0
          indicativeOrderBook(market, mark)
        }
        JupiterExecutionBackend.JUPITER_SPOT -> {
          val mark = client.spot.prices(listOf(spec.baseMint))[spec.baseMint]?.usdPrice ?: 0.0
          indicativeOrderBook(market, mark)
        }
      }
    }
      .onSuccess { book ->
        mutableDetails.value =
          MarketDetails(
            market = market,
            orderBook = book,
            recentTrades = emptyList(),
            loading = false,
            stale = false,
          )
      }
      .onFailure { error ->
        mutableDetails.update {
          it.copy(
            loading = false,
            stale = true,
            error = error.message ?: "Market quote unavailable",
          )
        }
      }
    Unit
  }

  override suspend fun connectLive(market: String) {
    while (currentCoroutineContext().isActive) {
      delay(POLL_INTERVAL_MS)
      runSuspendCatching { refresh(market) }
    }
  }

  private fun List<List<String>>.toLevels(): List<OrderBookLevel> = mapNotNull { pair ->
    if (pair.size < 2) return@mapNotNull null
    val price = pair[0].trim()
    val size = pair[1].trim()
    val priceVal = price.toDoubleOrNull() ?: return@mapNotNull null
    val sizeVal = size.toDoubleOrNull() ?: return@mapNotNull null
    if (!priceVal.isFinite() || !sizeVal.isFinite() || priceVal <= 0.0 || sizeVal <= 0.0) {
      return@mapNotNull null
    }
    OrderBookLevel(price = price, size = size)
  }

  private fun indicativeOrderBook(marketAddress: String, mark: Double): OrderBook {
    if (mark <= 0.0) return OrderBook(marketAddress, emptyList(), emptyList())
    // Indicative tight spread levels around Jupiter oracle/aggregator price so order rules &
    // market order sizing have an immediate bid/ask reference.
    val bid = mark * 0.9995
    val ask = mark * 1.0005
    return OrderBook(
      marketId = marketAddress,
      bids = listOf(OrderBookLevel(bid.toString(), "1000")),
      asks = listOf(OrderBookLevel(ask.toString(), "1000")),
    )
  }

  private companion object {
    const val POLL_INTERVAL_MS = 10_000L
    const val GUM_ORDERBOOK_DEPTH = 25
  }
}
