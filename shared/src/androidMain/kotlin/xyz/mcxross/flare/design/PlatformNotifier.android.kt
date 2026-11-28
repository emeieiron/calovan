package xyz.mcxross.flare.design

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Scale
import coil3.toBitmap
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import xyz.mcxross.flare.data.assetKey
import xyz.mcxross.flare.data.resolveAssetIconUrl
import xyz.mcxross.flare.shared.R

object AndroidPlatformNotifier : PlatformNotifier {
  const val PRICE_ALERTS_CHANNEL_ID = "flare_price_alerts"
  private const val DELIVERED_PREFS_NAME = "flare_push_delivered"
  private const val DELIVERED_IDS_KEY = "delivered_ids"
  private const val ASSET_ICONS_PREFS_NAME = "flare_push_asset_icons"
  private const val MAX_DELIVERED_IDS = 64
  private const val MAX_CACHED_ASSET_BITMAPS = 16
  private const val LARGE_ICON_SIZE_PX = 192
  private const val ICON_LOAD_TIMEOUT_MS = 2_000L
  private const val FLARE_ACCENT_COLOR = 0xFF111111.toInt()
  private const val FLARE_POSITIVE_COLOR = 0xFFC4F564.toInt()
  private const val FLARE_CANVAS_COLOR = 0xFF000000.toInt()
  private const val FLARE_BORDER_COLOR = 0xFF242424.toInt()
  private const val FULL_BLEED_BORDER_COLOR = 0x26000000
  private const val FULL_BLEED_ALPHA_THRESHOLD = 200

  private val notifyScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val bitmapCacheLock = Any()
  private val cachedAssetBitmaps =
    object : LinkedHashMap<String, Bitmap>(MAX_CACHED_ASSET_BITMAPS + 1, 0.75f, true) {
      override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean =
        size > MAX_CACHED_ASSET_BITMAPS
    }

  private var appContext: Context? = null
  private var cachedBadgeBitmap: Bitmap? = null

  fun init(context: Context) {
    val applicationContext = context.applicationContext
    appContext = applicationContext
    ensureChannel(applicationContext)
  }

  private fun ensureChannel(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager =
      context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    val channel =
      NotificationChannel(
          PRICE_ALERTS_CHANNEL_ID,
          "Price alerts",
          NotificationManager.IMPORTANCE_HIGH,
        )
        .apply {
          description = "Alerts when a watched market crosses your target price"
        }
    manager.createNotificationChannel(channel)
  }

  private fun flareBrandBadgeBitmap(): Bitmap {
    cachedBadgeBitmap?.let {
      return it
    }
    val size = 128
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val center = size / 2f
    val radius = center - 2f

    val bgPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = FLARE_CANVAS_COLOR
      }
    canvas.drawCircle(center, center, radius, bgPaint)

    val borderPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = FLARE_BORDER_COLOR
        strokeWidth = 2f
      }
    canvas.drawCircle(center, center, radius - 1f, borderPaint)

    val scale = size / 108f
    val barPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = FLARE_POSITIVE_COLOR
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 6.2f * scale
      }
    canvas.drawLine(33.48f * scale, 71.82f * scale, 46.44f * scale, 46.98f * scale, barPaint)
    canvas.drawLine(47.52f * scale, 71.82f * scale, 60.48f * scale, 41.58f * scale, barPaint)
    canvas.drawLine(61.56f * scale, 71.82f * scale, 74.52f * scale, 36.18f * scale, barPaint)

    cachedBadgeBitmap = bitmap
    return bitmap
  }

  private fun readDeliveredIds(context: Context): List<String> {
    val prefs = context.getSharedPreferences(DELIVERED_PREFS_NAME, Context.MODE_PRIVATE)
    val raw = prefs.getString(DELIVERED_IDS_KEY, null).orEmpty()
    if (raw.isEmpty()) return emptyList()
    return raw.split('\n').filter { it.isNotEmpty() }
  }

  private fun markDelivered(context: Context, id: String) {
    if (id.isEmpty()) return
    val updated =
      (readDeliveredIds(context).filterNot { it == id } + id).takeLast(MAX_DELIVERED_IDS)
    context
      .getSharedPreferences(DELIVERED_PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .putString(DELIVERED_IDS_KEY, updated.joinToString("\n"))
      .apply()
  }

  override fun wasDelivered(id: String): Boolean {
    val context = appContext ?: return false
    if (id in readDeliveredIds(context)) return true
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      if (manager != null && manager.activeNotifications.any { it.tag == id }) {
        return true
      }
    }
    return false
  }

  override fun cacheAssetIcons(icons: Map<String, Pair<String, String?>>) {
    val context = appContext ?: return
    if (icons.isEmpty()) return
    val prefs = context.getSharedPreferences(ASSET_ICONS_PREFS_NAME, Context.MODE_PRIVATE)
    prefs
      .edit()
      .apply {
        for ((rawSymbol, entry) in icons) {
          val key = assetKey(rawSymbol)
          if (key.isEmpty()) continue
          val url = resolveAssetIconUrl(entry.first) ?: continue
          val sha256 = entry.second?.trim().orEmpty()
          putString(key, "$url\n$sha256")
        }
      }
      .apply()
  }

  private fun lookupCachedAssetIcon(context: Context, symbol: String): Pair<String, String?>? {
    val key = assetKey(symbol)
    if (key.isEmpty()) return null
    val raw =
      context
        .getSharedPreferences(ASSET_ICONS_PREFS_NAME, Context.MODE_PRIVATE)
        .getString(key, null) ?: return null
    val parts = raw.split('\n', limit = 2)
    val url = resolveAssetIconUrl(parts.firstOrNull()) ?: return null
    val sha256 = parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    return url to sha256
  }

  private fun isFullBleedCircle(bitmap: Bitmap): Boolean {
    val w = bitmap.width
    val h = bitmap.height
    if (w < 8 || h < 8) return false
    val cx = w / 2f
    val cy = h / 2f
    val minDim = min(w, h).toFloat()
    if (Color.alpha(bitmap.getPixel(cx.toInt(), cy.toInt())) < FULL_BLEED_ALPHA_THRESHOLD) {
      return false
    }
    for (ringFactor in floatArrayOf(0.20f, 0.45f)) {
      val radius = ringFactor * minDim
      for (step in 0 until 8) {
        val angle = Math.toRadians(step * 45.0)
        val x = (cx + radius * cos(angle)).toInt().coerceIn(0, w - 1)
        val y = (cy + radius * sin(angle)).toInt().coerceIn(0, h - 1)
        if (Color.alpha(bitmap.getPixel(x, y)) < FULL_BLEED_ALPHA_THRESHOLD) {
          return false
        }
      }
    }
    return true
  }

  internal fun composeAssetNotificationBitmap(source: Bitmap): Bitmap? {
    if (source.width <= 0 || source.height <= 0) return null
    val readable =
      if (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && source.config == Bitmap.Config.HARDWARE
      ) {
        source.copy(Bitmap.Config.ARGB_8888, false) ?: return null
      } else {
        source
      }
    val size = LARGE_ICON_SIZE_PX
    val sizeF = size.toFloat()
    val center = sizeF / 2f
    val radius = center - 1f
    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val fullBleed = isFullBleedCircle(readable)

    val clipPath = Path().apply { addCircle(center, center, radius, Path.Direction.CW) }
    canvas.save()
    canvas.clipPath(clipPath)
    canvas.drawColor(FLARE_ACCENT_COLOR)

    val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val srcW = readable.width.toFloat()
    val srcH = readable.height.toFloat()
    if (fullBleed) {
      val scale = max(sizeF / srcW, sizeF / srcH)
      val dstW = srcW * scale
      val dstH = srcH * scale
      val dst =
        RectF(center - dstW / 2f, center - dstH / 2f, center + dstW / 2f, center + dstH / 2f)
      canvas.drawBitmap(readable, null, dst, bitmapPaint)
    } else {
      val inner = sizeF * 0.64f
      val scale = min(inner / srcW, inner / srcH)
      val dstW = srcW * scale
      val dstH = srcH * scale
      val dst =
        RectF(center - dstW / 2f, center - dstH / 2f, center + dstW / 2f, center + dstH / 2f)
      canvas.drawBitmap(readable, null, dst, bitmapPaint)
    }
    canvas.restore()

    val borderPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = if (fullBleed) FULL_BLEED_BORDER_COLOR else FLARE_BORDER_COLOR
        strokeWidth = if (fullBleed) 1.5f else 2f
      }
    canvas.drawCircle(center, center, radius - 0.75f, borderPaint)
    return out
  }

  private fun assetMonogramBadgeBitmap(symbol: String): Bitmap {
    val label = symbol.trim().uppercase().take(4)
    val size = LARGE_ICON_SIZE_PX
    val sizeF = size.toFloat()
    val center = sizeF / 2f
    val radius = center - 2f
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val bgPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = FLARE_ACCENT_COLOR
      }
    canvas.drawCircle(center, center, radius, bgPaint)

    val borderPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = FLARE_BORDER_COLOR
        strokeWidth = 2f
      }
    canvas.drawCircle(center, center, radius - 1f, borderPaint)

    val textPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        textSize = if (label.length <= 3) sizeF * 0.30f else sizeF * 0.24f
      }
    val metrics = textPaint.fontMetrics
    val baseline = center - (metrics.ascent + metrics.descent) / 2f
    canvas.drawText(label, center, baseline, textPaint)
    return bitmap
  }

  private suspend fun resolveLargeIconBitmap(
    context: Context,
    symbol: String?,
    iconUrl: String?,
    iconSha256: String?,
  ): Bitmap {
    val cleanSymbol = symbol?.trim()?.takeIf { it.isNotEmpty() }
    val cleanUrl = resolveAssetIconUrl(iconUrl)
    val (resolvedUrl, resolvedSha256) =
      if (cleanUrl != null) {
        cleanUrl to iconSha256?.trim()?.takeIf { it.isNotEmpty() }
      } else if (cleanSymbol != null) {
        val cached = lookupCachedAssetIcon(context, cleanSymbol)
        (cached?.first to cached?.second)
      } else {
        null to null
      }

    if (resolvedUrl != null) {
      val memKey = "${cleanSymbol.orEmpty()}|$resolvedUrl|${resolvedSha256.orEmpty()}"
      synchronized(bitmapCacheLock) { cachedAssetBitmaps[memKey] }
        ?.let {
          return it
        }
      val loaded =
        withTimeoutOrNull(ICON_LOAD_TIMEOUT_MS) {
          runCatching {
            val cacheKey = resolvedSha256?.let { "$resolvedUrl#sha256=$it" }
            val request =
              ImageRequest.Builder(context)
                .data(resolvedUrl)
                .size(LARGE_ICON_SIZE_PX, LARGE_ICON_SIZE_PX)
                .scale(Scale.FIT)
                .allowHardware(false)
                .apply {
                  if (cacheKey != null) {
                    memoryCacheKey(cacheKey)
                    diskCacheKey(cacheKey)
                    extras[AssetSha256ExtraKey] = resolvedSha256
                  }
                }
                .build()
            val result = SingletonImageLoader.get(context).execute(request)
            val rawBitmap = (result as? SuccessResult)?.image?.toBitmap() ?: return@runCatching null
            composeAssetNotificationBitmap(rawBitmap)
          }
            .getOrNull()
        }
      if (loaded != null) {
        synchronized(bitmapCacheLock) { cachedAssetBitmaps[memKey] = loaded }
        return loaded
      }
    }

    return if (cleanSymbol != null) {
      assetMonogramBadgeBitmap(cleanSymbol)
    } else {
      flareBrandBadgeBitmap()
    }
  }

  override fun notifyPriceAlert(
    id: String,
    title: String,
    body: String,
    symbol: String?,
    iconUrl: String?,
    iconSha256: String?,
  ) {
    val context = appContext ?: return
    if (
      Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED
    ) {
      return
    }
    ensureChannel(context)
    val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
    val contentIntent = launchIntent?.let {
      it.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
      PendingIntent.getActivity(
        context,
        id.hashCode(),
        it,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    }

    val postNotification: (Bitmap) -> Unit = { largeIcon ->
      val notification =
        NotificationCompat.Builder(context, PRICE_ALERTS_CHANNEL_ID)
          .setSmallIcon(R.drawable.ic_stat_flare)
          .setColor(FLARE_ACCENT_COLOR)
          .setLargeIcon(largeIcon)
          .setSubText("Price alert")
          .setContentTitle(title)
          .setContentText(body)
          .setStyle(NotificationCompat.BigTextStyle().bigText(body))
          .setCategory(NotificationCompat.CATEGORY_STATUS)
          .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
          .setShowWhen(true)
          .setPriority(NotificationCompat.PRIORITY_HIGH)
          .setOnlyAlertOnce(true)
          .setAutoCancel(true)
          .apply { if (contentIntent != null) setContentIntent(contentIntent) }
          .build()
      runCatching { NotificationManagerCompat.from(context).notify(id, 0, notification) }
        .onSuccess { markDelivered(context, id) }
    }

    if (Looper.myLooper() == Looper.getMainLooper()) {
      notifyScope.launch {
        val largeIcon = resolveLargeIconBitmap(context, symbol, iconUrl, iconSha256)
        postNotification(largeIcon)
      }
    } else {
      val largeIcon =
        runBlocking(Dispatchers.IO) { resolveLargeIconBitmap(context, symbol, iconUrl, iconSha256) }
      postNotification(largeIcon)
    }
  }
}

actual fun createPlatformNotifier(): PlatformNotifier = AndroidPlatformNotifier

@Composable
actual fun rememberNotificationPermissionRequester(): () -> Unit {
  val context = LocalContext.current
  val launcher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }
  return remember(context, launcher) {
    {
      if (
        Build.VERSION.SDK_INT >= 33 &&
          ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
      ) {
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
      }
    }
  }
}
