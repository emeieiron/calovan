package xyz.mcxross.flare.feature.trade

/**
 * Renders a standalone minimalist dark setup snapshot card PNG (1080×1350) for external sharing.
 */
expect fun renderSetupSnapshotPng(
  symbol: String,
  isLong: Boolean,
  entryPrice: String,
  targetPrice: String,
  stopPrice: String,
  rrLabel: String,
  creatorName: String?,
  roomCode: String?,
): ByteArray
