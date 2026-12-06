package com.calovan.app.venue.jupiter

import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.LiveCandles
import com.calovan.app.data.base.CachingChartRepository
import com.calovan.app.jupiter.JupiterClient
import com.calovan.app.jupiter.model.JupiterCandleDto
import com.calovan.app.store.MarketCacheDao
import com.calovan.app.venue.model.Candle
import com.calovan.app.venue.model.ChartTimeframe
import kotlin.time.Clock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive

class JupiterChartRepository(
  private val client: JupiterClient,
  cache: MarketCacheDao,
) : CachingChartRepository(cache) {
  override fun intervalKey(timeframe: ChartTimeframe): String = timeframe.toJupiterInterval()

  override suspend fun fetchRemote(
    market: String,
    timeframe: ChartTimeframe,
    startTimeMs: Long,
    endTimeMs: Long,
  ): List<Candle> {
    val spec =
      JupiterMarketRegistry.findByIdOrMint(market)
        ?: throw IllegalArgumentException("Unknown Jupiter market: $market")
    val response =
      client.charts.candles(
        mint = spec.chartQueryKey,
        interval = timeframe.toJupiterInterval(),
        fromSec = startTimeMs / 1_000L,
        toSec = endTimeMs / 1_000L,
      )
    return response.candles.map { dto -> dto.toCandle(timeframe) }
  }

  override fun liveCandles(market: String, timeframe: ChartTimeframe): Flow<LiveCandles> = flow {
    emit(LiveCandles.Connected)
    while (currentCoroutineContext().isActive) {
      delay(POLL_MS)
      val now = Clock.System.now().toEpochMilliseconds()
      val lookback = timeframe.durationMs * 2
      runSuspendCatching {
        fetchAndCache(market, timeframe, (now - lookback).coerceAtLeast(0L), now)
      }
        .getOrNull()
        ?.lastOrNull()
        ?.let { emit(LiveCandles.Update(it)) }
    }
  }

  private fun JupiterCandleDto.toCandle(timeframe: ChartTimeframe): Candle =
    Candle(
      openTimeMs = timestampMs,
      closeTimeMs = timestampMs + timeframe.durationMs,
      open = open.toDoubleOrNull() ?: 0.0,
      high = high.toDoubleOrNull() ?: 0.0,
      low = low.toDoubleOrNull() ?: 0.0,
      close = close.toDoubleOrNull() ?: 0.0,
      volume = volume.toDoubleOrNull() ?: 0.0,
      timeframe = timeframe,
    )

  private companion object {
    const val POLL_MS = 15_000L
  }
}
