package xyz.mcxross.flare.data

/**
 * Swift-facing bridge called from `MessagingDelegate` when iOS delivers or rotates an FCM token.
 */
object IosPushBridge {
  fun onFcmTokenReceived(token: String) {
    PushTokenRegistry.onTokenRefreshed(token)
  }
}
