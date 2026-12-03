package xyz.mcxross.flare.design

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.util.concurrent.atomic.AtomicLong

internal const val DEFAULT_SECRET_CLIPBOARD_TTL_MS = 60_000L

/**
 * Clipboard helper tailored for secrets: marks copies sensitive/local-only where supported and
 * clears them after a short TTL without keeping plaintext copies in process memory.
 */
interface SensitiveClipboard {
  fun copy(label: String, secret: String, ttlMs: Long = DEFAULT_SECRET_CLIPBOARD_TTL_MS)

  fun clear()
}

private const val ANDROID_IS_SENSITIVE_EXTRA = "android.content.extra.IS_SENSITIVE"
private const val CLIP_TOKEN_KEY = "xyz.mcxross.flare.clipboard_token"

private class AndroidSensitiveClipboard(private val appContext: Context) : SensitiveClipboard {
  private val handler = Handler(Looper.getMainLooper())
  private val counter = AtomicLong(0L)
  private var activeToken: String? = null
  private var pendingClear: Runnable? = null

  override fun copy(label: String, secret: String, ttlMs: Long) {
    val clipboard =
      appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val token = "${SystemClock.elapsedRealtimeNanos()}-${counter.incrementAndGet()}"
    val clip =
      ClipData.newPlainText(label, secret).apply {
        description.extras =
          PersistableBundle().apply {
            putBoolean(ANDROID_IS_SENSITIVE_EXTRA, true)
            putString(CLIP_TOKEN_KEY, token)
          }
      }
    clipboard.setPrimaryClip(clip)
    pendingClear?.let(handler::removeCallbacks)
    activeToken = token
    val clearTask = Runnable { clearIfMatches(token) }
    pendingClear = clearTask
    handler.postDelayed(clearTask, ttlMs.coerceAtLeast(1_000L))
  }

  override fun clear() {
    pendingClear?.let(handler::removeCallbacks)
    pendingClear = null
    val token = activeToken ?: return
    activeToken = null
    clearIfMatches(token)
  }

  private fun clearIfMatches(token: String) {
    if (activeToken == token) {
      activeToken = null
      pendingClear = null
    }
    val clipboard =
      appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val currentToken = clipboard.primaryClipDescription?.extras?.getString(CLIP_TOKEN_KEY)
    if (currentToken != token) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      clipboard.clearPrimaryClip()
    } else {
      clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
    }
  }
}

@Composable
fun rememberSensitiveClipboard(): SensitiveClipboard {
  val appContext = LocalContext.current.applicationContext
  return remember(appContext) { AndroidSensitiveClipboard(appContext) }
}
