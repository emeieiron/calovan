package xyz.mcxross.flare.design

import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter

private object IosPlatformNotifier : PlatformNotifier {
  override fun notifyPriceAlert(
    id: String,
    title: String,
    body: String,
    symbol: String?,
    iconUrl: String?,
    iconSha256: String?,
  ) {
    val content =
      UNMutableNotificationContent().apply {
        setTitle(title)
        setBody(body)
        setSound(UNNotificationSound.defaultSound)
      }
    val request =
      UNNotificationRequest.requestWithIdentifier(
        identifier = "flare-alert-$id",
        content = content,
        trigger = null,
      )
    UNUserNotificationCenter.currentNotificationCenter().addNotificationRequest(request) { _ -> }
  }
}

actual fun createPlatformNotifier(): PlatformNotifier = IosPlatformNotifier
