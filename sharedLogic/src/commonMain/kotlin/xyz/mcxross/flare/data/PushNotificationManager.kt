package xyz.mcxross.flare.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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

expect fun createPushTokenProvider(): PushTokenProvider

expect fun pushPlatformKind(): String
