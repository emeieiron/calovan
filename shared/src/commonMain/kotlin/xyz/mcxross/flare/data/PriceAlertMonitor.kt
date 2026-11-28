package xyz.mcxross.flare.data

import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.design.PlatformNotifier
import xyz.mcxross.flare.store.PriceAlertDao
import xyz.mcxross.flare.store.PriceAlertEntity

data class TriggeredAlertBanner(
  val id: String,
  val symbol: String,
  val targetPrice: Double,
  val direction: String,
  val triggeredAtMs: Long,
)

fun shouldTriggerPriceAlert(
  direction: String,
  targetPrice: Double,
  currentPrice: Double,
): Boolean {
  if (
    !currentPrice.isFinite() || currentPrice <= 0.0 || !targetPrice.isFinite() || targetPrice <= 0.0
  ) {
    return false
  }
  return when (direction.uppercase()) {
    "ABOVE" -> currentPrice >= targetPrice
    "BELOW" -> currentPrice <= targetPrice
    else -> false
  }
}

class PriceAlertMonitor(
  private val alerts: PriceAlertDao,
  private val markets: MarketsRepository,
  private val notifier: PlatformNotifier,
  private val onRoomAlertHit: ((symbol: String, targetPrice: Double, direction: String) -> Unit)? =
    null,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val mutableBanner = MutableStateFlow<TriggeredAlertBanner?>(null)
  val latestBanner: StateFlow<TriggeredAlertBanner?> = mutableBanner.asStateFlow()

  private val firedIds = mutableSetOf<String>()
  private var bannerClearJob: Job? = null
  private var alertCounter = 0L

  fun dismissBanner() {
    bannerClearJob?.cancel()
    mutableBanner.value = null
  }

  suspend fun createAlert(
    marketId: String,
    symbol: String,
    targetPrice: Double,
    currentMarkPrice: Double,
    notifyRoom: Boolean,
    roomId: String?,
  ): PriceAlertEntity {
    val now = Clock.System.now().toEpochMilliseconds()
    val direction = if (targetPrice >= currentMarkPrice) "ABOVE" else "BELOW"
    val entity =
      PriceAlertEntity(
        id = "alert_${now}_${++alertCounter}",
        marketId = marketId,
        symbol = symbol,
        targetPrice = targetPrice,
        direction = direction,
        notifyRoom = notifyRoom,
        roomId = roomId,
        enabled = true,
        triggeredAtMs = null,
        createdAtMs = now,
      )
    alerts.upsert(entity)
    return entity
  }

  suspend fun deleteAlert(id: String) {
    firedIds.remove(id)
    alerts.delete(id)
  }

  suspend fun observe() {
    markets.catalog.collectLatest { catalog ->
      if (catalog.quotes.isEmpty()) return@collectLatest
      try {
        evaluateQuotes(catalog.quotes)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Throwable) {
        // Keep alert monitor resilient across transient DB or catalog states.
      }
    }
  }

  internal suspend fun evaluateQuotes(quotes: List<MarketQuote>) {
    val active = runSuspendCatching { alerts.activeAlerts() }.getOrNull() ?: return
    if (active.isEmpty()) return
    val quotesByMarket = quotes.associateBy { it.market.id }
    val now = Clock.System.now().toEpochMilliseconds()
    for (alert in active) {
      if (alert.id in firedIds) continue
      val quote = quotesByMarket[alert.marketId] ?: continue
      if (!shouldTriggerPriceAlert(alert.direction, alert.targetPrice, quote.markPrice)) continue
      firedIds.add(alert.id)
      alerts.markTriggered(alert.id, now)
      val dirWord = if (alert.direction.equals("ABOVE", ignoreCase = true)) "above" else "below"
      val priceText = formatPrice(alert.targetPrice)
      notifier.notifyPriceAlert(
        id = alert.id,
        title = "${alert.symbol} price alert",
        body =
          "${alert.symbol} crossed $dirWord $priceText (mark ${formatPrice(quote.markPrice)}).",
      )
      mutableBanner.value =
        TriggeredAlertBanner(
          id = alert.id,
          symbol = alert.symbol,
          targetPrice = alert.targetPrice,
          direction = alert.direction,
          triggeredAtMs = now,
        )
      bannerClearJob?.cancel()
      bannerClearJob = scope.launch {
        delay(BANNER_DURATION_MS)
        if (mutableBanner.value?.id == alert.id) {
          mutableBanner.value = null
        }
      }
      if (alert.notifyRoom) {
        onRoomAlertHit?.invoke(alert.symbol, alert.targetPrice, alert.direction.lowercase())
      }
    }
  }

  companion object {
    private const val BANNER_DURATION_MS = 6_000L
  }
}
