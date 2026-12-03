package xyz.mcxross.flare.venue.jupiter

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.base.BaseMarketDetailsRepository
import xyz.mcxross.flare.data.base.MarketDetailsSnapshot
import xyz.mcxross.flare.jupiter.JupiterClient
import xyz.mcxross.flare.venue.model.OrderBook
import xyz.mcxross.flare.venue.model.OrderBookLevel

class JupiterMarketDetailsRepository(
  private val client: JupiterClient,
) : BaseMarketDetailsRepository() {
  override val defaultRefreshError: String = "Market quote unavailable"

  override suspend fun fetchSnapshot(market: String): MarketDetailsSnapshot {
    val spec =
      JupiterMarketRegistry.findByIdOrMint(market)
        ?: throw IllegalArgumentException("Unknown Jupiter market")
    val book =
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
    return MarketDetailsSnapshot(orderBook = book)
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
