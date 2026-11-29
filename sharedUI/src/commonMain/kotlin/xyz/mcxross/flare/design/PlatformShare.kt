package xyz.mcxross.flare.design

import androidx.compose.runtime.Composable

interface PlatformSharer {
  fun share(subject: String, text: String)

  fun shareImage(subject: String, text: String, pngBytes: ByteArray, fileName: String)
}

@Composable expect fun rememberPlatformSharer(): PlatformSharer
