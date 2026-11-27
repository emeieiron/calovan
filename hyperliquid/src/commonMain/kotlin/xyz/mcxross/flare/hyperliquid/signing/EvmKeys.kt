package xyz.mcxross.flare.hyperliquid.signing

import xyz.mcxross.fastkrypto.SignatureScheme
import xyz.mcxross.fastkrypto.mnemonicDerivePrivateKey
import xyz.mcxross.fastkrypto.mnemonicGenerate
import xyz.mcxross.fastkrypto.mnemonicValidate
import xyz.mcxross.fastkrypto.secp256k1GenerateKeypair

/**
 * EVM wallet keys as Ethereum wallets make them: an English BIP-39 recovery phrase derived at
 * [DERIVATION_PATH], or a raw secp256k1 key written as `0x` and 64 hex digits. Errors never quote
 * their input, which may be key material.
 */
object EvmKeys {
  /** The first account of a BIP-44 Ethereum wallet. */
  const val DERIVATION_PATH: String = "m/44'/60'/0'/0/0"

  private val Whitespace = Regex("\\s+")
  private val PrivateKeyHex = Regex("(?:0[xX])?[0-9a-fA-F]{64}")
  private val WordCounts = setOf(12, 15, 18, 21, 24)

  /** A new phrase from FastKrypto's secure randomness. */
  fun generateMnemonic(words: Int = 12): String {
    require(words in WordCounts) { "A recovery phrase has 12, 15, 18, 21 or 24 words" }
    return mnemonicGenerate(words.toUInt())
  }

  /** Raw 32-byte secp256k1 private key generated from FastKrypto's secure randomness. */
  fun generatePrivateKeyBytes(): ByteArray {
    val key = secp256k1GenerateKeypair().privateKey
    if (key.size != FastKryptoSigner.PRIVATE_KEY_SIZE) {
      key.fill(0)
      throw IllegalStateException("Key generation failed")
    }
    return key
  }

  /** Encodes a validated 32-byte private key as ASCII `0x` + 64 lowercase hex bytes. */
  fun encodePrivateKeyHexBytes(privateKey: ByteArray): ByteArray =
    FastKryptoSigner(privateKey).use { privateKey.toHex0xBytes() }

  /**
   * A new secp256k1 key from FastKrypto's secure randomness, as `0x` and 64 lower-case hex digits.
   */
  fun generatePrivateKey(): String {
    val key = generatePrivateKeyBytes()
    return try {
      key.toHex0x()
    } finally {
      key.fill(0)
    }
  }

  /** Lower-case words separated by single spaces. */
  fun normalizeMnemonic(phrase: String): String =
    phrase.trim().lowercase().split(Whitespace).joinToString(" ")

  fun isValidMnemonic(phrase: String): Boolean = runCatching {
    mnemonicValidate(normalizeMnemonic(phrase))
  }
    .getOrDefault(false)

  /** Derives the raw 32-byte key at [DERIVATION_PATH] from [phrase]. Caller must zero the array. */
  fun derivePrivateKeyBytes(phrase: String): ByteArray {
    require(isValidMnemonic(phrase)) { "Invalid recovery phrase" }
    val key =
      try {
        mnemonicDerivePrivateKey(
          normalizeMnemonic(phrase),
          "",
          SignatureScheme.SECP256K1,
          DERIVATION_PATH,
        )
      } catch (error: Exception) {
        throw IllegalArgumentException("The recovery phrase couldn’t be read")
      }
    if (key.size != FastKryptoSigner.PRIVATE_KEY_SIZE) {
      key.fill(0)
      throw IllegalArgumentException("The recovery phrase couldn’t be read")
    }
    return key
  }

  /** The key at [DERIVATION_PATH], as `0x` and 64 lower-case hex digits. */
  fun privateKeyFromMnemonic(phrase: String): String {
    val key = derivePrivateKeyBytes(phrase)
    return try {
      key.toHex0x()
    } finally {
      key.fill(0)
    }
  }

  /** `0x` and 64 lower-case hex digits, for a valid secp256k1 key with or without the prefix. */
  fun normalizePrivateKey(privateKeyHex: String): String {
    val trimmed = privateKeyHex.trim()
    require(PrivateKeyHex.matches(trimmed)) { "A private key is 64 hex digits" }
    val normalized = "0x" + trimmed.takeLast(64).lowercase()
    FastKryptoSigner.fromHex(normalized).use {}
    return normalized
  }

  /** The EIP-55 checksummed address of raw 32-byte key material. */
  fun addressFromKeyBytes(privateKey: ByteArray): String =
    FastKryptoSigner(privateKey).use { EvmAddress.checksum(it.address) }

  /** The EIP-55 checksummed address of a private key. */
  fun address(privateKeyHex: String): String =
    FastKryptoSigner.fromHex(privateKeyHex).use { EvmAddress.checksum(it.address) }
}
