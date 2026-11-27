package xyz.mcxross.flare.venue.jupiter

import kotlin.time.Clock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.ChartRepository
import xyz.mcxross.flare.data.ChartSnapshot
import xyz.mcxross.flare.data.LiveCandles
import xyz.mcxross.flare.data.candlePage
import xyz.mcxross.flare.jupiter.JupiterClient
import xyz.mcxross.flare.jupiter.model.JupiterCandleDto
import xyz.mcxross.flare.store.CandleEntity
import xyz.mcxross.flare.store.MarketCacheDao
import xyz.mcxross.flare.venue.model.Candle
import xyz.mcxross.flare.venue.model.ChartTimeframe

class JupiterChartRepository(
  private val client: JupiterClient,
  private val cache: MarketCacheDao,
) : ChartRepository {
  override suspend fun candles(market: String, timeframe: ChartTimeframe): ChartSnapshot {
    val now = Clock.System.now().toEpochMilliseconds()
    val (startTimeMs, endTimeMs) = candlePage(now, timeframe)
    return runSuspendCatching { fetch(market, timeframe, startTimeMs, endTimeMs) }
      .fold(
        onSuccess = { ChartSnapshot(candles = it, stale = false) },
        onFailure = { error ->
          val cached =
            cache.candles(market, timeframe.toJupiterInterval(), startTimeMs, endTimeMs).map { row
              ->
              Candle(
                openTimeMs = row.openTimeMs,
                closeTimeMs = row.closeTimeMs,
                open = row.open,
                high = row.high,
                low = row.low,
                close = row.close,
                volume = row.volume,
                timeframe = timeframe,
              )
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
    return fetch(market, timeframe, startTimeMs, endTimeMs).filter { it.openTimeMs < beforeMs }
  }

  override fun liveCandles(market: String, timeframe: ChartTimeframe): Flow<LiveCandles> = flow {
    emit(LiveCandles.Connected)
    while (currentCoroutineContext().isActive) {
      delay(POLL_MS)
      val now = Clock.System.now().toEpochMilliseconds()
      val lookback = timeframe.durationMs * 2
      runSuspendCatching { fetch(market, timeframe, (now - lookback).coerceAtLeast(0L), now) }
        .getOrNull()
        ?.lastOrNull()
        ?.let { emit(LiveCandles.Update(it)) }
    }
  }

  private suspend fun fetch(
    market: String,
    timeframe: ChartTimeframe,
    startTimeMs: Long,
    endTimeMs: Long,
  ): List<Candle> {
    val spec =
      JupiterMarketRegistry.findByIdOrMint(market)
        ?: throw IllegalArgumentException("Unknown Jupiter market: $market")
    val interval = timeframe.toJupiterInterval()
    val response =
      client.charts.candles(
        mint = spec.chartQueryKey,
        interval = interval,
        fromSec = startTimeMs / 1_000L,
        toSec = endTimeMs / 1_000L,
      )
    val candles =
      response.candles
        .distinctBy { it.timestampMs }
        .sortedBy { it.timestampMs }
        .map { dto -> dto.toCandle(timeframe) }

    if (candles.isNotEmpty()) {
      cache.upsertCandlesAndPrune(
        candles.map { candle ->
          CandleEntity(
            marketAddress = market,
            interval = interval,
            openTimeMs = candle.openTimeMs,
            closeTimeMs = candle.closeTimeMs,
            open = candle.open,
            high = candle.high,
            low = candle.low,
            close = candle.close,
            volume = candle.volume,
          )
        },
        Clock.System.now().toEpochMilliseconds() - CANDLE_RETENTION_MS,
      )
    }
    return candles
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
    const val CANDLE_RETENTION_MS = 5L * 366 * 24 * 60 * 60 * 1_000L
  }
}
