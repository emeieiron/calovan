package xyz.mcxross.flare.store

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlinx.coroutines.test.runTest
import xyz.mcxross.flare.security.ForegroundWalletVault
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.security.WalletSecretSlot
import xyz.mcxross.flare.security.WalletVault

class VenueStorageNamespaceTest {
  @Test
  fun legacyAndNamespacedIsolateFilesKeysAndReferralPrefixes() {
    val legacy = VenueStorageNamespace.LegacySingleVenue
    assertEquals("flare.db", legacy.databaseName)
    assertEquals("flare.preferences_pb", legacy.preferencesFileName)
    assertEquals("decibel_referral_intent_", legacy.referralIntentKeyPrefix())
    assertEquals(
      WalletSecretSlot.OWNER_MNEMONIC,
      legacy.secretSlot(WalletSecretSlot.OWNER_MNEMONIC),
    )

    val hl = VenueStorageNamespace.Namespaced("hyperliquid")
    assertEquals("flare_hyperliquid.db", hl.databaseName)
    assertEquals("flare_hyperliquid.preferences_pb", hl.preferencesFileName)
    assertEquals("venue_hyperliquid_referral_intent_", hl.referralIntentKeyPrefix())
    assertNotEquals(
      legacy.secretSlot(WalletSecretSlot.OWNER_MNEMONIC),
      hl.secretSlot(WalletSecretSlot.OWNER_MNEMONIC),
    )

    assertFailsWith<IllegalArgumentException> { VenueStorageNamespace.Namespaced("../bad") }
    assertFailsWith<IllegalArgumentException> { VenueStorageNamespace.Namespaced("bad_id") }
  }

  @Test
  fun venueWalletVaultIsolatesSecretsBetweenVenuesAndLocksCleanly() = runTest {
    val native = MemoryVault()
    val foreground = ForegroundWalletVault(native)
    val decibelVault = VenueWalletVault(foreground, VenueStorageNamespace.Namespaced("decibel"))
    val hyperliquidVault =
      VenueWalletVault(foreground, VenueStorageNamespace.Namespaced("hyperliquid"))
    val prompt = VaultPrompt("Test", "Confirm")

    decibelVault.store(
      WalletSecretSlot.OWNER_MNEMONIC,
      "owner_0x1",
      "d-secret".encodeToByteArray(),
      prompt,
    )
    hyperliquidVault.store(
      WalletSecretSlot.OWNER_MNEMONIC,
      "owner_0x1",
      "h-secret".encodeToByteArray(),
      prompt,
    )

    assertContentEquals(
      "d-secret".encodeToByteArray(),
      decibelVault.read(WalletSecretSlot.OWNER_MNEMONIC, "owner_0x1", prompt),
    )
    assertContentEquals(
      "h-secret".encodeToByteArray(),
      hyperliquidVault.read(WalletSecretSlot.OWNER_MNEMONIC, "owner_0x1", prompt),
    )

    decibelVault.lock()
    assertFalse(decibelVault.unlocked.value)
    assertFailsWith<IllegalStateException> {
      hyperliquidVault.read(WalletSecretSlot.OWNER_MNEMONIC, "owner_0x1", prompt)
    }
  }

  private class MemoryVault : WalletVault {
    val entries = mutableMapOf<WalletSecretSlot, ByteArray>()

    override suspend fun authenticate(prompt: VaultPrompt) = Unit

    override suspend fun store(slot: WalletSecretSlot, secret: ByteArray, prompt: VaultPrompt) {
      entries[slot] = secret.copyOf()
    }

    override suspend fun read(slot: WalletSecretSlot, prompt: VaultPrompt): ByteArray =
      entries[slot]?.copyOf() ?: error("Missing $slot")

    override suspend fun remove(slot: WalletSecretSlot, prompt: VaultPrompt) {
      entries.remove(slot)?.fill(0)
    }

    override fun lock() {}
  }
}
