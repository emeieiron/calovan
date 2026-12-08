package com.calovan.app

import com.calovan.app.store.AccountProfile
import com.calovan.app.store.CalovanPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LaunchStageTest {
  private val finished =
    AccountProfile("owner_0x1", ownerAddress = "0x1", onboardingComplete = true)
  private val deferred = AccountProfile("owner_0x2", ownerAddress = "0x2", setupDeferred = true)
  private val unfinished = AccountProfile("owner_0x3", ownerAddress = "0x3")

  private fun saved(
    vararg profiles: AccountProfile,
    active: AccountProfile? = profiles.firstOrNull(),
  ) = CalovanPreferences(activeProfileId = active?.id ?: "legacy", profiles = profiles.toList())

  private fun stage(
    persisted: CalovanPreferences?,
    anyVenueHasProfiles: Boolean = persisted?.profiles?.isNotEmpty() == true,
    walletLoaded: Boolean = true,
    unlocked: Boolean,
  ) = appLaunchStage(anyVenueHasProfiles, persisted, walletLoaded, unlocked)

  @Test
  fun waitsUntilPreferencesAndTheWalletAreRead() {
    assertEquals(LaunchStage.LOADING, stage(null, anyVenueHasProfiles = true, unlocked = true))
    assertEquals(LaunchStage.LOADING, stage(saved(finished), walletLoaded = false, unlocked = true))
  }

  @Test
  fun withoutAWalletMarketsOpenRightAway() {
    assertEquals(LaunchStage.READY, stage(saved(), unlocked = false))
  }

  @Test
  fun anyWalletUnlocksFirst() {
    listOf(finished, deferred, unfinished).forEach {
      assertEquals(LaunchStage.LOCKED, stage(saved(it), unlocked = false))
    }
    // A wallet on another venue locks the app even when the active venue has none.
    assertEquals(LaunchStage.LOCKED, stage(saved(), anyVenueHasProfiles = true, unlocked = false))
  }

  @Test
  fun unlockedWalletsOpenTheApp() {
    listOf(finished, deferred, unfinished).forEach {
      assertEquals(LaunchStage.READY, stage(saved(it), unlocked = true))
    }
    assertEquals(LaunchStage.READY, stage(saved(), anyVenueHasProfiles = true, unlocked = true))
  }

  @Test
  fun theAppKeepsShowingItsWalletWhileAnotherIsSetUp() {
    assertEquals(
      deferred.id,
      shownWallet(saved(finished, deferred, active = deferred), finished.id),
    )
    assertEquals(
      finished.id,
      shownWallet(saved(finished, unfinished, active = unfinished), finished.id),
    )
    assertEquals(
      deferred.id,
      shownWallet(saved(finished, deferred, unfinished, active = unfinished), deferred.id),
    )
    assertNull(shownWallet(saved(unfinished), null))
  }
}
