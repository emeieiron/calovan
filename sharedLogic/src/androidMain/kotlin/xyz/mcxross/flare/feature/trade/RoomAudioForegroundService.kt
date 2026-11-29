package xyz.mcxross.flare.feature.trade

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Keeps room WebRTC voice alive across background transitions on Android with a persistent
 * low-priority notification and a one-tap Mute/Unmute action.
 */
class RoomAudioForegroundService : Service() {
  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    runningInstance = this
    ensureChannel()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_TOGGLE_MIC) {
      onToggleMic?.invoke()
      return START_NOT_STICKY
    }
    if (intent?.action == ACTION_STOP) {
      stopSelf()
      return START_NOT_STICKY
    }
    val symbol = intent?.getStringExtra(EXTRA_SYMBOL).orEmpty().ifBlank { "Live room" }
    val participantCount = intent?.getIntExtra(EXTRA_COUNT, 1) ?: 1
    val micMuted = intent?.getBooleanExtra(EXTRA_MUTED, true) ?: true
    val hasMicPermission = intent?.getBooleanExtra(EXTRA_HAS_MIC, false) ?: false
    updateNotification(symbol, participantCount, micMuted, hasMicPermission)
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    if (runningInstance === this) {
      runningInstance = null
    }
    super.onDestroy()
  }

  internal fun updateNotification(
    symbol: String,
    participantCount: Int,
    micMuted: Boolean,
    hasMicPermission: Boolean,
  ) {
    ensureChannel()
    val notification = buildNotification(symbol, participantCount, micMuted)
    val serviceType =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        if (hasMicPermission) {
          ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
          ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        }
      } else {
        0
      }
    runCatching {
      ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
    }
  }

  private fun ensureChannel() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = getSystemService(NotificationManager::class.java) ?: return
    if (manager.getNotificationChannel(CHANNEL_ID) != null) return
    val channel =
      NotificationChannel(
        CHANNEL_ID,
        "Live trading rooms",
        NotificationManager.IMPORTANCE_LOW,
      )
    manager.createNotificationChannel(channel)
  }

  private fun buildNotification(
    symbol: String,
    participantCount: Int,
    micMuted: Boolean,
  ): Notification {
    val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
    val contentIntent = launchIntent?.let { PendingIntent.getActivity(this, 0, it, flags) }
    val toggleIntent =
      PendingIntent.getService(
        this,
        1,
        Intent(this, RoomAudioForegroundService::class.java).setAction(ACTION_TOGGLE_MIC),
        flags,
      )
    val statusText = "$participantCount in room · ${if (micMuted) "Mic muted" else "Mic live"}"
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(xyz.mcxross.flare.sharedLogic.R.drawable.ic_stat_flare)
      .setColor(0xFF111111.toInt())
      .setContentTitle("$symbol · Live room")
      .setContentText(statusText)
      .setContentIntent(contentIntent)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setSilent(true)
      .addAction(0, if (micMuted) "Unmute" else "Mute", toggleIntent)
      .build()
  }

  companion object {
    const val CHANNEL_ID = "flare_live_room"
    const val NOTIFICATION_ID = 4901
    const val ACTION_TOGGLE_MIC = "xyz.mcxross.flare.ACTION_TOGGLE_ROOM_MIC"
    const val ACTION_STOP = "xyz.mcxross.flare.ACTION_STOP_ROOM_AUDIO"
    private const val EXTRA_SYMBOL = "symbol"
    private const val EXTRA_COUNT = "count"
    private const val EXTRA_MUTED = "muted"
    private const val EXTRA_HAS_MIC = "has_mic"

    var onToggleMic: (() -> Unit)? = null
    private var runningInstance: RoomAudioForegroundService? = null

    fun sync(
      context: Context,
      active: Boolean,
      symbol: String,
      participantCount: Int,
      micMuted: Boolean,
      hasMicPermission: Boolean,
    ) {
      val appContext = context.applicationContext
      if (!active) {
        appContext.stopService(Intent(appContext, RoomAudioForegroundService::class.java))
        return
      }
      val running = runningInstance
      if (running != null) {
        running.updateNotification(symbol, participantCount, micMuted, hasMicPermission)
        return
      }
      val intent =
        Intent(appContext, RoomAudioForegroundService::class.java)
          .putExtra(EXTRA_SYMBOL, symbol)
          .putExtra(EXTRA_COUNT, participantCount)
          .putExtra(EXTRA_MUTED, micMuted)
          .putExtra(EXTRA_HAS_MIC, hasMicPermission)
      runCatching { ContextCompat.startForegroundService(appContext, intent) }
    }
  }
}
