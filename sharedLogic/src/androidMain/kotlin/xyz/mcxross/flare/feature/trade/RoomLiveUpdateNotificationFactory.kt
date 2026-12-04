package xyz.mcxross.flare.feature.trade

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import xyz.mcxross.flare.sharedLogic.R

/**
 * Builds Android 16/17 **Live Update** (promoted ongoing) notifications for an active Flare
 * collaborative trading room, with graceful fallback on Android 15 and below:
 * - **API 37+ (Android 17):** Uses [NotificationCompat.MetricStyle] with up to 3 semantic live
 *   metrics (ROE / mark price, 24h delta, active speaker or live stopwatch) plus status-bar chip.
 * - **API 36 (Android 16):** Uses [NotificationCompat.BigTextStyle] promoted ongoing card with live
 *   chronometer, `setShortCriticalText` status-bar chip (<= 7 chars), and interactive voice/leave
 *   actions.
 * - **API <= 35:** Renders the same ongoing card and interactive actions cleanly in the shade.
 */
object RoomLiveUpdateNotificationFactory {
  /** Fresh channel ID using IMPORTANCE_DEFAULT (silent) so Live Update promotion is eligible. */
  const val CHANNEL_ID = "flare_live_room_updates"
  internal const val LEGACY_CHANNEL_ID = "flare_live_room"
  const val NOTIFICATION_ID = 4901

  private const val REQUEST_CONTENT = 4900
  private const val REQUEST_TOGGLE_MIC = 4901
  private const val REQUEST_LEAVE_ROOM = 4902

  /** Flare lime accent for notification chrome on standard / QPR1+ Live Updates. */
  internal const val FLARE_LIVE_ACCENT_COLOR = 0xFFC4F564.toInt()

  /** OLED charcoal surface used only on Android 16.0 builds that require `setColorized(true)`. */
  internal const val FLARE_COLORIZED_SURFACE_COLOR = 0xFF121412.toInt()

  fun ensureChannel(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    if (manager.getNotificationChannel(LEGACY_CHANNEL_ID) != null) {
      runCatching { manager.deleteNotificationChannel(LEGACY_CHANNEL_ID) }
    }
    if (manager.getNotificationChannel(CHANNEL_ID) != null) return
    val channel =
      NotificationChannel(
          CHANNEL_ID,
          "Live trading rooms",
          NotificationManager.IMPORTANCE_DEFAULT,
        )
        .apply {
          description = "Live status, price, and voice controls while you’re in a trading room"
          setSound(null, null)
          enableVibration(false)
          enableLights(false)
          setShowBadge(false)
          lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
    manager.createNotificationChannel(channel)
  }

  fun canPostPromotedUpdates(context: Context): Boolean =
    NotificationManagerCompat.from(context).canPostPromotedNotifications()

  /**
   * Opens Android's Live Updates settings screen for Flare on Android 16 QPR1+, falling back to
   * standard App Notification Settings on earlier builds.
   */
  fun createPromotionSettingsIntent(context: Context): Intent {
    if (Build.VERSION.SDK_INT >= 36) {
      val promotedIntent =
        Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
          .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      if (promotedIntent.resolveActivity(context.packageManager) != null) {
        return promotedIntent
      }
    }
    return Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
      .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  }

  fun build(
    context: Context,
    snapshot: RoomLiveUpdateSnapshot,
    largeIcon: Bitmap? = null,
    sdkInt: Int = Build.VERSION.SDK_INT,
  ): Notification {
    val primary = buildInternal(context, snapshot, largeIcon, sdkInt, colorizedForApi36Dot0 = false)
    if (
      sdkInt == 36 &&
        Build.VERSION.SDK_INT >= 36 &&
        !NotificationCompat.hasPromotableCharacteristics(primary)
    ) {
      // Android 16.0 initial builds (before QPR1 / API 36.1) evaluated `isColorizedRequested()`
      // inside `Notification.hasPromotableCharacteristics()`. Fall back to OLED charcoal colorized
      // promotion only when the host framework requires it, keeping QPR1+ and API 37 non-colorized.
      val colorized =
        buildInternal(context, snapshot, largeIcon, sdkInt, colorizedForApi36Dot0 = true)
      if (NotificationCompat.hasPromotableCharacteristics(colorized)) {
        return colorized
      }
    }
    return primary
  }

  private fun buildInternal(
    context: Context,
    snapshot: RoomLiveUpdateSnapshot,
    largeIcon: Bitmap?,
    sdkInt: Int,
    colorizedForApi36Dot0: Boolean,
  ): Notification {
    val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    val deepLinkIntent =
      Intent(Intent.ACTION_VIEW, Uri.parse(snapshot.deepLinkUri()))
        .setPackage(context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    val contentIntent = PendingIntent.getActivity(context, REQUEST_CONTENT, deepLinkIntent, flags)

    val toggleMicIntent =
      PendingIntent.getService(
        context,
        REQUEST_TOGGLE_MIC,
        Intent(context, RoomAudioForegroundService::class.java)
          .setAction(RoomAudioForegroundService.ACTION_TOGGLE_MIC),
        flags,
      )
    val leaveRoomIntent =
      PendingIntent.getService(
        context,
        REQUEST_LEAVE_ROOM,
        Intent(context, RoomAudioForegroundService::class.java)
          .setAction(RoomAudioForegroundService.ACTION_LEAVE_ROOM),
        flags,
      )

    val micAction =
      NotificationCompat.Action.Builder(
          0,
          if (snapshot.micMuted) "Unmute" else "Mute",
          toggleMicIntent,
        )
        .setEmphasisHint(
          if (!snapshot.micMuted) {
            NotificationCompat.Action.EMPHASIS_PRIMARY
          } else {
            NotificationCompat.Action.EMPHASIS_AUTO
          },
        )
        .build()
    val leaveAction =
      NotificationCompat.Action.Builder(0, "Leave", leaveRoomIntent)
        .setEmphasisHint(NotificationCompat.Action.EMPHASIS_SECONDARY)
        .build()

    val style: NotificationCompat.Style =
      if (sdkInt >= 37) {
        buildMetricStyle(snapshot)
      } else {
        NotificationCompat.BigTextStyle().bigText(RoomLiveUpdateFormatter.expandedBigText(snapshot))
      }

    return NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_flare)
      .setColor(
        if (colorizedForApi36Dot0) FLARE_COLORIZED_SURFACE_COLOR else FLARE_LIVE_ACCENT_COLOR,
      )
      .apply {
        if (colorizedForApi36Dot0) setColorized(true)
        if (largeIcon != null) setLargeIcon(largeIcon)
      }
      .setContentTitle(RoomLiveUpdateFormatter.contentTitle(snapshot))
      .setContentText(RoomLiveUpdateFormatter.collapsedSummary(snapshot))
      .setSubText(RoomLiveUpdateFormatter.subText(snapshot))
      .setShortCriticalText(snapshot.shortCriticalText)
      .setStyle(style)
      .setContentIntent(contentIntent)
      .setOngoing(true)
      .setRequestPromotedOngoing(true)
      .setOnlyAlertOnce(true)
      .setCategory(NotificationCompat.CATEGORY_STATUS)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setShowWhen(true)
      .setWhen(snapshot.startedAtEpochMs)
      .setUsesChronometer(true)
      .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
      .addAction(micAction)
      .addAction(leaveAction)
      .build()
  }

  fun buildMetricStyle(snapshot: RoomLiveUpdateSnapshot): NotificationCompat.MetricStyle {
    val style = NotificationCompat.MetricStyle()

    // Metric 0 (critical): Synced position ROE takes priority, else live mark price, else live
    // count.
    val posRoe = snapshot.selfPositionRoePercent
    if (posRoe != null) {
      style.addMetric(
        NotificationCompat.Metric(
          NotificationCompat.Metric.FixedText(RoomLiveUpdateFormatter.signedPercent(posRoe)),
          snapshot.selfPositionLabel ?: "ROE",
          semanticStyleForDelta(posRoe),
        ),
      )
      if (snapshot.compactPriceText.isNotEmpty()) {
        style.addMetric(
          NotificationCompat.Metric(
            NotificationCompat.Metric.FixedText(snapshot.compactPriceText),
            snapshot.marketSymbol,
            semanticStyleForDelta(snapshot.changePercent24h),
          ),
        )
      }
    } else if (snapshot.markPriceText.isNotEmpty()) {
      style.addMetric(
        NotificationCompat.Metric(
          NotificationCompat.Metric.FixedText(snapshot.markPriceText),
          snapshot.marketSymbol,
          semanticStyleForDelta(snapshot.changePercent24h),
        ),
      )
      snapshot.changePercent24h?.let { change ->
        style.addMetric(
          NotificationCompat.Metric(
            NotificationCompat.Metric.FixedText(RoomLiveUpdateFormatter.deltaBadge(change)),
            "24h",
            semanticStyleForDelta(change),
          ),
        )
      }
    } else {
      style.addMetric(
        NotificationCompat.Metric(
          NotificationCompat.Metric.FixedInt(snapshot.participantCount.coerceAtLeast(1)),
          if (snapshot.connected) "Live" else "Reconnecting",
          if (snapshot.connected) {
            NotificationCompat.SEMANTIC_STYLE_SAFE
          } else {
            NotificationCompat.SEMANTIC_STYLE_CAUTION
          },
        ),
      )
    }

    // Metric 2 (up to 3 total): Active speaker, or live elapsed stopwatch + headcount.
    val speaker = snapshot.activeSpeakerName
    if (speaker != null) {
      val speakerText = if (snapshot.activeSpeakerIsSelf) "You" else speaker.take(10)
      style.addMetric(
        NotificationCompat.Metric(
          NotificationCompat.Metric.FixedText(speakerText),
          "Speaking",
          NotificationCompat.SEMANTIC_STYLE_SAFE,
        ),
      )
    } else if (snapshot.startedAtElapsedRealtimeMs > 0L) {
      style.addMetric(
        NotificationCompat.Metric(
          NotificationCompat.Metric.TimeDifference.forStopwatch(
            snapshot.startedAtElapsedRealtimeMs,
            NotificationCompat.Metric.TimeDifference.FORMAT_CHRONOMETER,
          ),
          "${snapshot.participantCount} live",
          NotificationCompat.SEMANTIC_STYLE_UNSPECIFIED,
        ),
      )
    } else {
      style.addMetric(
        NotificationCompat.Metric(
          NotificationCompat.Metric.FixedInt(snapshot.participantCount.coerceAtLeast(1)),
          if (snapshot.micMuted) "Listening" else "Mic live",
          if (snapshot.micMuted) {
            NotificationCompat.SEMANTIC_STYLE_UNSPECIFIED
          } else {
            NotificationCompat.SEMANTIC_STYLE_SAFE
          },
        ),
      )
    }

    style.setCriticalMetric(0)
    return style
  }

  private fun semanticStyleForDelta(delta: Double?): Int =
    when {
      delta == null -> NotificationCompat.SEMANTIC_STYLE_UNSPECIFIED
      delta >= 0.0 -> NotificationCompat.SEMANTIC_STYLE_SAFE
      else -> NotificationCompat.SEMANTIC_STYLE_DANGER
    }
}
