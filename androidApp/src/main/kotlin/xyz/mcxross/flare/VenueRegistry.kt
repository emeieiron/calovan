package xyz.mcxross.flare

import android.content.Context
import xyz.mcxross.flare.venue.Venue
import xyz.mcxross.flare.venue.decibel.DecibelRuntimeConfig
import xyz.mcxross.flare.venue.decibel.DecibelVenue
import xyz.mcxross.flare.venue.hyperliquid.HyperliquidVenue
import xyz.mcxross.flare.venue.jupiter.JupiterVenue
import xyz.mcxross.flare.venue.phoenix.PhoenixVenue

/**
 * All exchanges shipped inside the unified Flare Android app. Each venue stays isolated behind its
 * own [xyz.mcxross.flare.store.VenueStorageNamespace] and Koin container.
 */
object VenueRegistry {
  fun venues(context: Context): List<Venue> =
    listOf(
      DecibelVenue(
        DecibelRuntimeConfig(
          workerBaseUrl = context.getString(R.string.flare_worker_url),
          defaultBuilderAddress = context.getString(R.string.flare_builder_address),
        ),
      ),
      HyperliquidVenue(
        builderAddress = context.getString(R.string.flare_hyperliquid_builder_address),
      ),
      JupiterVenue(
        workerBaseUrl = context.getString(R.string.flare_jupiter_worker_url),
        rpcOverrideUrl = context.getString(R.string.flare_jupiter_rpc_url),
        referralAccount = context.getString(R.string.flare_jupiter_referral_account),
      ),
      PhoenixVenue(
        apiBaseUrl = context.getString(R.string.flare_phoenix_api_url),
        rpcOverrideUrl = context.getString(R.string.flare_phoenix_rpc_url),
        builderAddress = context.getString(R.string.flare_phoenix_builder_address),
      ),
    )
}
