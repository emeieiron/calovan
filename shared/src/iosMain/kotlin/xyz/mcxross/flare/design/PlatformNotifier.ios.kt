package xyz.mcxross.flare.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import platform.UIKit.UIApplication
import platform.UIKit.registerForRemoteNotifications
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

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

@Composable
actual fun rememberNotificationPermissionRequester(): () -> Unit = remember {
  {
    UNUserNotificationCenter.currentNotificationCenter().requestAuthorizationWithOptions(
      options = UNAuthorizationOptionAlert or UNAuthorizationOptionSound,
    ) { granted, _ ->
      if (granted) {
        dispatch_async(dispatch_get_main_queue()) {
          UIApplication.sharedApplication.registerForRemoteNotifications()
        }
      }
    }
  }
}
