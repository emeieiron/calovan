package com.calovan.app

import android.content.Context
import com.calovan.app.venue.Venue
import com.calovan.app.venue.decibel.DecibelRuntimeConfig
import com.calovan.app.venue.decibel.DecibelVenue
import com.calovan.app.venue.hyperliquid.HyperliquidVenue
import com.calovan.app.venue.jupiter.JupiterVenue
import com.calovan.app.venue.phoenix.PhoenixVenue

/**
 * All exchanges shipped inside the unified Calovan Android app. Each venue stays isolated behind its
 * own [com.calovan.app.store.VenueStorageNamespace] and Koin container.
 */
object VenueRegistry {
  fun venues(context: Context): List<Venue> =
    listOf(
      DecibelVenue(
        DecibelRuntimeConfig(
          workerBaseUrl = context.getString(R.string.calovan_worker_url),
          defaultBuilderAddress = context.getString(R.string.calovan_builder_address),
        ),
      ),
      HyperliquidVenue(
        builderAddress = context.getString(R.string.calovan_hyperliquid_builder_address),
      ),
      JupiterVenue(
        workerBaseUrl = context.getString(R.string.calovan_jupiter_worker_url),
        rpcOverrideUrl = context.getString(R.string.calovan_jupiter_rpc_url),
        referralAccount = context.getString(R.string.calovan_jupiter_referral_account),
      ),
      PhoenixVenue(
        apiBaseUrl = context.getString(R.string.calovan_phoenix_api_url),
        rpcOverrideUrl = context.getString(R.string.calovan_phoenix_rpc_url),
        builderAddress = context.getString(R.string.calovan_phoenix_builder_address),
      ),
    )
}
