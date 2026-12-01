package xyz.mcxross.flare.data

import kotlin.math.abs
import kotlin.math.max
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.design.PlatformNotifier
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.PriceAlertDao
import xyz.mcxross.flare.store.PriceAlertEntity

data class TriggeredAlertBanner(
  val id: String,
  val symbol: String,
  val targetPrice: Double,
  val direction: String,
  val triggeredAtMs: Long,
)

sealed interface CreatePriceAlertResult {
  data class Created(val alert: PriceAlertEntity) : CreatePriceAlertResult

  data class LimitReached(val maxActiveAlerts: Int, val message: String) : CreatePriceAlertResult

  data class Duplicate(val existingPrice: Double, val message: String) : CreatePriceAlertResult

  data class RateLimited(val message: String) : CreatePriceAlertResult
}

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
  private val remoteSync: PriceAlertRemoteSync? = null,
  private val tokenProvider: PushTokenProvider? = null,
  private val venueDisplayName: String? = null,
  private val preferences: AppPreferences? = null,
  private val assetCatalog: AssetCatalogRepository? = null,
  initialLimits: AlertPolicyLimits = AlertPolicyLimits(),
  dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
  private val scope = CoroutineScope(SupervisorJob() + dispatcher)
  private val mutableBanner = MutableStateFlow<TriggeredAlertBanner?>(null)
  val latestBanner: StateFlow<TriggeredAlertBanner?> = mutableBanner.asStateFlow()

  private val mutableLimits = MutableStateFlow(initialLimits)
  val limits: StateFlow<AlertPolicyLimits> = mutableLimits.asStateFlow()

  private val firedIds = mutableSetOf<String>()
  private var bannerClearJob: Job? = null
  private var alertCounter = 0L

  fun dismissBanner() {
    bannerClearJob?.cancel()
    mutableBanner.value = null
  }

  suspend fun refreshLimits() {
    preferences?.let { prefs ->
      runSuspendCatching { prefs.cachedMaxActiveAlerts() }
        .getOrNull()
        ?.let { cached ->
          mutableLimits.value = mutableLimits.value.copy(maxActiveAlerts = cached)
        }
    }
    val remote = runSuspendCatching { remoteSync?.fetchLimits() }.getOrNull() ?: return
    mutableLimits.value = remote
  }

  suspend fun createAlert(
    marketId: String,
    symbol: String,
    targetPrice: Double,
    currentMarkPrice: Double,
    notifyRoom: Boolean,
    roomId: String?,
  ): CreatePriceAlertResult {
    val active = alerts.activeAlerts()
    val currentLimits = mutableLimits.value
    if (active.size >= currentLimits.maxActiveAlerts) {
      val maxAllowed = currentLimits.maxActiveAlerts
      return CreatePriceAlertResult.LimitReached(
        maxActiveAlerts = maxAllowed,
        message =
          "You can keep up to $maxAllowed active alerts at a time. Remove one to add another.",
      )
    }

    val direction = if (targetPrice >= currentMarkPrice) "ABOVE" else "BELOW"
    val toleranceBps = currentLimits.duplicateToleranceBps
    if (toleranceBps > 0) {
      val duplicate = active.firstOrNull { existing ->
        existing.marketId == marketId &&
          existing.direction.equals(direction, ignoreCase = true) &&
          existing.targetPrice > 0.0 &&
          abs(existing.targetPrice - targetPrice) / max(existing.targetPrice, targetPrice) <=
            toleranceBps / 10_000.0
      }
      if (duplicate != null) {
        return CreatePriceAlertResult.Duplicate(
          existingPrice = duplicate.targetPrice,
          message =
            "You already have an active alert near ${formatAlertPrice(duplicate.targetPrice)}.",
        )
      }
    }

    val now = Clock.System.now().toEpochMilliseconds()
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
    assetCatalog?.assetFor(symbol)?.iconUrl?.let { iconUrl ->
      val meta = assetCatalog.assetFor(symbol)
      notifier.cacheAssetIcons(mapOf(assetKey(symbol) to (iconUrl to meta?.sha256)))
    }

    val syncOutcome = runSuspendCatching { remoteSync?.syncAlert(entity) }.getOrNull()
    when (syncOutcome) {
      is RemoteAlertSyncResult.Accepted -> {
        syncOutcome.limits?.let { mutableLimits.value = it }
        return CreatePriceAlertResult.Created(entity)
      }
      is RemoteAlertSyncResult.LimitReached -> {
        mutableLimits.value =
          mutableLimits.value.copy(maxActiveAlerts = syncOutcome.maxActiveAlerts)
        runSuspendCatching { preferences?.setCachedMaxActiveAlerts(syncOutcome.maxActiveAlerts) }
        alerts.delete(entity.id)
        return CreatePriceAlertResult.LimitReached(
          maxActiveAlerts = syncOutcome.maxActiveAlerts,
          message = syncOutcome.message,
        )
      }
      is RemoteAlertSyncResult.Duplicate -> {
        alerts.delete(entity.id)
        return CreatePriceAlertResult.Duplicate(
          existingPrice = targetPrice,
          message = syncOutcome.message,
        )
      }
      is RemoteAlertSyncResult.RateLimited -> {
        alerts.delete(entity.id)
        return CreatePriceAlertResult.RateLimited(syncOutcome.message)
      }
      RemoteAlertSyncResult.SkippedOrOffline,
      null -> {
        return CreatePriceAlertResult.Created(entity)
      }
    }
  }

  suspend fun deleteAlert(id: String) {
    firedIds.remove(id)
    alerts.delete(id)
    scope.launch { runSuspendCatching { remoteSync?.deleteAlert(id) } }
  }

  /** Pushes all currently enabled local alerts for this venue against a refreshed FCM token. */
  suspend fun syncRemoteAlerts(fcmToken: String) {
    val active = runSuspendCatching { alerts.activeAlerts() }.getOrNull().orEmpty()
    if (active.isEmpty()) return
    val updatedLimits = runSuspendCatching { remoteSync?.syncAll(active, fcmToken) }.getOrNull()
    if (updatedLimits != null) {
      mutableLimits.value = updatedLimits
    }
  }

  suspend fun observe() {
    coroutineScope {
      launch { refreshLimits() }
      assetCatalog?.let { catalog ->
        launch {
          catalog.assets.collectLatest { metadataByKey ->
            val icons =
              metadataByKey.values
                .mapNotNull { meta ->
                  val url = meta.iconUrl ?: return@mapNotNull null
                  assetKey(meta.symbol) to (url to meta.sha256)
                }
                .toMap()
            if (icons.isNotEmpty()) {
              notifier.cacheAssetIcons(icons)
            }
          }
        }
      }
      launch {
        runSuspendCatching { tokenProvider?.refreshToken() }
        tokenProvider?.token?.filterNotNull()?.collectLatest { fcmToken ->
          val active = runSuspendCatching { alerts.activeAlerts() }.getOrNull().orEmpty()
          if (active.isNotEmpty()) {
            val updatedLimits = runSuspendCatching {
              remoteSync?.syncAll(active, fcmToken)
            }
              .getOrNull()
            if (updatedLimits != null) {
              mutableLimits.value = updatedLimits
            }
          }
        }
      }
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
      scope.launch { runSuspendCatching { remoteSync?.deleteAlert(alert.id) } }
      val dirTitle = if (alert.direction.equals("ABOVE", ignoreCase = true)) "Above" else "Below"
      val targetText = formatAlertPrice(alert.targetPrice)
      val markText = formatAlertPrice(quote.markPrice)
      val venueSuffix =
        venueDisplayName?.trim()?.takeIf { it.isNotEmpty() }?.let { " on $it" }.orEmpty()
      if (!notifier.wasDelivered(alert.id)) {
        val assetMeta = assetCatalog?.assetFor(alert.symbol)
        notifier.notifyPriceAlert(
          id = alert.id,
          title = "${alert.symbol} · $dirTitle $targetText",
          body = "Mark hit $markText$venueSuffix",
          symbol = alert.symbol,
          iconUrl = assetMeta?.iconUrl,
          iconSha256 = assetMeta?.sha256,
        )
      }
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

    private fun formatAlertPrice(price: Double): String =
      when {
        !price.isFinite() || price <= 0.0 -> "—"
        price >= 10.0 -> formatBalance(price)
        else -> formatPrice(price).trimEnd('0').trimEnd('.')
      }
  }
}
