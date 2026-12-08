package com.calovan.app

import com.calovan.app.store.CalovanPreferences
import com.calovan.app.store.opensApp

enum class LaunchStage {
  LOADING,
  LOCKED,
  READY,
}

/**
 * Where a launch stands. Markets open without a wallet; a wallet on any venue must be unlocked on
 * launch and resume, even when the active venue has none yet.
 */
fun appLaunchStage(
  anyVenueHasProfiles: Boolean,
  activePersisted: CalovanPreferences?,
  walletLoaded: Boolean,
  unlocked: Boolean,
): LaunchStage =
  when {
    activePersisted == null || !walletLoaded -> LaunchStage.LOADING
    anyVenueHasProfiles && !unlocked -> LaunchStage.LOCKED
    else -> LaunchStage.READY
  }

/**
 * The wallet the app shows. While another wallet is being set up it becomes the active one, and the
 * app keeps showing [shown], the wallet it had, rather than jumping to another.
 */
fun shownWallet(persisted: CalovanPreferences?, shown: String?): String? {
  val profiles = persisted?.profiles.orEmpty().filter { it.opensApp }
  return (profiles.firstOrNull { it.id == persisted?.activeProfileId }
      ?: profiles.firstOrNull { it.id == shown }
      ?: profiles.firstOrNull())
    ?.id
}
