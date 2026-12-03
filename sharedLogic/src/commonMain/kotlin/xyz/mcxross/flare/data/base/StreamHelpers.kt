package xyz.mcxross.flare.data.base

import kotlin.time.Clock
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Rate-limits full-snapshot recovery refreshes triggered by malformed WebSocket stream frames. */
class MalformedRecoveryThrottle(private val intervalMs: Long) {
  private var lastRecoveryAtMs: Long = 0L

  fun markRecovered(nowMs: Long = Clock.System.now().toEpochMilliseconds()) {
    lastRecoveryAtMs = nowMs
  }

  suspend fun recoverIfDue(
    nowMs: Long = Clock.System.now().toEpochMilliseconds(),
    action: suspend () -> Unit,
  ): Boolean {
    if (nowMs - lastRecoveryAtMs < intervalMs) return false
    lastRecoveryAtMs = nowMs
    action()
    return true
  }
}

/**
 * Runs [block] alongside a conflated background flusher that invokes [flush] at most once every
 * [throttleMs], ensuring the flusher is cancelled and its channel closed on exit.
 */
suspend fun withThrottledFlush(
  throttleMs: Long = 250L,
  flush: suspend () -> Unit,
  block: suspend (scheduleFlush: () -> Unit) -> Unit,
) = coroutineScope {
  val flushSignals = Channel<Unit>(Channel.CONFLATED)
  val flusher = launch {
    for (signal in flushSignals) {
      flush()
      delay(throttleMs)
    }
  }
  try {
    block { flushSignals.trySend(Unit) }
  } finally {
    flushSignals.close()
    flusher.cancel()
  }
}
