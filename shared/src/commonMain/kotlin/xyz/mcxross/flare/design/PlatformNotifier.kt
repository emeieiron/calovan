package xyz.mcxross.flare.design

import androidx.compose.runtime.Composable

interface PlatformNotifier {
  fun notifyPriceAlert(id: String, title: String, body: String)
}

expect fun createPlatformNotifier(): PlatformNotifier

@Composable expect fun rememberNotificationPermissionRequester(): () -> Unit
