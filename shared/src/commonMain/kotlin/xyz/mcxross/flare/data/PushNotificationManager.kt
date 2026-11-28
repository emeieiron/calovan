package xyz.mcxross.flare.data

import dev.gitlive.firebase.Firebase
import dev.gitlive.firebase.messaging.messaging
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import xyz.mcxross.flare.core.runSuspendCatching

/** Process-wide store for the latest FCM registration token across Android and iOS callbacks. */
object PushTokenRegistry {
  private val mutableToken = MutableStateFlow<String?>(null)
  val token: StateFlow<String?> = mutableToken.asStateFlow()

  fun onTokenRefreshed(newToken: String) {
    val trimmed = newToken.trim()
    if (trimmed.isNotEmpty()) {
      mutableToken.value = trimmed
    }
  }
}

interface PushTokenProvider {
  val token: StateFlow<String?>

  suspend fun refreshToken(): String?
}

/** GitLive Firebase KMP backed FCM token provider shared across Android and iOS. */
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

expect fun pushPlatformKind(): String
