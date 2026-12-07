package com.calovan.app.feature.trade

import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.ChartRepository
import com.calovan.app.data.LiveCandles
import com.calovan.app.data.MarketQuote
import com.calovan.app.data.caughtUpWith
import com.calovan.app.data.mergeCandles
import com.calovan.app.data.withLiveCandle
import com.calovan.app.venue.model.ChartTimeframe
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class TradeChartController(
  private val charts: ChartRepository,
  private val scope: CoroutineScope,
  private val mutableUiState: MutableStateFlow<TradeUiState>,
) {
  private var chartJob: Job? = null
  private var olderCandlesJob: Job? = null
  /** The chart whose history is loaded. The live stream follows it while the chart is on screen. */
  private val loadedChart = MutableStateFlow<ChartKey?>(null)
  private var chartLoadedAtMs = 0L
  private var historyComplete = false

  /**
   * The chart keeps trying on its own; selecting another market or timeframe cancels the attempt.
   */
  fun loadCandles(quote: MarketQuote, timeframe: ChartTimeframe) {
    chartJob?.cancel()
    olderCandlesJob?.cancel()
    loadedChart.value = null
    historyComplete = false
    val key = ChartKey(quote.market.id, timeframe)
    chartJob = scope.launch {
      var backoffMs = CHART_RETRY_BASE_MS
      while (true) {
        mutableUiState.update { it.copy(chartLoading = true, error = null) }
        val loaded = runSuspendCatching {
          charts.candles(key.market, timeframe)
        }
          .onSuccess { snapshot ->
            chartLoadedAtMs = Clock.System.now().toEpochMilliseconds()
            mutableUiState.update {
              it.copy(
                candles = snapshot.candles,
                chartLoading = false,
                stale = snapshot.stale,
                error = snapshot.error,
              )
            }
            loadedChart.value = key
          }
          .onFailure {
            mutableUiState.update {
              it.copy(
                chartLoading = false,
                stale = true,
                error = "Reconnecting to the price history…",
              )
            }
          }
          .isSuccess
        if (loaded) return@launch
        delay(backoffMs)
        backoffMs = (backoffMs * 2).coerceAtMost(CHART_RETRY_MAX_MS)
      }
    }
  }

  /** Streams the chart's forming candle and each new one. Run it while the chart is on screen. */
  suspend fun followLiveChart() {
    loadedChart.collectLatest { key ->
      if (key == null) return@collectLatest
      charts.liveCandles(key.market, key.timeframe).collect { event ->
        when (event) {
          LiveCandles.Connected -> catchUpChart(key)
          is LiveCandles.Update ->
            mutableUiState.update {
              it.copy(
                candles = it.candles.withLiveCandle(event.candle),
                stale = false,
                quoteUpdatedAtMs = Clock.System.now().toEpochMilliseconds(),
              )
            }
        }
      }
    }
  }

  /** Fills in what the stream missed while away, unless the history is only moments old. */
  private suspend fun catchUpChart(key: ChartKey) {
    val now = Clock.System.now().toEpochMilliseconds()
    if (now - chartLoadedAtMs < CHART_FRESH_MS) return
    val latest = runSuspendCatching { charts.candles(key.market, key.timeframe) }.getOrNull()
    if (latest == null || latest.stale || loadedChart.value != key) return
    chartLoadedAtMs = now
    historyComplete = false
    mutableUiState.update {
      it.copy(candles = it.candles.caughtUpWith(latest.candles, key.timeframe.durationMs))
    }
  }

  /**
   * Adds the page before the oldest candle, quietly, as the chart pans toward it. A failed page is
   * tried again a few times, because the chart only asks again once it moves.
   */
  fun loadOlderCandles() {
    val key = loadedChart.value ?: return
    val loaded = mutableUiState.value.candles
    val oldest = loaded.firstOrNull() ?: return
    if (historyComplete || loaded.size >= MAX_CHART_CANDLES || olderCandlesJob?.isActive == true) {
      return
    }
    olderCandlesJob = scope.launch {
      var backoffMs = CHART_RETRY_BASE_MS
      repeat(OLDER_CANDLES_ATTEMPTS) { attempt ->
        val older = runSuspendCatching {
          charts.candlesBefore(key.market, key.timeframe, oldest.openTimeMs)
        }
          .getOrNull()
        if (loadedChart.value != key) return@launch
        if (older != null) {
          if (older.isEmpty()) historyComplete = true
          else mutableUiState.update { it.copy(candles = mergeCandles(older, it.candles)) }
          return@launch
        }
        if (attempt < OLDER_CANDLES_ATTEMPTS - 1) delay(backoffMs)
        backoffMs *= 2
      }
    }
  }

  private data class ChartKey(val market: String, val timeframe: ChartTimeframe)
}

private const val CHART_RETRY_BASE_MS = 2_000L
private const val CHART_RETRY_MAX_MS = 30_000L
private const val CHART_FRESH_MS = 5_000L
private const val OLDER_CANDLES_ATTEMPTS = 3

/** Enough history to pan through without slowing the chart down as it keeps growing. */
private const val MAX_CHART_CANDLES = 10_000
