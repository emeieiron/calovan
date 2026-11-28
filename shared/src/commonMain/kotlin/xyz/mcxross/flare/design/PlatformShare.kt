package xyz.mcxross.flare.design

import androidx.compose.runtime.Composable

fun interface PlatformSharer {
  fun share(subject: String, text: String)
}

@Composable expect fun rememberPlatformSharer(): PlatformSharer
