package xyz.mcxross.flare.venue.phoenix

import kotlinx.coroutines.flow.first
import xyz.mcxross.flare.data.OwnerBackup
import xyz.mcxross.flare.data.VaultWalletRepository
import xyz.mcxross.flare.security.ForegroundWalletVault
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.security.WalletSecretSlot
import xyz.mcxross.flare.solana.FastKryptoSolanaSigner
import xyz.mcxross.flare.solana.SolanaAddress
import xyz.mcxross.flare.solana.SolanaKeys
import xyz.mcxross.flare.solana.SolanaSigner
import xyz.mcxross.flare.store.AppPreferences

/**
 * Solana wallet repository for Phoenix Perpetuals supporting both:
 * - Direct owner signing (`OWNER_MNEMONIC` — BIP-39 `m/44'/501'/0'/0'` or Ed25519 private key)
 * - Optional delegated device trading key (`API_PRIVATE_KEY` — authorized via `DelegateTrader`)
 */
class PhoenixWalletRepository(
  venueVault: VenueWalletVault,
  preferences: AppPreferences,
) : VaultWalletRepository(venueVault, preferences) {
  constructor(
    vault: ForegroundWalletVault,
    preferences: AppPreferences,
  ) : this(VenueWalletVault(vault), preferences)

  override suspend fun createOwner(prompt: VaultPrompt): OwnerBackup {
    val phrase = SolanaKeys.generateMnemonic()
    val seed = SolanaKeys.derivePrivateKeySeedFromMnemonic(phrase)
    val address =
      try {
        SolanaAddress.fromBytes(SolanaKeys.publicKeyFromSeed(seed)).base58
      } finally {
        seed.fill(0)
      }
    return saveCreatedOwner(address, phrase, prompt)
  }

  override suspend fun importOwner(phrase: String, prompt: VaultPrompt): String {
    val canonical = PhoenixCredentialParser.normalize(phrase)
    val address = FastKryptoSolanaSigner.fromCredential(canonical).use { it.address.base58 }
    return saveImportedOwner(address, canonical, prompt)
  }

  override suspend fun createApiWallet(prompt: VaultPrompt): String =
    profile.first().apiWalletAddress ?: newApiWallet(prompt)

  suspend fun newApiWallet(prompt: VaultPrompt): String {
    val (address, secretBase58) = SolanaKeys.generateKeypairBase58()
    val bytes = secretBase58.encodeToByteArray()
    return try {
      storeActiveBytes(WalletSecretSlot.API_PRIVATE_KEY, bytes, prompt)
      preferences.setApiWallet(address.base58)
      address.base58
    } finally {
      bytes.fill(0)
    }
  }

  override suspend fun importApiWallet(
    key: String,
    prompt: VaultPrompt,
    verify: suspend (address: String) -> Unit,
  ): String {
    val normalized = runCatching {
      SolanaKeys.canonicalizeCredential(key)
    }
      .getOrElse { throw IllegalArgumentException("Enter a valid Solana delegated private key.") }
    val address = FastKryptoSolanaSigner.fromPrivateKey(normalized).use { it.address.base58 }
    verify(address)
    val saved =
      findStandaloneApiProfile(address) { stored, expected ->
        stored != null && PhoenixCredentialParser.sameAddress(stored, expected)
      }
    val id = saved?.id ?: "api_$address"
    storeProfileText(WalletSecretSlot.API_PRIVATE_KEY, id, normalized, prompt)
    registerStandaloneApiProfile(id, address, saved)
    return address
  }

  suspend fun discardApiWallet(prompt: VaultPrompt) =
    removeActiveApiWallet(prompt, requireFreshAuthorization = false)

  override suspend fun exportOwnerMnemonic(prompt: VaultPrompt): String =
    exportValidated(WalletSecretSlot.OWNER_MNEMONIC, prompt) { raw ->
      PhoenixCredentialParser.normalize(raw)
    }

  override suspend fun exportApiWallet(prompt: VaultPrompt): String =
    exportValidated(WalletSecretSlot.API_PRIVATE_KEY, prompt) { raw ->
      SolanaKeys.canonicalizeCredential(raw)
    }

  suspend fun <T> withOwnerSigner(prompt: VaultPrompt, block: suspend (SolanaSigner) -> T): T =
    withSlotSigner(WalletSecretSlot.OWNER_MNEMONIC, prompt, block)

  suspend fun <T> withDelegatedSigner(prompt: VaultPrompt, block: suspend (SolanaSigner) -> T): T =
    withSlotSigner(WalletSecretSlot.API_PRIVATE_KEY, prompt, block)

  /**
   * Signs with the delegated device trading key when [useDelegated] is true and a delegated key is
   * active, otherwise falls back to direct owner signing.
   */
  suspend fun <T> withTradingSigner(
    useDelegated: Boolean,
    prompt: VaultPrompt,
    block: suspend (signer: SolanaSigner, delegated: Boolean) -> T,
  ): T {
    val saved = preferences.values.first()
    val canDelegate = useDelegated && !saved.apiWalletAddress.isNullOrBlank()
    return if (canDelegate) {
      withDelegatedSigner(prompt) { signer -> block(signer, true) }
    } else {
      withOwnerSigner(prompt) { signer -> block(signer, false) }
    }
  }

  private suspend fun <T> withSlotSigner(
    slot: WalletSecretSlot,
    prompt: VaultPrompt,
    block: suspend (SolanaSigner) -> T,
  ): T {
    val generation = authorizationGeneration
    val raw = readActiveBytes(slot, prompt)
    val text =
      try {
        raw.decodeToString()
      } finally {
        raw.fill(0)
      }
    val signer =
      if (slot == WalletSecretSlot.API_PRIVATE_KEY) {
        FastKryptoSolanaSigner.fromPrivateKey(text)
      } else {
        FastKryptoSolanaSigner.fromCredential(text)
      }
    return signer.use { active ->
      val saved = preferences.values.first()
      val expected =
        if (slot == WalletSecretSlot.OWNER_MNEMONIC) saved.ownerAddress else saved.apiWalletAddress
      check(
        expected != null && PhoenixCredentialParser.sameAddress(expected, active.address.base58),
      ) {
        "Stored Solana key does not match the active Phoenix wallet"
      }
      venueVault.whileAuthorized(generation) { block(active) }
    }
  }
}
