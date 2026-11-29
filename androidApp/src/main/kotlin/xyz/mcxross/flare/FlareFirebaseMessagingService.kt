package xyz.mcxross.flare

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import xyz.mcxross.flare.data.PushTokenRegistry
import xyz.mcxross.flare.design.AndroidPlatformNotifier

class FlareFirebaseMessagingService : FirebaseMessagingService() {
  @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
  override fun onNewToken(token: String) {
    super.onNewToken(token)
    PushTokenRegistry.onTokenRefreshed(token)
    Log.i("FlareFCM", "FCM token refreshed (len=${token.length})")
  }

  override fun onMessageReceived(message: RemoteMessage) {
    super.onMessageReceived(message)
    AndroidPlatformNotifier.assetBitmapProvider = xyz.mcxross.flare.design.CoilAssetBitmapProvider
    AndroidPlatformNotifier.init(applicationContext)
    val title = message.notification?.title ?: message.data["title"] ?: "Flare price alert"
    val body = message.notification?.body ?: message.data["body"] ?: return
    val alertId =
      message.data["alertId"] ?: message.messageId ?: "fcm_${System.currentTimeMillis()}"
    val symbol = message.data["symbol"]?.trim()?.takeIf { it.isNotEmpty() }
    AndroidPlatformNotifier.notifyPriceAlert(
      id = alertId,
      title = title,
      body = body,
      symbol = symbol,
    )
  }
}
