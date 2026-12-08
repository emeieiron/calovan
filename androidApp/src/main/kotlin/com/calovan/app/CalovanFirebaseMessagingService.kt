package com.calovan.app

import android.util.Log
import com.calovan.app.data.PushTokenRegistry
import com.calovan.app.design.AndroidPlatformNotifier
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class CalovanFirebaseMessagingService : FirebaseMessagingService() {
  @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
  override fun onNewToken(token: String) {
    super.onNewToken(token)
    PushTokenRegistry.onTokenRefreshed(token)
    Log.i("CalovanFCM", "FCM token refreshed (len=${token.length})")
  }

  override fun onMessageReceived(message: RemoteMessage) {
    super.onMessageReceived(message)
    AndroidPlatformNotifier.assetBitmapProvider = com.calovan.app.design.CoilAssetBitmapProvider
    AndroidPlatformNotifier.init(applicationContext)
    val title = message.notification?.title ?: message.data["title"] ?: "Calovan price alert"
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
