package xyz.mcxross.flare.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import xyz.mcxross.flare.di.isLikelyRecoveryPhrase
import xyz.mcxross.flare.security.ForegroundWalletVault
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.security.WalletSecretSlot
import xyz.mcxross.flare.store.AccountProfile
import xyz.mcxross.flare.store.AppPreferences

/**
 * Venue-neutral vault and profile management shared across wallet repositories. Subclasses retain
 * only chain-specific key generation, normalization, verification, and signer scoping.
 */
abstract class VaultWalletRepository(
  protected val venueVault: VenueWalletVault,
  protected val preferences: AppPreferences,
) : WalletRepository {
  constructor(
    vault: ForegroundWalletVault,
    preferences: AppPreferences,
  ) : this(VenueWalletVault(vault), preferences)

  override val authorizationGeneration: Long
    get() = venueVault.generation

  override fun requireAuthorization(generation: Long) = venueVault.requireVisit(generation)

  override val profile: Flow<WalletProfile> =
    preferences.values.map {
      WalletProfile(
        ownerAddress = it.ownerAddress,
        apiWalletAddress = it.apiWalletAddress,
        ownerBackupConfirmed = it.ownerBackupConfirmed,
      )
    }

  override suspend fun confirmOwnerBackup() = preferences.setOwnerBackupConfirmed(true)

  /** Removing every key of a profile forgets it, and the next stored profile becomes active. */
  override suspend fun removeOwner(prompt: VaultPrompt) {
    removeActiveSecret(
      WalletSecretSlot.OWNER_MNEMONIC,
      prompt.copy(requireFreshAuthorization = true),
    )
    preferences.setOwnerWallet(null, backupConfirmed = false)
  }

  override suspend fun removeApiWallet(prompt: VaultPrompt) =
    removeActiveApiWallet(prompt, requireFreshAuthorization = true)

  override fun lock() = venueVault.lock()

  override suspend fun confirmIdentity(prompt: VaultPrompt) =
    venueVault.authenticate(prompt.copy(requireFreshAuthorization = true))

  protected suspend fun storeProfileText(
    base: WalletSecretSlot,
    profileId: String,
    value: String,
    prompt: VaultPrompt,
  ) {
    val bytes = value.encodeToByteArray()
    try {
      venueVault.store(base, profileId, bytes, prompt)
    } finally {
      bytes.fill(0)
    }
  }

  protected suspend fun storeActiveBytes(
    slot: WalletSecretSlot,
    value: ByteArray,
    prompt: VaultPrompt,
  ) = venueVault.store(slot, preferences.values.first().activeProfileId, value, prompt)

  protected suspend fun storeActiveText(
    slot: WalletSecretSlot,
    value: String,
    prompt: VaultPrompt,
  ) = storeProfileText(slot, preferences.values.first().activeProfileId, value, prompt)

  protected suspend fun readActiveBytes(slot: WalletSecretSlot, prompt: VaultPrompt): ByteArray {
    val profileId = preferences.values.first().activeProfileId
    return venueVault.read(slot, profileId, prompt)
  }

  protected suspend fun readActiveText(slot: WalletSecretSlot, prompt: VaultPrompt): String {
    val bytes = readActiveBytes(slot, prompt)
    return try {
      bytes.decodeToString()
    } finally {
      bytes.fill(0)
    }
  }

  protected suspend fun removeProfileSecret(
    base: WalletSecretSlot,
    profileId: String,
    prompt: VaultPrompt,
  ) = venueVault.remove(base, profileId, prompt)

  private suspend fun removeActiveSecret(base: WalletSecretSlot, prompt: VaultPrompt) =
    removeProfileSecret(base, preferences.values.first().activeProfileId, prompt)

  protected suspend fun exportValidated(
    slot: WalletSecretSlot,
    prompt: VaultPrompt,
    validate: (String) -> Unit,
  ): String = readActiveText(slot, prompt.copy(requireFreshAuthorization = true)).also(validate)

  protected suspend fun saveCreatedOwner(
    address: String,
    phrase: String,
    prompt: VaultPrompt,
    ownerPublicKey: String? = null,
  ): OwnerBackup {
    val id = "owner_$address"
    storeProfileText(WalletSecretSlot.OWNER_MNEMONIC, id, phrase, prompt)
    preferences.registerProfile(
      AccountProfile(
        id,
        ownerAddress = address,
        ownerPublicKey = ownerPublicKey,
        ownerBackupConfirmed = false,
        createdInApp = true,
        ownerIsRecoveryPhrase = true,
      ),
    )
    return OwnerBackup(address, phrase.split(' '))
  }

  protected suspend fun saveImportedOwner(
    address: String,
    credential: String,
    prompt: VaultPrompt,
    ownerPublicKey: String? = null,
  ): String {
    val saved = preferences.values.first().profiles.firstOrNull { it.ownerAddress == address }
    val id = saved?.id ?: "owner_$address"
    storeProfileText(WalletSecretSlot.OWNER_MNEMONIC, id, credential, prompt)
    preferences.registerProfile(
      (saved ?: AccountProfile(id)).copy(
        ownerAddress = address,
        ownerPublicKey = ownerPublicKey ?: saved?.ownerPublicKey,
        ownerBackupConfirmed = true,
        ownerIsRecoveryPhrase = isLikelyRecoveryPhrase(credential),
      ),
    )
    return address
  }

  protected suspend fun saveActiveApiWallet(
    address: String,
    secret: String,
    prompt: VaultPrompt,
  ): String {
    storeActiveText(WalletSecretSlot.API_PRIVATE_KEY, secret, prompt)
    preferences.setApiWallet(address)
    return address
  }

  protected suspend fun findStandaloneApiProfile(
    address: String,
    matches: (stored: String?, expected: String) -> Boolean = { stored, expected ->
      stored == expected
    },
  ): AccountProfile? =
    preferences.values.first().profiles.firstOrNull {
      it.ownerAddress == null && matches(it.apiWalletAddress, address)
    }

  protected suspend fun registerStandaloneApiProfile(
    profileId: String,
    address: String,
    saved: AccountProfile?,
  ) {
    preferences.registerProfile(saved ?: AccountProfile(profileId, apiWalletAddress = address))
    preferences.setApiWallet(address)
  }

  protected suspend fun removeActiveApiWallet(
    prompt: VaultPrompt,
    requireFreshAuthorization: Boolean,
  ) {
    removeActiveSecret(
      WalletSecretSlot.API_PRIVATE_KEY,
      prompt.copy(requireFreshAuthorization = requireFreshAuthorization),
    )
    // Setup must run again before this device can trade, so record that before forgetting the key.
    preferences.setOnboardingComplete(false)
    preferences.setApiWallet(null)
  }
}
