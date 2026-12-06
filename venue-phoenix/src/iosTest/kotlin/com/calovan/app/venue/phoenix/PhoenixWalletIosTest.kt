package com.calovan.app.venue.phoenix

import com.calovan.app.security.ForegroundWalletVault
import com.calovan.app.security.VaultPrompt
import com.calovan.app.security.VenueWalletVault
import com.calovan.app.solana.SolanaAddress
import com.calovan.app.solana.SolanaKeys
import com.calovan.app.store.AppPreferences
import com.calovan.app.testing.MemoryPreferences
import com.calovan.app.testing.MemoryWalletVault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class PhoenixWalletIosTest {
  @Test
  fun managesOwnerAndDelegatedTradingKeyLifecycleOnIos() = runTest {
    val prefs = AppPreferences(MemoryPreferences())
    val repo =
      PhoenixWalletRepository(VenueWalletVault(ForegroundWalletVault(MemoryWalletVault())), prefs)
    val prompt = VaultPrompt("Unlock Phoenix", "Confirm")

    val backup = repo.createOwner(prompt)
    assertTrue(SolanaAddress.isValid(backup.address))
    assertTrue(SolanaKeys.validateMnemonic(backup.words.joinToString(" ")))

    // Golden SLIP-0010 vector check through PhoenixWalletRepository
    val mnemonic =
      "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    val importedAddress = repo.importOwner(mnemonic, prompt)
    assertEquals("HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk", importedAddress)

    // Direct owner signing works before any delegated key exists
    repo.withTradingSigner(useDelegated = false, prompt = prompt) { signer, delegated ->
      assertEquals(importedAddress, signer.address.base58)
      assertEquals(false, delegated)
    }

    // Create delegated device trading key and verify signer switch
    val delegatedAddress = repo.createApiWallet(prompt)
    assertTrue(SolanaAddress.isValid(delegatedAddress))
    assertNotEquals(importedAddress, delegatedAddress)
    assertEquals(delegatedAddress, repo.profile.first().apiWalletAddress)

    val exportedSecret = repo.exportApiWallet(prompt)
    assertTrue(exportedSecret.isNotBlank())

    repo.withTradingSigner(useDelegated = true, prompt = prompt) { signer, delegated ->
      assertEquals(delegatedAddress, signer.address.base58)
      assertEquals(true, delegated)
    }

    // Discard delegated key and verify fallback to direct owner signing
    repo.discardApiWallet(prompt)
    assertNull(repo.profile.first().apiWalletAddress)
    repo.withTradingSigner(useDelegated = true, prompt = prompt) { signer, delegated ->
      assertEquals(importedAddress, signer.address.base58)
      assertEquals(false, delegated)
    }
  }
}
