package xyz.mcxross.flare.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.UIKit.UIPasteboard
import platform.UIKit.UIPasteboardOptionExpirationDate
import platform.UIKit.UIPasteboardOptionLocalOnly

private class IosSensitiveClipboard : SensitiveClipboard {
  private var lastChangeCount: Long? = null

  override fun copy(label: String, secret: String, ttlMs: Long) {
    val pasteboard = UIPasteboard.generalPasteboard
    val expiresAt = NSDate.dateWithTimeIntervalSinceNow(ttlMs.coerceAtLeast(1_000L) / 1000.0)
    pasteboard.setItems(
      items = listOf(mapOf<Any?, Any?>("public.utf8-plain-text" to secret)),
      options =
        mapOf<Any?, Any?>(
          UIPasteboardOptionLocalOnly to true,
          UIPasteboardOptionExpirationDate to expiresAt,
        ),
    )
    lastChangeCount = pasteboard.changeCount
  }

  override fun clear() {
    val expectedChangeCount = lastChangeCount ?: return
    val pasteboard = UIPasteboard.generalPasteboard
    if (pasteboard.changeCount == expectedChangeCount) {
      pasteboard.items = emptyList<Any>()
    }
    lastChangeCount = null
  }
}

@Composable
actual fun rememberSensitiveClipboard(): SensitiveClipboard = remember { IosSensitiveClipboard() }
