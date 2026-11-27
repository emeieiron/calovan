package xyz.mcxross.flare.security

import kotlinx.coroutines.flow.StateFlow
import xyz.mcxross.flare.store.VenueStorageNamespace

/**
 * Enforces [namespace] slot scoping on every wallet secret access so venue code cannot touch or
 * overwrite another venue's keys.
 */
class VenueWalletVault(
  private val vault: ForegroundWalletVault,
  val namespace: VenueStorageNamespace = VenueStorageNamespace.LegacySingleVenue,
) {
  val unlocked: StateFlow<Boolean>
    get() = vault.unlocked

  val generation: Long
    get() = vault.generation

  fun requireVisit(expectedGeneration: Long) = vault.requireVisit(expectedGeneration)

  suspend fun <T> whileAuthorized(expectedGeneration: Long, block: suspend () -> T): T =
    vault.whileAuthorized(expectedGeneration, block)

  suspend fun authenticate(prompt: VaultPrompt) = vault.authenticate(prompt)

  fun scopedSlot(base: WalletSecretSlot, profileId: String): WalletSecretSlot =
    namespace.secretSlot(base.forProfile(profileId))

  suspend fun unlock(profileSlots: List<Pair<WalletSecretSlot, String>>, prompt: VaultPrompt) =
    vault.unlock(
      profileSlots.map { (base, profileId) -> scopedSlot(base, profileId) },
      prompt,
    )

  suspend fun store(
    base: WalletSecretSlot,
    profileId: String,
    secret: ByteArray,
    prompt: VaultPrompt,
  ) = vault.store(scopedSlot(base, profileId), secret, prompt)

  suspend fun read(base: WalletSecretSlot, profileId: String, prompt: VaultPrompt): ByteArray =
    vault.read(scopedSlot(base, profileId), prompt)

  suspend fun remove(base: WalletSecretSlot, profileId: String, prompt: VaultPrompt) =
    vault.remove(scopedSlot(base, profileId), prompt)

  fun evictOtherApiKeys(activeProfileId: String?) =
    vault.evictApiKeys(activeProfileId?.let { scopedSlot(WalletSecretSlot.API_PRIVATE_KEY, it) })

  fun lock() = vault.lock()
}
