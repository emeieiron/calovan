package com.calovan.app.data.base

import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.ChartRepository
import com.calovan.app.data.ChartSnapshot
import com.calovan.app.data.candlePage
import com.calovan.app.store.CandleEntity
import com.calovan.app.store.MarketCacheDao
import com.calovan.app.venue.model.Candle
import com.calovan.app.venue.model.ChartTimeframe
import kotlin.time.Clock

/**
 * Venue-neutral candle paging, Room caching, offline fallback, and retention pruning shared across
 * venue [ChartRepository] implementations.
 */
abstract class CachingChartRepository(
  protected val cache: MarketCacheDao,
) : ChartRepository {
  protected abstract fun intervalKey(timeframe: ChartTimeframe): String

  protected abstract suspend fun fetchRemote(
    market: String,
    timeframe: ChartTimeframe,
    startTimeMs: Long,
    endTimeMs: Long,
  ): List<Candle>

  override suspend fun candles(market: String, timeframe: ChartTimeframe): ChartSnapshot {
    val now = Clock.System.now().toEpochMilliseconds()
    val (startTimeMs, endTimeMs) = candlePage(now, timeframe)
    return runSuspendCatching { fetchAndCache(market, timeframe, startTimeMs, endTimeMs) }
      .fold(
        onSuccess = { ChartSnapshot(candles = it, stale = false) },
        onFailure = { error ->
          val cached =
            cache.candles(market, intervalKey(timeframe), startTimeMs, endTimeMs).map {
              it.toCandle(timeframe)
            }
          if (cached.isEmpty()) throw error
          ChartSnapshot(
            candles = cached,
            stale = true,
            error = error.message ?: "Using cached candle history",
          )
        },
      )
  }

  override suspend fun candlesBefore(
    market: String,
    timeframe: ChartTimeframe,
    beforeMs: Long,
  ): List<Candle> {
    val (startTimeMs, endTimeMs) = candlePage(beforeMs - 1, timeframe)
    return fetchAndCache(market, timeframe, startTimeMs, endTimeMs).filter {
      it.openTimeMs < beforeMs
    }
  }

  protected suspend fun fetchAndCache(
    market: String,
    timeframe: ChartTimeframe,
    startTimeMs: Long,
    endTimeMs: Long,
  ): List<Candle> {
    val candles =
      fetchRemote(market, timeframe, startTimeMs, endTimeMs)
        .distinctBy { it.openTimeMs }
        .sortedBy { it.openTimeMs }
    if (candles.isNotEmpty()) {
      val interval = intervalKey(timeframe)
      cache.upsertCandlesAndPrune(
        candles.map { it.toCandleEntity(market, interval) },
        Clock.System.now().toEpochMilliseconds() - CANDLE_RETENTION_MS,
      )
    }
    return candles
  }

  private companion object {
    const val CANDLE_RETENTION_MS = 5L * 366 * 24 * 60 * 60 * 1_000L
  }
}

fun Candle.toCandleEntity(market: String, interval: String): CandleEntity =
  CandleEntity(
    marketAddress = market,
    interval = interval,
    openTimeMs = openTimeMs,
    closeTimeMs = closeTimeMs,
    open = open,
    high = high,
    low = low,
    close = close,
    volume = volume,
  )

fun CandleEntity.toCandle(timeframe: ChartTimeframe?): Candle =
  Candle(
    openTimeMs = openTimeMs,
    closeTimeMs = closeTimeMs,
    open = open,
    high = high,
    low = low,
    close = close,
    volume = volume,
    timeframe = timeframe,
  )
