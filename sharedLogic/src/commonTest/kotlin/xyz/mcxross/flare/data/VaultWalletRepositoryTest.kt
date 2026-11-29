package xyz.mcxross.flare.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import xyz.mcxross.flare.security.ForegroundWalletVault
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.WalletSecretSlot
import xyz.mcxross.flare.security.WalletVault
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.testing.MemoryPreferences

class VaultWalletRepositoryTest {
  private val prompt = VaultPrompt("Test", "Confirm")

  @Test
  fun ownerCreationBackupConfirmationImportAndRemovalUpdateProfileAndVault() = runTest {
    val platform = InMemoryVault()
    val preferences = AppPreferences(MemoryPreferences())
    val repository = FakeVaultWalletRepository(ForegroundWalletVault(platform), preferences)

    val backup = repository.createOwner(prompt)
    assertEquals("owner_${backup.address}", preferences.values.first().activeProfileId)
    assertFalse(repository.profile.first().ownerBackupConfirmed)
    assertEquals("one two three", repository.exportOwnerMnemonic(prompt))

    repository.confirmOwnerBackup()
    assertTrue(repository.profile.first().ownerBackupConfirmed)

    assertEquals("0xowner2", repository.importOwner("alpha beta", prompt))
    assertEquals("0xowner2", repository.profile.first().ownerAddress)
    assertTrue(repository.profile.first().ownerBackupConfirmed)

    repository.removeOwner(prompt)
    assertEquals("0xowner1", repository.profile.first().ownerAddress)
    assertTrue(
      platform.entries.keys.none {
        it == WalletSecretSlot.OWNER_MNEMONIC.forProfile("owner_0xowner2")
      },
    )

    repository.removeOwner(prompt)
    assertNull(repository.profile.first().ownerAddress)
    assertTrue(platform.entries.isEmpty())
  }

  @Test
  fun apiWalletSaveExportConfirmIdentityAndRemoveWorkAcrossSlots() = runTest {
    val platform = InMemoryVault()
    val preferences = AppPreferences(MemoryPreferences())
    val vault = ForegroundWalletVault(platform)
    val repository = FakeVaultWalletRepository(vault, preferences)

    repository.createOwner(prompt)
    val gen = repository.authorizationGeneration
    repository.requireAuthorization(gen)

    repository.confirmIdentity(prompt)
    assertTrue(platform.authenticatePrompts.last().requireFreshAuthorization)

    assertEquals("0xapi", repository.createApiWallet(prompt))
    assertEquals("api-secret", repository.exportApiWallet(prompt))

    preferences.setOnboardingComplete(true)
    repository.removeApiWallet(prompt)
    assertNull(repository.profile.first().apiWalletAddress)
    assertFalse(preferences.values.first().onboardingComplete)

    repository.lock()
    assertEquals(1, platform.lockCalls)
    assertFailsWith<IllegalStateException> { repository.requireAuthorization(gen) }
  }

  private class FakeVaultWalletRepository(
    vault: ForegroundWalletVault,
    preferences: AppPreferences,
  ) : VaultWalletRepository(vault, preferences) {
    override suspend fun createOwner(prompt: VaultPrompt): OwnerBackup =
      saveCreatedOwner("0xowner1", "one two three", prompt)

    override suspend fun importOwner(phrase: String, prompt: VaultPrompt): String =
      saveImportedOwner("0xowner2", phrase, prompt)

    override suspend fun createApiWallet(prompt: VaultPrompt): String =
      saveActiveApiWallet("0xapi", "api-secret", prompt)

    override suspend fun importApiWallet(
      key: String,
      prompt: VaultPrompt,
      verify: suspend (address: String) -> Unit,
    ): String {
      verify("0xapi")
      val saved = findStandaloneApiProfile("0xapi")
      val id = saved?.id ?: "api_0xapi"
      storeProfileText(WalletSecretSlot.API_PRIVATE_KEY, id, key, prompt)
      registerStandaloneApiProfile(id, "0xapi", saved)
      return "0xapi"
    }

    override suspend fun exportOwnerMnemonic(prompt: VaultPrompt): String =
      exportValidated(WalletSecretSlot.OWNER_MNEMONIC, prompt) {}

    override suspend fun exportApiWallet(prompt: VaultPrompt): String =
      exportValidated(WalletSecretSlot.API_PRIVATE_KEY, prompt) {}
  }

  private class InMemoryVault : WalletVault {
    val entries = mutableMapOf<WalletSecretSlot, ByteArray>()
    val authenticatePrompts = mutableListOf<VaultPrompt>()
    val readPrompts = mutableListOf<VaultPrompt>()
    var lockCalls = 0

    override suspend fun authenticate(prompt: VaultPrompt) {
      authenticatePrompts += prompt
    }

    override suspend fun store(slot: WalletSecretSlot, secret: ByteArray, prompt: VaultPrompt) {
      entries[slot] = secret.copyOf()
    }

    override suspend fun read(slot: WalletSecretSlot, prompt: VaultPrompt): ByteArray =
      entries[slot]?.copyOf().also { readPrompts += prompt } ?: error("Missing secret $slot")

    override suspend fun remove(slot: WalletSecretSlot, prompt: VaultPrompt) {
      entries.remove(slot)?.fill(0)
    }

    override fun lock() {
      lockCalls += 1
    }
  }
}
