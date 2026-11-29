package xyz.mcxross.flare.data

import kotlin.concurrent.AtomicInt
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

interface IosPushTokenFetcher {
  fun fetchToken(completion: (String?) -> Unit)
}

/**
 * Swift-facing bridge called from `MessagingDelegate` when iOS delivers or rotates an FCM token,
 * and used by [IosPushTokenProvider] to request the active token from native `FirebaseMessaging`.
 */
object IosPushBridge {
  private var tokenFetcher: IosPushTokenFetcher? = null

  fun registerTokenFetcher(fetcher: IosPushTokenFetcher) {
    tokenFetcher = fetcher
  }

  fun onFcmTokenReceived(token: String) {
    PushTokenRegistry.onTokenRefreshed(token)
  }

  internal suspend fun requestCurrentToken(): String? {
    val fetcher = tokenFetcher ?: return PushTokenRegistry.token.value
    val fetched =
      withTimeoutOrNull(3_000L) {
        suspendCancellableCoroutine<String?> { cont ->
          val resumed = AtomicInt(0)
          fetcher.fetchToken { raw ->
            if (resumed.compareAndSet(0, 1)) {
              cont.resume(raw?.trim()?.takeIf { it.isNotEmpty() })
            }
          }
        }
      }
    if (fetched != null) {
      PushTokenRegistry.onTokenRefreshed(fetched)
    }
    return fetched ?: PushTokenRegistry.token.value
  }
}

private class IosPushTokenProvider : PushTokenProvider {
  override val token: StateFlow<String?> = PushTokenRegistry.token

  override suspend fun refreshToken(): String? = IosPushBridge.requestCurrentToken()
}

actual fun createPushTokenProvider(): PushTokenProvider = IosPushTokenProvider()
