package xyz.mcxross.flare

import android.content.Context
import xyz.mcxross.flare.venue.Venue
import xyz.mcxross.flare.venue.jupiter.JupiterVenue

/** The jupiter flavor's exchange: Jupiter on Solana mainnet. */
object VenueEntry {
  fun venue(context: Context): Venue =
    JupiterVenue(
      workerBaseUrl = context.getString(R.string.flare_jupiter_worker_url),
      rpcOverrideUrl = context.getString(R.string.flare_jupiter_rpc_url),
      referralAccount = context.getString(R.string.flare_jupiter_referral_account),
    )
}
