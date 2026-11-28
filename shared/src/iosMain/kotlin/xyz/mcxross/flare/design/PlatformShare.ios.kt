@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package xyz.mcxross.flare.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.dataWithBytes
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIImage

@Composable
actual fun rememberPlatformSharer(): PlatformSharer = remember {
  object : PlatformSharer {
    override fun share(subject: String, text: String) {
      val rootController = UIApplication.sharedApplication.keyWindow?.rootViewController ?: return
      val activity =
        UIActivityViewController(activityItems = listOf(text), applicationActivities = null)
      rootController.presentViewController(activity, animated = true, completion = null)
    }

    override fun shareImage(subject: String, text: String, pngBytes: ByteArray, fileName: String) {
      val rootController = UIApplication.sharedApplication.keyWindow?.rootViewController ?: return
      val image = pngBytes.usePinned { pinned ->
        NSData.dataWithBytes(pinned.addressOf(0), pngBytes.size.toULong()).let { data ->
          UIImage.imageWithData(data)
        }
      }
      val items = if (image != null) listOf<Any>(image, text) else listOf<Any>(text)
      val activity = UIActivityViewController(activityItems = items, applicationActivities = null)
      rootController.presentViewController(activity, animated = true, completion = null)
    }
  }
}
