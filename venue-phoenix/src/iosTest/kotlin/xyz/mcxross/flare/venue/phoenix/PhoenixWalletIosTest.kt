package xyz.mcxross.flare.venue.phoenix

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import xyz.mcxross.flare.security.ForegroundWalletVault
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.solana.SolanaAddress
import xyz.mcxross.flare.solana.SolanaKeys
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.testing.MemoryPreferences
import xyz.mcxross.flare.testing.MemoryWalletVault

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
