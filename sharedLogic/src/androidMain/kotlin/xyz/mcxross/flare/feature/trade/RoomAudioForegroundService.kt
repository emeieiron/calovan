package xyz.mcxross.flare.feature.trade

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.mcxross.flare.data.MarketQuote
import xyz.mcxross.flare.design.AndroidPlatformNotifier

/**
 * Keeps an active Flare collaborative trading room alive across background transitions on Android
 * and drives its **Live Update** (Android 16/17 promoted ongoing notification + status-bar chip)
 * with live market prices, synced position ROE, callouts, voice controls, and one-tap Leave.
 */
class RoomAudioForegroundService : Service() {
  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    runningInstance = this
    RoomLiveUpdateNotificationFactory.ensureChannel(this)
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_TOGGLE_MIC -> {
        onToggleMic?.invoke()
        return START_NOT_STICKY
      }
      ACTION_LEAVE_ROOM -> {
        clearCachedSession()
        onLeaveRoom?.invoke()
        stopForegroundAndSelf()
        return START_NOT_STICKY
      }
      ACTION_STOP -> {
        clearCachedSession()
        stopForegroundAndSelf()
        return START_NOT_STICKY
      }
    }

    val snapshot = pendingSnapshot ?: fallbackSnapshotFromIntent(intent)
    val hasMicPermission =
      intent?.getBooleanExtra(EXTRA_HAS_MIC, pendingHasMicPermission) ?: pendingHasMicPermission
    val largeIcon =
      cachedLargeIconForSymbol(snapshot.marketSymbol)
        ?: AndroidPlatformNotifier.peekCachedAssetBadge(this, snapshot.marketSymbol)
    updateForegroundNotification(snapshot, hasMicPermission, largeIcon)
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    if (runningInstance === this) {
      runningInstance = null
    }
    super.onDestroy()
  }

  internal fun updateForegroundNotification(
    snapshot: RoomLiveUpdateSnapshot,
    hasMicPermission: Boolean,
    largeIcon: Bitmap?,
  ) {
    RoomLiveUpdateNotificationFactory.ensureChannel(this)
    val notification = RoomLiveUpdateNotificationFactory.build(this, snapshot, largeIcon)
    val wantMicrophone = hasMicPermission && snapshot.voiceConnected
    val preferredType =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        if (wantMicrophone) {
          ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
          ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        }
      } else {
        0
      }

    val started = runCatching {
      ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, preferredType)
    }
      .isSuccess

    if (!started && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wantMicrophone) {
      // Android 14+ may disallow adding MICROPHONE type when transitioning while backgrounded;
      // fall back cleanly to MEDIA_PLAYBACK so the Live Update keeps running uninterrupted.
      runCatching {
        ServiceCompat.startForeground(
          this,
          NOTIFICATION_ID,
          notification,
          ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
      }
    }
  }

  private fun stopForegroundAndSelf() {
    runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
    runCatching { NotificationManagerCompat.from(this).cancel(NOTIFICATION_ID) }
    stopSelf()
  }

  private fun fallbackSnapshotFromIntent(intent: Intent?): RoomLiveUpdateSnapshot {
    val nowEpoch = System.currentTimeMillis()
    val nowElapsed = SystemClock.elapsedRealtime()
    val symbol = intent?.getStringExtra(EXTRA_SYMBOL).orEmpty().ifBlank { "BTC" }
    val roomId = intent?.getStringExtra(EXTRA_ROOM_ID).orEmpty().ifBlank { "ROOM" }
    val venueId = intent?.getStringExtra(EXTRA_VENUE_ID).orEmpty()
    val venueName = intent?.getStringExtra(EXTRA_VENUE_NAME).orEmpty().ifBlank { "Flare" }
    val count = intent?.getIntExtra(EXTRA_COUNT, 1) ?: 1
    val micMuted = intent?.getBooleanExtra(EXTRA_MUTED, true) ?: true
    return RoomLiveUpdateSnapshot(
      roomId = roomId,
      venueId = venueId,
      venueName = venueName,
      marketSymbol = symbol,
      marketId = intent?.getStringExtra(EXTRA_MARKET_ID),
      startedAtEpochMs = nowEpoch,
      startedAtElapsedRealtimeMs = nowElapsed,
      markPrice = null,
      markPriceText = "",
      compactPriceText = "",
      changePercent24h = null,
      connected = true,
      participantCount = count.coerceAtLeast(1),
      activeSpeakerName = null,
      activeSpeakerIsSelf = false,
      micMuted = micMuted,
      voiceConnected = true,
      unmutedCount = if (micMuted) 0 else 1,
      selfPositionLabel = null,
      selfPositionRoePercent = null,
      calloutHeadline = null,
      calloutIsPositive = null,
    )
  }

  companion object {
    const val CHANNEL_ID = RoomLiveUpdateNotificationFactory.CHANNEL_ID
    const val NOTIFICATION_ID = RoomLiveUpdateNotificationFactory.NOTIFICATION_ID
    const val ACTION_TOGGLE_MIC = "xyz.mcxross.flare.ACTION_TOGGLE_ROOM_MIC"
    const val ACTION_LEAVE_ROOM = "xyz.mcxross.flare.ACTION_LEAVE_ROOM"
    const val ACTION_STOP = "xyz.mcxross.flare.ACTION_STOP_ROOM_AUDIO"

    private const val EXTRA_ROOM_ID = "room_id"
    private const val EXTRA_VENUE_ID = "venue_id"
    private const val EXTRA_VENUE_NAME = "venue_name"
    private const val EXTRA_SYMBOL = "symbol"
    private const val EXTRA_MARKET_ID = "market_id"
    private const val EXTRA_COUNT = "count"
    private const val EXTRA_MUTED = "muted"
    private const val EXTRA_HAS_MIC = "has_mic"

    /** Coalesces pure price/ROE tick updates while flushing structural room events immediately. */
    private const val PRICE_TICK_COALESCE_MS = 2_000L

    var onToggleMic: (() -> Unit)? = null
    var onLeaveRoom: (() -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val iconScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var runningInstance: RoomAudioForegroundService? = null
    @Volatile private var pendingSnapshot: RoomLiveUpdateSnapshot? = null
    @Volatile private var pendingHasMicPermission: Boolean = false
    @Volatile private var activeRoomId: String? = null
    @Volatile private var roomStartedAtEpochMs: Long = 0L
    @Volatile private var roomStartedAtElapsedMs: Long = 0L
    @Volatile private var lastPostedSnapshot: RoomLiveUpdateSnapshot? = null
    @Volatile private var lastPostedAtElapsedMs: Long = 0L
    @Volatile private var cachedIconSymbol: String? = null
    @Volatile private var cachedIconBitmap: Bitmap? = null
    private var coalescedUpdateJob: Job? = null
    private var iconFetchJob: Job? = null

    fun syncRoom(
      context: Context,
      room: TradeRoomState?,
      venueId: String,
      venueName: String,
      quote: MarketQuote?,
      hasMicPermission: Boolean,
    ) {
      val appContext = context.applicationContext
      if (room == null) {
        stop(appContext)
        return
      }

      val nowEpoch = System.currentTimeMillis()
      val nowElapsed = SystemClock.elapsedRealtime()
      if (activeRoomId != room.roomId) {
        activeRoomId = room.roomId
        roomStartedAtEpochMs = nowEpoch
        roomStartedAtElapsedMs = nowElapsed
        lastPostedSnapshot = null
        lastPostedAtElapsedMs = 0L
      }

      val snapshot =
        RoomLiveUpdateFormatter.fromRoom(
          room = room,
          venueId = venueId,
          venueName = venueName,
          quote = quote,
          startedAtEpochMs = roomStartedAtEpochMs,
          startedAtElapsedRealtimeMs = roomStartedAtElapsedMs,
        )

      pendingSnapshot = snapshot
      pendingHasMicPermission = hasMicPermission

      val previous = lastPostedSnapshot
      if (previous == snapshot) {
        return
      }

      val isStructuralChange =
        previous == null || previous.structuralKey() != snapshot.structuralKey()
      val elapsedSinceLast = nowElapsed - lastPostedAtElapsedMs
      if (isStructuralChange || elapsedSinceLast >= PRICE_TICK_COALESCE_MS) {
        coalescedUpdateJob?.cancel()
        coalescedUpdateJob = null
        flushNow(appContext, snapshot, hasMicPermission)
      } else if (coalescedUpdateJob?.isActive != true) {
        val delayMs = (PRICE_TICK_COALESCE_MS - elapsedSinceLast).coerceAtLeast(100L)
        coalescedUpdateJob = scope.launch {
          delay(delayMs)
          val latest = pendingSnapshot ?: return@launch
          if (activeRoomId != latest.roomId) return@launch
          flushNow(appContext, latest, pendingHasMicPermission)
        }
      }
    }

    fun stop(context: Context) {
      val appContext = context.applicationContext
      clearCachedSession()
      runCatching {
        appContext.stopService(Intent(appContext, RoomAudioForegroundService::class.java))
      }
      runCatching { NotificationManagerCompat.from(appContext).cancel(NOTIFICATION_ID) }
    }

    private fun clearCachedSession() {
      coalescedUpdateJob?.cancel()
      coalescedUpdateJob = null
      iconFetchJob?.cancel()
      iconFetchJob = null
      activeRoomId = null
      pendingSnapshot = null
      lastPostedSnapshot = null
      lastPostedAtElapsedMs = 0L
      roomStartedAtEpochMs = 0L
      roomStartedAtElapsedMs = 0L
    }

    private fun cachedLargeIconForSymbol(symbol: String): Bitmap? =
      if (cachedIconSymbol.equals(symbol, ignoreCase = true)) cachedIconBitmap else null

    private fun flushNow(
      appContext: Context,
      snapshot: RoomLiveUpdateSnapshot,
      hasMicPermission: Boolean,
    ) {
      lastPostedSnapshot = snapshot
      lastPostedAtElapsedMs = SystemClock.elapsedRealtime()
      val largeIcon =
        cachedLargeIconForSymbol(snapshot.marketSymbol)
          ?: AndroidPlatformNotifier.peekCachedAssetBadge(appContext, snapshot.marketSymbol)

      if (!cachedIconSymbol.equals(snapshot.marketSymbol, ignoreCase = true)) {
        val targetSymbol = snapshot.marketSymbol
        iconFetchJob?.cancel()
        iconFetchJob = iconScope.launch {
          val loaded = AndroidPlatformNotifier.resolveAssetBadge(appContext, targetSymbol)
          cachedIconSymbol = targetSymbol
          cachedIconBitmap = loaded
          val latest = pendingSnapshot
          if (latest != null && latest.marketSymbol.equals(targetSymbol, ignoreCase = true)) {
            scope.launch {
              deliverNotification(appContext, latest, pendingHasMicPermission, loaded)
            }
          }
        }
      }

      deliverNotification(appContext, snapshot, hasMicPermission, largeIcon)
    }

    private fun deliverNotification(
      appContext: Context,
      snapshot: RoomLiveUpdateSnapshot,
      hasMicPermission: Boolean,
      largeIcon: Bitmap?,
    ) {
      val running = runningInstance
      if (running != null) {
        running.updateForegroundNotification(snapshot, hasMicPermission, largeIcon)
        return
      }

      val intent =
        Intent(appContext, RoomAudioForegroundService::class.java)
          .putExtra(EXTRA_ROOM_ID, snapshot.roomId)
          .putExtra(EXTRA_VENUE_ID, snapshot.venueId)
          .putExtra(EXTRA_VENUE_NAME, snapshot.venueName)
          .putExtra(EXTRA_SYMBOL, snapshot.marketSymbol)
          .putExtra(EXTRA_MARKET_ID, snapshot.marketId)
          .putExtra(EXTRA_COUNT, snapshot.participantCount)
          .putExtra(EXTRA_MUTED, snapshot.micMuted)
          .putExtra(EXTRA_HAS_MIC, hasMicPermission)

      val started = runCatching {
        ContextCompat.startForegroundService(appContext, intent)
      }
        .isSuccess
      if (!started) {
        // Fallback when foreground service start is restricted: post promoted notification
        // directly.
        if (
          Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) ==
              PackageManager.PERMISSION_GRANTED
        ) {
          RoomLiveUpdateNotificationFactory.ensureChannel(appContext)
          val notification =
            RoomLiveUpdateNotificationFactory.build(appContext, snapshot, largeIcon)
          runCatching {
            NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID, notification)
          }
        }
      }
    }
  }
}
