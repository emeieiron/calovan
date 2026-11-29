package xyz.mcxross.flare.design

import xyz.mcxross.flare.venue.VenueExplorer

/**
 * Where a settled action can be inspected. Receipts link out instead of printing a hash, so the
 * record stays available without turning the screen into a log.
 */
class TransactionExplorer(private val explorer: VenueExplorer) {
  val label: String
    get() = "View on ${explorer.name}"

  /** Null when the explorer has no page for [hash]. */
  fun url(hash: String): String? = explorer.transactionUrl(hash)
}
