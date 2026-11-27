package xyz.mcxross.flare.venue.jupiter

import xyz.mcxross.flare.data.CredentialFormat
import xyz.mcxross.flare.data.CredentialParser
import xyz.mcxross.flare.jupiter.solana.SolanaAddress
import xyz.mcxross.flare.jupiter.solana.SolanaKeys

/**
 * Solana credentials: BIP-39 recovery phrases (`m/44'/501'/0'/0'`) and Ed25519 secret keys (Base58
 * 64-byte keypairs, Base58 32-byte seeds, Solana CLI JSON byte arrays, or `0x` hex).
 */
object JupiterCredentialParser : CredentialParser {
  private val Whitespace = Regex("\\s+")
  private val PhraseLengths = setOf(12, 15, 18, 21, 24)

  override fun detect(input: String): CredentialFormat {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return CredentialFormat.UNKNOWN
    if (trimmed.startsWith("[") && trimmed.endsWith("]")) return CredentialFormat.PRIVATE_KEY
    if (trimmed.startsWith("0x", ignoreCase = true)) return CredentialFormat.PRIVATE_KEY
    val words = trimmed.split(Whitespace)
    if (words.size in PhraseLengths && words.none { it.isBlank() }) {
      return CredentialFormat.RECOVERY_PHRASE
    }
    if (runCatching { SolanaKeys.parsePrivateKeySeed(trimmed) }.isSuccess) {
      return CredentialFormat.PRIVATE_KEY
    }
    return CredentialFormat.UNKNOWN
  }

  override fun normalize(input: String): String =
    when (detect(input)) {
      CredentialFormat.RECOVERY_PHRASE ->
        SolanaKeys.normalizeMnemonic(input).also { normalized ->
          require(SolanaKeys.validateMnemonic(normalized)) {
            "Enter a valid recovery phrase or Solana private key."
          }
        }
      CredentialFormat.PRIVATE_KEY ->
        runCatching { SolanaKeys.canonicalizeCredential(input) }
          .getOrElse {
            throw IllegalArgumentException("Enter a valid recovery phrase or Solana private key.")
          }
      CredentialFormat.UNKNOWN ->
        throw IllegalArgumentException("Enter a valid recovery phrase or Solana private key.")
    }

  override fun keyAddress(input: String): String? =
    if (detect(input) != CredentialFormat.PRIVATE_KEY) null
    else {
      runCatching {
        val seed = SolanaKeys.parsePrivateKeySeed(input)
        try {
          SolanaAddress.fromBytes(SolanaKeys.publicKeyFromSeed(seed)).base58
        } finally {
          seed.fill(0)
        }
      }
        .getOrNull()
    }

  /** Solana Base58 addresses are case-sensitive canonical 32-byte keys. */
  override fun sameAddress(first: String, second: String): Boolean {
    val a = first.trim()
    val b = second.trim()
    return isAddress(a) && isAddress(b) && a == b
  }

  override fun isAddress(input: String): Boolean = SolanaAddress.isValid(input)
}
