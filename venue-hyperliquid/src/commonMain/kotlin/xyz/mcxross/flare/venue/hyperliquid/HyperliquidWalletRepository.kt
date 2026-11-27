package xyz.mcxross.flare.venue.hyperliquid

import kotlinx.coroutines.flow.first
import xyz.mcxross.flare.data.OwnerBackup
import xyz.mcxross.flare.data.VaultWalletRepository
import xyz.mcxross.flare.hyperliquid.signing.EvmKeys
import xyz.mcxross.flare.hyperliquid.signing.EvmSigner
import xyz.mcxross.flare.hyperliquid.signing.FastKryptoSigner
import xyz.mcxross.flare.hyperliquid.signing.decodeHexBytes
import xyz.mcxross.flare.security.ForegroundWalletVault
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.security.WalletSecretSlot
import xyz.mcxross.flare.store.AppPreferences

/**
 * EVM keys in the platform vault: the owner as a recovery phrase or a `0x` private key, and the
 * device trading key (an approved agent) as a `0x` private key, under the vault's shared slot names
 * and identified by their EIP-55 addresses.
 */
class HyperliquidWalletRepository(
  venueVault: VenueWalletVault,
  preferences: AppPreferences,
) : VaultWalletRepository(venueVault, preferences), HyperliquidSigningWallet {
  constructor(
    vault: ForegroundWalletVault,
    preferences: AppPreferences,
  ) : this(VenueWalletVault(vault), preferences)

  override suspend fun createOwner(prompt: VaultPrompt): OwnerBackup {
    val phrase = EvmKeys.generateMnemonic()
    val key = EvmKeys.derivePrivateKeyBytes(phrase)
    val address =
      try {
        EvmKeys.addressFromKeyBytes(key)
      } finally {
        key.fill(0)
      }
    return saveCreatedOwner(address, phrase, prompt)
  }

  override suspend fun importOwner(phrase: String, prompt: VaultPrompt): String {
    val credential = HyperliquidCredentialParser.normalize(phrase)
    val key = HyperliquidCredentialParser.ownerKeyBytes(credential)
    val address =
      try {
        EvmKeys.addressFromKeyBytes(key)
      } finally {
        key.fill(0)
      }
    return saveImportedOwner(address, credential, prompt)
  }

  override suspend fun createApiWallet(prompt: VaultPrompt): String =
    profile.first().apiWalletAddress ?: newApiWallet(prompt)

  override suspend fun newApiWallet(prompt: VaultPrompt): String {
    val key = EvmKeys.generatePrivateKeyBytes()
    val hex =
      try {
        EvmKeys.encodePrivateKeyHexBytes(key)
      } catch (error: Throwable) {
        key.fill(0)
        throw error
      }
    return try {
      val address = EvmKeys.addressFromKeyBytes(key)
      storeActiveBytes(WalletSecretSlot.API_PRIVATE_KEY, hex, prompt)
      preferences.setApiWallet(address)
      address
    } finally {
      key.fill(0)
      hex.fill(0)
    }
  }

  /** An agent key is checked before it's stored, so a rejected key never replaces a working one. */
  override suspend fun importApiWallet(
    key: String,
    prompt: VaultPrompt,
    verify: suspend (address: String) -> Unit,
  ): String {
    val normalized = runCatching {
      EvmKeys.normalizePrivateKey(key)
    }
      .getOrElse { throw IllegalArgumentException("Enter the API wallet’s private key.") }
    val address = EvmKeys.address(normalized)
    verify(address)
    val saved = findStandaloneApiProfile(address) { stored, expected -> stored.sameAs(expected) }
    val id = saved?.id ?: "api_$address"
    storeProfileText(WalletSecretSlot.API_PRIVATE_KEY, id, normalized, prompt)
    registerStandaloneApiProfile(id, address, saved)
    return address
  }

  override suspend fun discardApiWallet(prompt: VaultPrompt) =
    removeActiveApiWallet(prompt, requireFreshAuthorization = false)

  override suspend fun <T> withOwnerSigner(
    prompt: VaultPrompt,
    block: suspend (EvmSigner) -> T,
  ): T = withSigner(WalletSecretSlot.OWNER_MNEMONIC, prompt, block)

  override suspend fun <T> withAgentSigner(
    prompt: VaultPrompt,
    block: suspend (EvmSigner) -> T,
  ): T = withSigner(WalletSecretSlot.API_PRIVATE_KEY, prompt, block)

  /** Backgrounding cancels the block, so a key can never sign for an unattended app. */
  private suspend fun <T> withSigner(
    slot: WalletSecretSlot,
    prompt: VaultPrompt,
    block: suspend (EvmSigner) -> T,
  ): T {
    val generation = authorizationGeneration
    val raw = readActiveBytes(slot, prompt)
    val keyBytes =
      try {
        decodeSignerKeyBytes(slot, raw)
      } finally {
        raw.fill(0)
      }
    return try {
      FastKryptoSigner(keyBytes).use { signer ->
        val expected =
          preferences.values.first().let {
            if (slot == WalletSecretSlot.OWNER_MNEMONIC) it.ownerAddress else it.apiWalletAddress
          }
        check(expected.sameAs(signer.address)) { "The stored key doesn’t match this account" }
        venueVault.whileAuthorized(generation) { block(signer) }
      }
    } finally {
      keyBytes.fill(0)
    }
  }

  private fun decodeSignerKeyBytes(slot: WalletSecretSlot, raw: ByteArray): ByteArray {
    if (slot == WalletSecretSlot.API_PRIVATE_KEY) {
      return decodeHexBytes(raw, "Private key")
    }
    return runCatching { decodeHexBytes(raw, "Private key") }
      .getOrElse { EvmKeys.derivePrivateKeyBytes(raw.decodeToString()) }
  }

  override suspend fun exportOwnerMnemonic(prompt: VaultPrompt): String =
    exportValidated(WalletSecretSlot.OWNER_MNEMONIC, prompt) {
      HyperliquidCredentialParser.normalize(it)
    }

  override suspend fun exportApiWallet(prompt: VaultPrompt): String =
    exportValidated(WalletSecretSlot.API_PRIVATE_KEY, prompt, EvmKeys::normalizePrivateKey)
}
