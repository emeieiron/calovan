package xyz.mcxross.flare.feature.trade

/** Renders a standalone minimalist dark trade or live-room outcome recap card PNG (1080×1350). */
expect fun renderRecapSnapshotPng(
  eyebrow: String,
  symbol: String,
  badge: String,
  isPositive: Boolean,
  headline: String,
  metrics: List<Pair<String, String>>,
  footer: String,
): ByteArray
