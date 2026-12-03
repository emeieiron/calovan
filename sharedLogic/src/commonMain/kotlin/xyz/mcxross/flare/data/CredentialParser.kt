package xyz.mcxross.flare.data

/** Format detection is local. A key's owner/API permissions cannot be inferred from its bytes. */
enum class CredentialFormat {
  RECOVERY_PHRASE,
  PRIVATE_KEY,
  UNKNOWN,
}

/**
 * Recognizes the recovery phrases and private keys the exchange accepts. Each venue binds its own:
 * key formats and the address a key signs as differ between chains.
 */
interface CredentialParser {
  /** What [input] looks like, without validating it. */
  fun detect(input: String): CredentialFormat

  /**
   * The canonical form of a phrase or key, as stored in the vault. Throws
   * [IllegalArgumentException] when [input] isn't valid.
   */
  fun normalize(input: String): String

  /** The address a private key signs as, or null when [input] isn't a valid key. */
  fun keyAddress(input: String): String?

  /**
   * Whether two addresses name the same account, however each is written (case, padding). False
   * when either isn't a valid address.
   */
  fun sameAddress(first: String, second: String): Boolean

  /** Whether [input] is an account address on the venue's chain, such as a withdrawal recipient. */
  fun isAddress(input: String): Boolean
}

/** Standard BIP-39 recovery phrase lengths shared across all venue credential parsers. */
val BIP39_WORD_COUNTS: Set<Int> = setOf(12, 15, 18, 21, 24)

/** A 64-digit hexadecimal private key with an optional `0x`/`0X` prefix. */
val HEX_PRIVATE_KEY_64_REGEX: Regex = Regex("(?:0[xX])?[0-9a-fA-F]{64}")

val CREDENTIAL_WHITESPACE_REGEX: Regex = Regex("\\s+")

/** Whether [trimmed] has a valid BIP-39 word count without blank segments. */
fun looksLikeRecoveryPhrase(trimmed: String): Boolean {
  if (trimmed.isEmpty()) return false
  val words = trimmed.split(CREDENTIAL_WHITESPACE_REGEX)
  return words.size in BIP39_WORD_COUNTS && words.none { it.isBlank() }
}

/** Collapses surrounding and internal whitespace and lowercases a recovery phrase. */
fun normalizePhraseWhitespace(input: String): String =
  input.trim().lowercase().replace(CREDENTIAL_WHITESPACE_REGEX, " ")
