package xyz.mcxross.flare.venue.decibel

import kotlinx.coroutines.flow.first
import xyz.mcxross.flare.data.OwnerBackup
import xyz.mcxross.flare.data.VaultWalletRepository
import xyz.mcxross.flare.security.ForegroundWalletVault
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.security.WalletSecretSlot
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.kaptos.account.Account
import xyz.mcxross.kaptos.account.Ed25519Account
import xyz.mcxross.kaptos.account.SingleKeyAccount
import xyz.mcxross.kaptos.core.crypto.Aip80PrivateKey
import xyz.mcxross.kaptos.core.crypto.AnyPublicKey
import xyz.mcxross.kaptos.core.crypto.Ed25519PrivateKey
import xyz.mcxross.kaptos.core.crypto.Ed25519PublicKey
import xyz.mcxross.kaptos.core.crypto.MnemonicPhrase
import xyz.mcxross.kaptos.core.crypto.MnemonicWordCount
import xyz.mcxross.kaptos.core.crypto.PublicKey
import xyz.mcxross.kaptos.core.crypto.Secp256k1PrivateKey
import xyz.mcxross.kaptos.core.crypto.Secp256k1PublicKey

/**
 * Aptos keys in the platform vault: the owner as a recovery phrase (or AIP-80 key) and the trading
 * key as an AIP-80 key, under the vault's shared slot names. One instance serves both the neutral
 * [xyz.mcxross.flare.data.WalletRepository] and Decibel's [AptosSigningWallet].
 */
class DefaultWalletRepository(
  venueVault: VenueWalletVault,
  preferences: AppPreferences,
) : VaultWalletRepository(venueVault, preferences), AptosSigningWallet {
  constructor(
    vault: ForegroundWalletVault,
    preferences: AppPreferences,
  ) : this(VenueWalletVault(vault), preferences)

  override suspend fun createOwner(prompt: VaultPrompt): OwnerBackup {
    val mnemonic = MnemonicPhrase.generate(MnemonicWordCount.Words12)
    val phrase = mnemonic.reveal()
    val account = Ed25519Account.fromMnemonic(mnemonic)
    return try {
      saveCreatedOwner(
        address = account.accountAddress.toString(),
        phrase = phrase,
        prompt = prompt,
        ownerPublicKey = encodeAptosPublicKey(account.publicKey),
      )
    } finally {
      account.close()
    }
  }

  override suspend fun importOwner(phrase: String, prompt: VaultPrompt): String {
    val credential = DecibelCredentialParser.normalize(phrase)
    val account = ownerAccount(credential)
    return try {
      saveImportedOwner(
        address = account.accountAddress.toString(),
        credential = credential,
        prompt = prompt,
        ownerPublicKey = encodeAptosPublicKey(account.publicKey),
      )
    } finally {
      account.close()
    }
  }

  override suspend fun createApiWallet(prompt: VaultPrompt): String {
    profile.first().apiWalletAddress?.let {
      return it
    }
    val privateKey = Ed25519PrivateKey.generate()
    val account =
      try {
        Ed25519Account(privateKey)
      } catch (error: Throwable) {
        privateKey.clear()
        throw error
      }
    return try {
      saveActiveApiWallet(account.accountAddress.toString(), privateKey.toAip80().value, prompt)
    } finally {
      account.close()
      privateKey.clear()
    }
  }

  override suspend fun importApiWallet(
    key: String,
    prompt: VaultPrompt,
    verify: suspend (address: String) -> Unit,
  ): String = importAptosApiWallet(key, prompt) { verify(it.accountAddress.toString()) }

  override suspend fun importAptosApiWallet(
    key: String,
    prompt: VaultPrompt,
    verify: suspend (Account) -> Unit,
  ): String {
    val validated = Aip80PrivateKey.parse(DecibelCredentialParser.normalize(key))
    val account = keyAccount(validated.value)
    return try {
      val address = account.accountAddress.toString()
      val saved = findStandaloneApiProfile(address)
      val id = saved?.id ?: "api_$address"
      storeProfileText(WalletSecretSlot.API_PRIVATE_KEY, id, validated.value, prompt)
      try {
        verify(account)
      } catch (error: Throwable) {
        if (saved == null) {
          removeProfileSecret(
            WalletSecretSlot.API_PRIVATE_KEY,
            id,
            prompt.copy(requireFreshAuthorization = false),
          )
        }
        throw error
      }
      registerStandaloneApiProfile(id, address, saved)
      address
    } finally {
      account.close()
    }
  }

  override suspend fun exportOwnerMnemonic(prompt: VaultPrompt): String =
    exportValidated(WalletSecretSlot.OWNER_MNEMONIC, prompt) {
      DecibelCredentialParser.normalize(it)
    }

  override suspend fun exportApiWallet(prompt: VaultPrompt): String =
    exportValidated(WalletSecretSlot.API_PRIVATE_KEY, prompt, Aip80PrivateKey::parse)

  override suspend fun <T> withOwnerAccount(
    prompt: VaultPrompt,
    block: suspend (Account) -> T,
  ): T = withAccount(WalletSecretSlot.OWNER_MNEMONIC, prompt, ::ownerAccount, block)

  override suspend fun <T> withApiAccount(
    prompt: VaultPrompt,
    block: suspend (Account) -> T,
  ): T = withAccount(WalletSecretSlot.API_PRIVATE_KEY, prompt, ::keyAccount, block)

  /** Backgrounding cancels the block, so a key can never sign for an unattended app. */
  private suspend fun <T> withAccount(
    slot: WalletSecretSlot,
    prompt: VaultPrompt,
    open: (String) -> Account,
    block: suspend (Account) -> T,
  ): T {
    val generation = authorizationGeneration
    val account = open(readActiveText(slot, prompt))
    return try {
      if (slot == WalletSecretSlot.OWNER_MNEMONIC) {
        val actualAddress = account.accountAddress.toString()
        val encodedPubKey = encodeAptosPublicKey(account.publicKey)
        val current = preferences.values.first()
        if (current.ownerAddress != actualAddress && current.activeProfileId.startsWith("owner_")) {
          preferences.setOwnerWallet(actualAddress, current.ownerBackupConfirmed, encodedPubKey)
        } else if (current.ownerPublicKey == null && encodedPubKey != null) {
          preferences.setOwnerPublicKey(encodedPubKey)
        }
      }
      venueVault.whileAuthorized(generation) { block(account) }
    } finally {
      account.close()
    }
  }
}

private fun ownerAccount(credential: String): Account =
  if (credential.startsWith("ed25519-priv-") || credential.startsWith("secp256k1-priv-")) {
    keyAccount(credential)
  } else {
    Ed25519Account.fromMnemonic(MnemonicPhrase.parse(credential))
  }

internal fun keyAccount(aip80: String): Account =
  if (aip80.startsWith("secp256k1-priv-")) {
    SingleKeyAccount(Secp256k1PrivateKey.fromAip80(aip80))
  } else {
    Ed25519Account(Ed25519PrivateKey.fromAip80(aip80))
  }

internal fun encodeAptosPublicKey(publicKey: PublicKey): String? =
  when (publicKey) {
    is Ed25519PublicKey -> "ed25519:$publicKey"
    is AnyPublicKey ->
      when (val inner = publicKey.publicKey) {
        is Ed25519PublicKey -> "any_ed25519:$inner"
        is Secp256k1PublicKey -> "any_secp256k1:$inner"
        else -> null
      }
    else -> null
  }

internal fun decodeAptosPublicKey(encoded: String): PublicKey? = runCatching {
  when {
    encoded.startsWith("ed25519:") -> Ed25519PublicKey(encoded.removePrefix("ed25519:"))
    encoded.startsWith("any_ed25519:") ->
      AnyPublicKey(Ed25519PublicKey(encoded.removePrefix("any_ed25519:")))
    encoded.startsWith("any_secp256k1:") ->
      AnyPublicKey(Secp256k1PublicKey(encoded.removePrefix("any_secp256k1:")))
    else -> null
  }
}
  .getOrNull()
