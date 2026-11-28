package xyz.mcxross.flare.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication

@Composable
actual fun rememberPlatformSharer(): PlatformSharer = remember {
  PlatformSharer { _, text ->
    val rootController =
      UIApplication.sharedApplication.keyWindow?.rootViewController ?: return@PlatformSharer
    val activity =
      UIActivityViewController(activityItems = listOf(text), applicationActivities = null)
    rootController.presentViewController(activity, animated = true, completion = null)
  }
}
