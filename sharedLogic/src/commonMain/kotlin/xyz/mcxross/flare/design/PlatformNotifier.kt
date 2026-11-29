package xyz.mcxross.flare.design

interface PlatformNotifier {
  fun notifyPriceAlert(
    id: String,
    title: String,
    body: String,
    symbol: String? = null,
    iconUrl: String? = null,
    iconSha256: String? = null,
  )

  fun cacheAssetIcons(icons: Map<String, Pair<String, String?>>) = Unit

  fun wasDelivered(id: String): Boolean = false
}

expect fun createPlatformNotifier(): PlatformNotifier
