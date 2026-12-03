package xyz.mcxross.flare.testing

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import xyz.mcxross.flare.data.MarketQuote
import xyz.mcxross.flare.store.PriceAlertDao
import xyz.mcxross.flare.store.PriceAlertEntity
import xyz.mcxross.flare.venue.model.Market
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.OrderRules

fun testMarket(
  symbol: String = "BTC",
  id: String = "0x${symbol.lowercase()}_perp",
  displayName: String = "$symbol/USD",
  kind: MarketKind = MarketKind.PERP,
  category: String = "crypto",
  priceDecimals: Int = 2,
  sizeDecimals: Int = 2,
  maxLeverage: Int = 20,
  isolatedOnly: Boolean = false,
  rules: OrderRules = AcceptingOrderRules,
): Market =
  Market(
    id = id,
    symbol = symbol,
    displayName = displayName,
    kind = kind,
    category = category,
    priceDecimals = priceDecimals,
    sizeDecimals = sizeDecimals,
    maxLeverage = maxLeverage,
    isolatedOnly = isolatedOnly,
    rules = rules,
  )

fun testQuote(
  market: Market = testMarket(),
  markPrice: Double = 100.0,
  changePercent24h: Double = 0.0,
  volume24h: Double = 0.0,
  openInterest: Double = 0.0,
  favorite: Boolean = false,
  fundingRateBps: Double? = null,
): MarketQuote =
  MarketQuote(
    market = market,
    markPrice = markPrice,
    changePercent24h = changePercent24h,
    volume24h = volume24h,
    openInterest = openInterest,
    favorite = favorite,
    fundingRateBps = fundingRateBps,
  )

open class MemoryPriceAlertDao : PriceAlertDao {
  private val rows = MutableStateFlow<List<PriceAlertEntity>>(emptyList())

  override fun observeAll(): Flow<List<PriceAlertEntity>> = rows

  override fun observeForMarket(marketId: String): Flow<List<PriceAlertEntity>> = rows.map { list ->
    list.filter { it.marketId == marketId }
  }

  override suspend fun activeAlerts(): List<PriceAlertEntity> = rows.value.filter { it.enabled }

  override suspend fun upsert(alert: PriceAlertEntity) {
    rows.value = rows.value.filterNot { it.id == alert.id } + alert
  }

  override suspend fun markTriggered(id: String, triggeredAtMs: Long) {
    rows.value =
      rows.value.map {
        if (it.id == id) it.copy(enabled = false, triggeredAtMs = triggeredAtMs) else it
      }
  }

  override suspend fun delete(id: String) {
    rows.value = rows.value.filterNot { it.id == id }
  }
}
