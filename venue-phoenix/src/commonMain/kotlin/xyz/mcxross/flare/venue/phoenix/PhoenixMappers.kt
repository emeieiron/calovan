package xyz.mcxross.flare.venue.phoenix

import kotlin.math.abs
import kotlin.math.pow
import xyz.mcxross.flare.data.MarketQuote
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.phoenix.PhoenixMarketUnits
import xyz.mcxross.flare.phoenix.PhoenixUnits
import xyz.mcxross.flare.phoenix.model.ExchangeMarketSnapshot
import xyz.mcxross.flare.phoenix.model.FillRecord
import xyz.mcxross.flare.phoenix.model.L2OrderbookPayload
import xyz.mcxross.flare.phoenix.model.LatestMarketStats
import xyz.mcxross.flare.phoenix.model.MarketFillRecord
import xyz.mcxross.flare.phoenix.model.OrderHistoryItem
import xyz.mcxross.flare.phoenix.model.OrderbookView
import xyz.mcxross.flare.phoenix.model.PhoenixCandleV2
import xyz.mcxross.flare.phoenix.model.TraderFundingHistoryEvent
import xyz.mcxross.flare.phoenix.model.TraderStateMarketLimitOrderRow
import xyz.mcxross.flare.phoenix.model.TraderStatePositionSnapshot
import xyz.mcxross.flare.phoenix.model.TraderStateSnapshotResponse
import xyz.mcxross.flare.phoenix.model.TraderStateSubaccountSnapshot
import xyz.mcxross.flare.venue.model.AccountOverview
import xyz.mcxross.flare.venue.model.Balances
import xyz.mcxross.flare.venue.model.Candle
import xyz.mcxross.flare.venue.model.ChartTimeframe
import xyz.mcxross.flare.venue.model.CollateralAsset
import xyz.mcxross.flare.venue.model.Fill
import xyz.mcxross.flare.venue.model.FillDirection
import xyz.mcxross.flare.venue.model.FundingPayment
import xyz.mcxross.flare.venue.model.Market
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.MarketTrade
import xyz.mcxross.flare.venue.model.OpenOrder
import xyz.mcxross.flare.venue.model.OrderBook
import xyz.mcxross.flare.venue.model.OrderBookLevel
import xyz.mcxross.flare.venue.model.OrderHistoryEntry
import xyz.mcxross.flare.venue.model.Position

internal object PhoenixMappers {
  fun baseSymbol(marketSymbol: String): String =
    marketSymbol.trim().uppercase().removeSuffix("-PERP").removeSuffix("/USD").ifEmpty {
      marketSymbol.trim().uppercase()
    }

  fun categoryFor(market: ExchangeMarketSnapshot): String =
    when (market.metadata?.assetClass?.lowercase()) {
      "equities",
      "equity" -> "equity"
      "commodities",
      "commodity" -> "commodity"
      else -> "crypto"
    }

  fun toMarket(snapshot: ExchangeMarketSnapshot): Market {
    val units = snapshot.units
    val base = baseSymbol(snapshot.symbol)
    val display =
      snapshot.displayName
        ?.takeIf { it.isNotBlank() }
        ?.let {
          if (it.contains('/')) it else "$it/USD"
        } ?: "$base/USD"
    return Market(
      id = snapshot.symbol,
      symbol = base,
      displayName = display,
      kind = MarketKind.PERP,
      category = categoryFor(snapshot),
      priceDecimals = PhoenixUnits.priceDecimals(units),
      sizeDecimals = PhoenixUnits.sizeDecimals(snapshot.baseLotsDecimals),
      maxLeverage = snapshot.maxLeverage,
      isolatedOnly = snapshot.isolatedOnly,
      rules = PhoenixOrderRules(units),
    )
  }

  fun toQuote(
    market: ExchangeMarketSnapshot,
    stats: LatestMarketStats?,
    favorite: Boolean = false,
  ): MarketQuote {
    val mark = stats?.markPrice?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val prev = stats?.prevDayMarkPrice?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val changePct = if (mark > 0.0 && prev > 0.0) ((mark - prev) / prev) * 100.0 else 0.0
    // Phoenix reports `current_funding_rate` in percent per hour (e.g. 0.00125 -> 0.00125%/hr);
    // 1% = 100 bps.
    val fundingBps = stats?.currentFundingRate?.takeIf { it.isFinite() }?.let { it * 100.0 }
    // Phoenix reports `open_interest` in base units; convert to USD notional for Flare.
    val openInterestBase = stats?.openInterest?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val openInterestUsd = if (mark > 0.0) openInterestBase * mark else 0.0
    return MarketQuote(
      market = toMarket(market),
      markPrice = mark,
      changePercent24h = changePct,
      volume24h = stats?.dayVolumeUsd?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
      openInterest = openInterestUsd,
      favorite = favorite,
      fundingRateBps = fundingBps,
    )
  }

  fun toPhoenixTimeframe(timeframe: ChartTimeframe): String =
    when (timeframe) {
      ChartTimeframe.ONE_MINUTE -> "1m"
      ChartTimeframe.FIVE_MINUTES -> "5m"
      ChartTimeframe.FIFTEEN_MINUTES -> "15m"
      ChartTimeframe.THIRTY_MINUTES -> "30m"
      ChartTimeframe.ONE_HOUR -> "1h"
      ChartTimeframe.TWO_HOURS -> "2h"
      ChartTimeframe.FOUR_HOURS -> "4h"
      ChartTimeframe.EIGHT_HOURS -> "8h"
      ChartTimeframe.TWELVE_HOURS -> "12h"
      ChartTimeframe.ONE_DAY -> "1d"
      ChartTimeframe.ONE_WEEK -> "1w"
      ChartTimeframe.ONE_MONTH -> "1d"
    }

  fun toCandle(bar: PhoenixCandleV2, timeframe: ChartTimeframe): Candle =
    Candle(
      openTimeMs = bar.time,
      closeTimeMs = bar.time + timeframe.durationMs,
      open = bar.open,
      high = bar.high,
      low = bar.low,
      close = bar.close,
      volume = bar.volume ?: 0.0,
      timeframe = timeframe,
    )

  fun toOrderBook(
    marketId: String,
    view: OrderbookView,
    priceDecimals: Int,
    sizeDecimals: Int,
  ): OrderBook =
    OrderBook(
      marketId = marketId,
      bids = view.bids.toLevels(priceDecimals, sizeDecimals),
      asks = view.asks.toLevels(priceDecimals, sizeDecimals),
    )

  fun toOrderBook(
    marketId: String,
    payload: L2OrderbookPayload,
    priceDecimals: Int,
    sizeDecimals: Int,
  ): OrderBook =
    OrderBook(
      marketId = marketId,
      bids = payload.bids.toLevels(priceDecimals, sizeDecimals),
      asks = payload.asks.toLevels(priceDecimals, sizeDecimals),
    )

  private fun List<List<Double>>.toLevels(
    priceDecimals: Int,
    sizeDecimals: Int,
  ): List<OrderBookLevel> = mapNotNull { entry ->
    val price = entry.getOrNull(0)?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
    val size = entry.getOrNull(1)?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
    OrderBookLevel(
      price = formatQuantity(price, priceDecimals),
      size = formatQuantity(size, sizeDecimals),
    )
  }

  fun toMarketTrade(marketId: String, fill: MarketFillRecord): MarketTrade? {
    val price = fill.price.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: return null
    val rawBase =
      fill.baseQty.toDoubleOrNull()?.takeIf { it.isFinite() && it != 0.0 } ?: return null
    val ts = if (fill.timestamp in 1L..999_999_999_999L) fill.timestamp * 1000L else fill.timestamp
    return MarketTrade(
      marketId = marketId,
      isBuy = rawBase > 0.0,
      price = price,
      size = abs(rawBase),
      timeMs = ts,
    )
  }

  /**
   * Maps Phoenix's `TraderStateSnapshotResponse` to Flare's [AccountOverview]. Displays total
   * multi-collateral margin equity (USDC + spot collateral such as SOL) while v1
   * deposits/withdrawals operate on USDC margin.
   */
  fun toAccountOverview(
    response: TraderStateSnapshotResponse?,
    solPriceUsd: Double = 0.0,
  ): AccountOverview {
    val subaccounts = response?.snapshot?.subaccounts.orEmpty()
    if (subaccounts.isEmpty()) {
      return AccountOverview(
        equity = 0.0,
        unrealizedPnl = 0.0,
        marginRatio = 0.0,
        availableToTrade = 0.0,
        withdrawable = 0.0,
        balances = Balances(collateral = 0.0),
      )
    }

    var totalEquity = 0.0
    var totalUnrealizedPnl = 0.0
    var totalMaintMargin = 0.0
    var totalInitialMargin = 0.0
    var totalWithdrawable = 0.0
    var totalUsdcCollateral = 0.0
    val secondary = mutableListOf<CollateralAsset>()

    for (sub in subaccounts) {
      val quoteCollat =
        sub.collateral.toLongOrNull()?.let { PhoenixUnits.quoteLotsToUsd(it) }
          ?: sub.collateral.toDoubleOrNull()
          ?: 0.0
      totalUsdcCollateral += quoteCollat

      val margin = sub.margin
      if (margin != null) {
        val pv = margin.portfolioValue.toDoubleOrZero()
        val upnl = margin.unrealizedPnl.toDoubleOrZero()
        val im = margin.initialMargin.toDoubleOrZero()
        val mm = margin.maintenanceMargin.toDoubleOrZero()
        val w = margin.withdrawableQuoteCollateral.toDoubleOrZero()
        totalEquity += pv
        totalUnrealizedPnl += upnl
        totalInitialMargin += im
        totalMaintMargin += mm
        totalWithdrawable += w.coerceAtLeast(0.0)
      } else {
        totalEquity += quoteCollat
        totalWithdrawable += quoteCollat.coerceAtLeast(0.0)
      }

      for (spot in sub.spotCollaterals) {
        val raw = spot.balance.toDoubleOrNull() ?: 0.0
        val amount = raw / 10.0.pow(spot.decimals)
        if (amount <= 0.0) continue
        val valueUsd =
          if (spot.symbol.equals("SOL", ignoreCase = true) && solPriceUsd > 0.0) {
            amount * solPriceUsd
          } else {
            0.0
          }
        secondary +=
          CollateralAsset(
            name = spot.symbol.ifBlank { "Spot #${spot.assetIndex}" },
            amount = amount,
            valueUsd = valueUsd,
            creditPercent = 90.0,
            withdrawable = 0.0,
          )
      }
    }

    val availableToTrade = (totalEquity - totalInitialMargin).coerceAtLeast(0.0)
    val marginRatio =
      if (totalEquity > 0.0) (totalMaintMargin / totalEquity).coerceIn(0.0, 1.0) else 0.0

    return AccountOverview(
      equity = totalEquity,
      unrealizedPnl = totalUnrealizedPnl,
      marginRatio = marginRatio,
      availableToTrade = availableToTrade,
      withdrawable = totalWithdrawable.coerceAtLeast(0.0),
      secondaryCollateral = secondary,
      balances = Balances(collateral = totalUsdcCollateral),
    )
  }

  fun toPositions(
    response: TraderStateSnapshotResponse?,
    marketLookup: (String) -> ExchangeMarketSnapshot?,
    leverageForMarket: (String) -> Int,
  ): List<Position> {
    val subaccounts = response?.snapshot?.subaccounts.orEmpty()
    val result = mutableListOf<Position>()
    for (sub in subaccounts) {
      val isolated = sub.subaccountIndex > 0
      for (pos in sub.positions) {
        val market = marketLookup(pos.symbol)
        val mapped = toPosition(pos, sub, market, isolated, leverageForMarket(pos.symbol))
        if (mapped != null) result += mapped
      }
    }
    return result
  }

  private fun toPosition(
    pos: TraderStatePositionSnapshot,
    sub: TraderStateSubaccountSnapshot,
    market: ExchangeMarketSnapshot?,
    isolated: Boolean,
    configuredLeverage: Int,
  ): Position? {
    val lots = pos.basePositionLots.toLongOrNull() ?: 0L
    if (lots == 0L) return null
    val baseDecimals = market?.baseLotsDecimals ?: 2
    val units =
      market?.units ?: PhoenixMarketUnits(tickSize = 100L, baseLotsDecimals = baseDecimals)
    val sizeUnits =
      pos.basePositionUnits?.takeIf { it.isNotBlank() }
        ?: formatQuantity(
          PhoenixUnits.baseLotsToBaseUnits(lots, baseDecimals),
          PhoenixUnits.sizeDecimals(baseDecimals),
        )
    val entryPrice =
      pos.entryPriceUsd?.toDoubleOrNull()?.takeIf { it > 0.0 }
        ?: pos.entryPriceTicks.toLongOrNull()?.let { PhoenixUnits.ticksToUsd(it, units) }
        ?: 0.0
    val marginInfo = sub.margin?.positions?.get(pos.symbol)
    val liqPrice = marginInfo?.liquidationPrice?.toDoubleOrZero()?.takeIf { it > 0.0 }
    val posVal = marginInfo?.positionValue?.toDoubleOrZero()?.let { abs(it) } ?: 0.0
    val posIm = marginInfo?.positionInitialMargin?.toDoubleOrZero() ?: 0.0
    val inferredLev =
      if (posVal > 0.0 && posIm > 0.0)
        (posVal / posIm).toInt().coerceIn(1, market?.maxLeverage ?: 50)
      else configuredLeverage.coerceIn(1, market?.maxLeverage ?: 50)
    val unsettledFunding =
      pos.unsettledFundingQuoteLots.toLongOrNull()?.let { PhoenixUnits.quoteLotsToUsd(it) } ?: 0.0
    val tpTrigger =
      (pos.conditionalTakeProfitTriggers.firstOrNull()?.trigger?.triggerPriceTicks
          ?: pos.takeProfitTriggers.firstOrNull()?.trigger?.triggerPriceTicks)
        ?.toLongOrNull()
        ?.let { PhoenixUnits.ticksToUsd(it, units) }
    val slTrigger =
      (pos.conditionalStopLossTriggers.firstOrNull()?.trigger?.triggerPriceTicks
          ?: pos.stopLossTriggers.firstOrNull()?.trigger?.triggerPriceTicks)
        ?.toLongOrNull()
        ?.let { PhoenixUnits.ticksToUsd(it, units) }

    return Position(
      marketId = pos.symbol,
      size = sizeUnits,
      leverage = inferredLev,
      entryPrice = entryPrice,
      isolated = isolated,
      unrealizedFunding = unsettledFunding,
      liquidationPrice = liqPrice,
      takeProfitTriggerPrice = tpTrigger,
      stopLossTriggerPrice = slTrigger,
    )
  }

  fun toOpenOrders(
    response: TraderStateSnapshotResponse?,
    marketLookup: (String) -> ExchangeMarketSnapshot?,
  ): List<OpenOrder> {
    val subaccounts = response?.snapshot?.subaccounts.orEmpty()
    val result = mutableListOf<OpenOrder>()
    for (sub in subaccounts) {
      for (event in sub.orders) {
        val market = marketLookup(event.symbol)
        val baseDecimals = market?.baseLotsDecimals ?: 2
        for (row in event.orders) {
          if (row.change.equals("closed", ignoreCase = true)) continue
          result += toOpenOrder(event.symbol, row, baseDecimals)
        }
      }
      for (triggerGroup in sub.triggers) {
        val market = marketLookup(triggerGroup.symbol)
        val units = market?.units ?: PhoenixMarketUnits(tickSize = 100L, baseLotsDecimals = 2)
        for (tp in triggerGroup.conditionalTakeProfitTriggers) {
          val trigPrice =
            tp.trigger.triggerPriceTicks.toLongOrNull()?.let { PhoenixUnits.ticksToUsd(it, units) }
          val execPrice =
            tp.trigger.executionPriceTicks.toLongOrNull()?.let {
              PhoenixUnits.ticksToUsd(it, units)
            }
          result +=
            OpenOrder(
              marketId = triggerGroup.symbol,
              orderId = "cond:${tp.conditionalTakeProfitId}",
              isBuy = tp.trigger.side.equals("bid", ignoreCase = true),
              orderType = "Take Profit",
              price = execPrice,
              reduceOnly = true,
              isPositionTpSl = true,
              triggerCondition =
                if (tp.trigger.side == "ask") "Mark ≥ trigger" else "Mark ≤ trigger",
              triggerPrice = trigPrice,
              coversPosition = tp.trigger.usePercent && tp.trigger.percent >= 100,
              timeMs = 0L,
            )
        }
        for (sl in triggerGroup.conditionalStopLossTriggers) {
          val trigPrice =
            sl.trigger.triggerPriceTicks.toLongOrNull()?.let { PhoenixUnits.ticksToUsd(it, units) }
          val execPrice =
            sl.trigger.executionPriceTicks.toLongOrNull()?.let {
              PhoenixUnits.ticksToUsd(it, units)
            }
          result +=
            OpenOrder(
              marketId = triggerGroup.symbol,
              orderId = "cond:${sl.conditionalStopLossId}",
              isBuy = sl.trigger.side.equals("bid", ignoreCase = true),
              orderType = "Stop Loss",
              price = execPrice,
              reduceOnly = true,
              isPositionTpSl = true,
              triggerCondition =
                if (sl.trigger.side == "ask") "Mark ≤ trigger" else "Mark ≥ trigger",
              triggerPrice = trigPrice,
              coversPosition = sl.trigger.usePercent && sl.trigger.percent >= 100,
              timeMs = 0L,
            )
        }
      }
    }
    return result
  }

  private fun toOpenOrder(
    symbol: String,
    row: TraderStateMarketLimitOrderRow,
    baseDecimals: Int,
  ): OpenOrder {
    val isBuy =
      row.side.equals("bid", ignoreCase = true) || row.side.equals("buy", ignoreCase = true)
    val origSize =
      row.initialSizeLots.toLongOrNull()?.let { PhoenixUnits.baseLotsToBaseUnits(it, baseDecimals) }
    val remSize =
      row.sizeRemainingUnits?.toDoubleOrNull()
        ?: row.sizeRemainingLots.toLongOrNull()?.let {
          PhoenixUnits.baseLotsToBaseUnits(it, baseDecimals)
        }
    return OpenOrder(
      marketId = symbol,
      // Encodes `priceTicks:orderSequenceNumber` so CancelOrdersById has both FIFO keys directly.
      orderId = "${row.priceTicks}:${row.orderSequenceNumber}",
      isBuy = isBuy,
      orderType = row.orderType.replaceFirstChar { it.uppercase() },
      direction =
        when {
          row.reduceOnly && isBuy -> "Close Short"
          row.reduceOnly && !isBuy -> "Close Long"
          isBuy -> "Long"
          else -> "Short"
        },
      price = row.priceUsd.toDoubleOrNull(),
      originalSize = origSize,
      remainingSize = remSize,
      reduceOnly = row.reduceOnly,
      timeMs = 0L,
    )
  }

  fun toFill(record: FillRecord, baseDecimals: Int): Fill {
    val before = record.baseLotsBefore.toLongOrNull() ?: 0L
    val after = record.baseLotsAfter.toLongOrNull() ?: 0L
    val delta = record.baseLotsDelta.toLongOrNull() ?: (after - before)
    val direction =
      when {
        delta > 0L && before >= 0L -> FillDirection.OPEN_LONG
        delta > 0L && before < 0L -> FillDirection.CLOSE_SHORT
        delta < 0L && before <= 0L -> FillDirection.OPEN_SHORT
        delta < 0L && before > 0L -> FillDirection.CLOSE_LONG
        else -> FillDirection.OTHER
      }
    val sizeUnits = abs(PhoenixUnits.baseLotsToBaseUnits(delta, baseDecimals))
    val ts =
      if (record.timestamp in 1L..999_999_999_999L) record.timestamp * 1000L else record.timestamp
    val stableId =
      record.fillId?.takeIf { it.isNotBlank() }
        ?: "${record.slot}:${record.marketSymbol}:${record.orderSequenceNumber ?: ts}"
    return Fill(
      id = stableId,
      marketId = record.marketSymbol,
      direction = direction,
      action = record.tradeType.replaceFirstChar { it.uppercase() },
      size = sizeUnits,
      price = record.price.toDoubleOrNull() ?: 0.0,
      realizedPnl = record.realizedPnl.toDoubleOrNull() ?: 0.0,
      fee = record.fees.toDoubleOrNull() ?: 0.0,
      timeMs = ts,
    )
  }

  fun toOrderHistory(item: OrderHistoryItem): OrderHistoryEntry {
    val isBuy =
      item.side.equals("bid", ignoreCase = true) ||
        item.side.equals("buy", ignoreCase = true) ||
        item.side == "0"
    val ts = item.completedAt ?: item.placedAt ?: 0L
    val tsMs = if (ts in 1L..999_999_999_999L) ts * 1000L else ts
    return OrderHistoryEntry(
      order =
        OpenOrder(
          marketId = item.marketSymbol,
          orderId = item.orderSequenceNumber,
          isBuy = isBuy,
          orderType = "Limit",
          price = item.price.toDoubleOrNull(),
          originalSize = item.baseQty.toDoubleOrNull(),
          remainingSize = item.remainingBaseQty.toDoubleOrNull(),
          reduceOnly = item.isReduceOnly,
          timeMs = tsMs,
        ),
      status = item.status.replaceFirstChar { it.uppercase() },
    )
  }

  fun toFundingPayment(event: TraderFundingHistoryEvent): FundingPayment {
    val tsMs =
      if (event.timestamp in 1L..999_999_999_999L) event.timestamp * 1000L else event.timestamp
    return FundingPayment(
      marketId = event.symbol,
      action = event.positionSide.replaceFirstChar { it.uppercase() },
      size = abs(event.positionSize.toDoubleOrNull() ?: 0.0),
      amount = event.fundingPayment.toDoubleOrNull() ?: 0.0,
      timeMs = tsMs,
    )
  }
}
