package xyz.mcxross.flare.venue.jupiter

import kotlinx.coroutines.flow.first
import xyz.mcxross.flare.data.OwnerBackup
import xyz.mcxross.flare.data.VaultWalletRepository
import xyz.mcxross.flare.jupiter.solana.FastKryptoSolanaSigner
import xyz.mcxross.flare.jupiter.solana.SolanaAddress
import xyz.mcxross.flare.jupiter.solana.SolanaKeys
import xyz.mcxross.flare.jupiter.solana.SolanaSigner
import xyz.mcxross.flare.security.ForegroundWalletVault
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.security.WalletSecretSlot
import xyz.mcxross.flare.store.AppPreferences

/**
 * Solana wallet repository storing either a BIP-39 recovery phrase (`m/44'/501'/0'/0'`) or a
 * canonical Base58 Ed25519 secret key inside the platform secure vault.
 */
class JupiterWalletRepository(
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
    val canonical = JupiterCredentialParser.normalize(phrase)
    val signer = FastKryptoSolanaSigner.fromCredential(canonical)
    val address = signer.use { it.address.base58 }
    return saveImportedOwner(address, canonical, prompt)
  }

  override suspend fun createApiWallet(prompt: VaultPrompt): String =
    profile.first().ownerAddress
      ?: throw IllegalStateException("Create or import a Solana wallet first.")

  override suspend fun importApiWallet(
    key: String,
    prompt: VaultPrompt,
    verify: suspend (address: String) -> Unit,
  ): String = throw UnsupportedOperationException("Solana wallet signs directly without API keys.")

  override suspend fun exportOwnerMnemonic(prompt: VaultPrompt): String =
    exportValidated(WalletSecretSlot.OWNER_MNEMONIC, prompt) { raw ->
      JupiterCredentialParser.normalize(raw)
    }

  override suspend fun exportApiWallet(prompt: VaultPrompt): String =
    throw UnsupportedOperationException("Jupiter on Solana signs with your wallet directly.")

  suspend fun <T> withOwnerSigner(prompt: VaultPrompt, block: suspend (SolanaSigner) -> T): T {
    val generation = authorizationGeneration
    val raw = readActiveBytes(WalletSecretSlot.OWNER_MNEMONIC, prompt)
    val text =
      try {
        raw.decodeToString()
      } finally {
        raw.fill(0)
      }
    return FastKryptoSolanaSigner.fromCredential(text).use { signer ->
      val expected = preferences.values.first().ownerAddress
      check(
        expected != null && JupiterCredentialParser.sameAddress(expected, signer.address.base58),
      ) {
        "Stored Solana key does not match the active wallet"
      }
      venueVault.whileAuthorized(generation) { block(signer) }
    }
  }
}
