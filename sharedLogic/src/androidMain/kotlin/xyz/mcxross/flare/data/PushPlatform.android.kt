package xyz.mcxross.flare.data

import dev.gitlive.firebase.Firebase
import dev.gitlive.firebase.messaging.messaging
import kotlinx.coroutines.flow.StateFlow
import xyz.mcxross.flare.core.runSuspendCatching

/** GitLive Firebase backed FCM token provider on Android. */
class GitLivePushTokenProvider : PushTokenProvider {
  override val token: StateFlow<String?> = PushTokenRegistry.token

  override suspend fun refreshToken(): String? {
    val fetched = runSuspendCatching {
      Firebase.messaging.getToken()
    }
      .getOrNull()
      ?.trim()
      ?.takeIf { it.isNotEmpty() }
    if (fetched != null) {
      PushTokenRegistry.onTokenRefreshed(fetched)
    }
    return fetched ?: PushTokenRegistry.token.value
  }
}

actual fun createPushTokenProvider(): PushTokenProvider = GitLivePushTokenProvider()

actual fun pushPlatformKind(): String = "android"
