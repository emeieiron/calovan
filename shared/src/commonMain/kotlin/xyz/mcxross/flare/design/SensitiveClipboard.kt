package xyz.mcxross.flare.design

import androidx.compose.runtime.Composable

internal const val DEFAULT_SECRET_CLIPBOARD_TTL_MS = 60_000L

/**
 * Clipboard helper tailored for secrets: marks copies sensitive/local-only where supported and
 * clears them after a short TTL without keeping plaintext copies in process memory.
 */
interface SensitiveClipboard {
  fun copy(label: String, secret: String, ttlMs: Long = DEFAULT_SECRET_CLIPBOARD_TTL_MS)

  fun clear()
}

@Composable expect fun rememberSensitiveClipboard(): SensitiveClipboard
