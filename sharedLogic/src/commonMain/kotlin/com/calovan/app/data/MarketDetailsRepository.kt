package com.calovan.app.data

import com.calovan.app.venue.model.MarketTrade
import com.calovan.app.venue.model.OrderBook
import kotlinx.coroutines.flow.StateFlow

data class MarketDetails(
  val market: String? = null,
  val orderBook: OrderBook? = null,
  val recentTrades: List<MarketTrade> = emptyList(),
  val loading: Boolean = false,
  val stale: Boolean = true,
  val error: String? = null,
)

interface MarketDetailsRepository {
  val details: StateFlow<MarketDetails>

  suspend fun refresh(market: String)

  suspend fun connectLive(market: String)
}
