package com.calovan.app.design

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File

interface PlatformSharer {
  fun share(subject: String, text: String)

  fun shareImage(subject: String, text: String, pngBytes: ByteArray, fileName: String)
}

private val UnsafeFileNameChars = Regex("[^A-Za-z0-9._-]")

@Composable
fun rememberPlatformSharer(): PlatformSharer {
  val context = LocalContext.current
  return remember(context) {
    object : PlatformSharer {
      override fun share(subject: String, text: String) {
        val send =
          Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
          }
        val chooser = Intent.createChooser(send, subject).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(chooser) }
      }

      override fun shareImage(
        subject: String,
        text: String,
        pngBytes: ByteArray,
        fileName: String,
      ) {
        val shareDir = File(context.cacheDir, "shared_cards").apply { mkdirs() }
        val safeName = fileName.replace(UnsafeFileNameChars, "_")
        val file = File(shareDir, safeName).apply { writeBytes(pngBytes) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send =
          Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
          }
        val chooser = Intent.createChooser(send, subject).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(chooser) }
      }
    }
  }
}
