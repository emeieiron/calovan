package com.calovan.app.solana

import xyz.mcxross.fastkrypto.SignatureScheme
import xyz.mcxross.fastkrypto.ed25519GenerateKeypair
import xyz.mcxross.fastkrypto.ed25519PublicKeyFromPrivate
import xyz.mcxross.fastkrypto.mnemonicDerivePrivateKey
import xyz.mcxross.fastkrypto.mnemonicGenerate
import xyz.mcxross.fastkrypto.mnemonicValidate

private val Whitespace = Regex("\\s+")

/**
 * Solana key derivation, parsing, and canonicalization powered by `fastkrypto`.
 *
 * Uses BIP-39 mnemonics with SLIP-0010 Ed25519 derivation along Phantom/Solflare's standard account
 * path (`m/44'/501'/0'/0'`), plus Solana secret-key import (64-byte Base58, 32-byte Base58 seed,
 * Solana CLI JSON byte array, or `0x`-prefixed hex).
 */
object SolanaKeys {
  const val DEFAULT_ACCOUNT_INDEX: Int = 0
  const val SEED_LENGTH: Int = 32
  const val FULL_SECRET_KEY_LENGTH: Int = 64

  fun derivationPath(accountIndex: Int = DEFAULT_ACCOUNT_INDEX): String {
    require(accountIndex >= 0) { "Solana derivation accountIndex must be >= 0" }
    return "m/44'/501'/$accountIndex'/0'"
  }

  fun generateMnemonic(wordCount: UInt = 12u): String = mnemonicGenerate(wordCount)

  fun validateMnemonic(phrase: String): Boolean = runCatching {
    mnemonicValidate(normalizeMnemonic(phrase))
  }
    .getOrDefault(false)

  fun normalizeMnemonic(phrase: String): String =
    phrase.trim().split(Whitespace).filter { it.isNotEmpty() }.joinToString(" ")

  /**
   * Derives a 32-byte Ed25519 private seed from a BIP-39 mnemonic at
   * `m/44'/501'/{accountIndex}'/0'`. Caller is responsible for zeroing the returned array once
   * wrapped in a signer.
   */
  fun derivePrivateKeySeedFromMnemonic(
    phrase: String,
    passphrase: String = "",
    accountIndex: Int = DEFAULT_ACCOUNT_INDEX,
  ): ByteArray {
    val normalized = normalizeMnemonic(phrase)
    require(normalized.isNotEmpty()) { "Recovery phrase cannot be empty" }
    require(mnemonicValidate(normalized)) { "Invalid BIP-39 recovery phrase" }
    val derived =
      mnemonicDerivePrivateKey(
        phrase = normalized,
        passphrase = passphrase,
        scheme = SignatureScheme.ED25519,
        path = derivationPath(accountIndex),
      )
    require(derived.size == SEED_LENGTH) {
      "Expected 32-byte derived Solana seed, got ${derived.size}"
    }
    require(!isAllZero(derived)) { "Derived Solana private key cannot be zero" }
    return derived
  }

  /**
   * Parses a Solana secret key string into a 32-byte Ed25519 seed.
   *
   * Supported formats:
   * - Solana 64-byte Base58 `[seed(32) || pubkey(32)]` (verifies public key consistency)
   * - 32-byte Base58 seed
   * - Solana CLI JSON array (`[1,2,...,64]` or 32 integers)
   * - `0x`-prefixed hex (64 hex chars for 32-byte seed, or 128 hex chars for 64-byte keypair)
   */
  fun parsePrivateKeySeed(raw: String): ByteArray {
    val trimmed = raw.trim()
    require(trimmed.isNotEmpty()) { "Solana private key cannot be empty" }

    val decoded: ByteArray =
      when {
        trimmed.startsWith("[") && trimmed.endsWith("]") -> parseJsonByteArray(trimmed)
        trimmed.startsWith("0x", ignoreCase = true) -> decodeHex(trimmed.drop(2))
        else ->
          runCatching { Base58.decode(trimmed) }
            .getOrElse { throw IllegalArgumentException("Invalid Solana private key format") }
      }

    return try {
      extractAndValidateSeed(decoded)
    } finally {
      decoded.fill(0)
    }
  }

  /** Canonicalizes user credential input before storing in platform secure storage. */
  fun canonicalizeCredential(raw: String): String {
    val trimmed = raw.trim()
    require(trimmed.isNotEmpty()) { "Solana credential cannot be empty" }
    if (trimmed.contains(' ') || trimmed.contains('\n') || trimmed.contains('\t')) {
      val normalized = normalizeMnemonic(trimmed)
      val seed = derivePrivateKeySeedFromMnemonic(normalized)
      seed.fill(0)
      return normalized
    }
    val seed = parsePrivateKeySeed(trimmed)
    return try {
      val publicKey = ed25519PublicKeyFromPrivate(seed)
      Base58.encode(seed + publicKey)
    } finally {
      seed.fill(0)
    }
  }

  fun publicKeyFromSeed(seed32: ByteArray): ByteArray {
    require(seed32.size == SEED_LENGTH) { "Solana seed must be 32 bytes" }
    return ed25519PublicKeyFromPrivate(seed32)
  }

  fun generateKeypairBase58(): Pair<SolanaAddress, String> {
    val generated = ed25519GenerateKeypair()
    val address = SolanaAddress.fromBytes(generated.publicKey)
    val secretBytes = generated.privateKey + generated.publicKey
    return try {
      address to Base58.encode(secretBytes)
    } finally {
      generated.privateKey.fill(0)
      secretBytes.fill(0)
    }
  }

  private fun extractAndValidateSeed(decoded: ByteArray): ByteArray {
    val seed =
      when (decoded.size) {
        SEED_LENGTH -> decoded.copyOf()
        FULL_SECRET_KEY_LENGTH -> {
          val candidateSeed = decoded.copyOfRange(0, SEED_LENGTH)
          val claimedPubKey = decoded.copyOfRange(SEED_LENGTH, FULL_SECRET_KEY_LENGTH)
          val derivedPubKey = ed25519PublicKeyFromPrivate(candidateSeed)
          if (!derivedPubKey.contentEquals(claimedPubKey)) {
            candidateSeed.fill(0)
            throw IllegalArgumentException("Solana 64-byte secret key public component mismatch")
          }
          candidateSeed
        }
        else ->
          throw IllegalArgumentException(
            "Solana secret key must be 32 or 64 bytes, got ${decoded.size}",
          )
      }
    if (isAllZero(seed)) {
      seed.fill(0)
      throw IllegalArgumentException("Solana private key cannot be all zeros")
    }
    return seed
  }

  private fun parseJsonByteArray(jsonArray: String): ByteArray {
    val body = jsonArray.removePrefix("[").removeSuffix("]").trim()
    require(body.isNotEmpty()) { "Solana JSON key array cannot be empty" }
    val parts = body.split(",")
    require(parts.size == SEED_LENGTH || parts.size == FULL_SECRET_KEY_LENGTH) {
      "Solana JSON key array must have 32 or 64 bytes, got ${parts.size}"
    }
    val out = ByteArray(parts.size)
    for (i in parts.indices) {
      val value =
        parts[i].trim().toIntOrNull()
          ?: throw IllegalArgumentException("Invalid integer byte in Solana JSON key array")
      require(value in 0..255) { "Solana JSON key byte out of 0..255 range" }
      out[i] = value.toByte()
    }
    return out
  }

  private fun decodeHex(hex: String): ByteArray {
    require(hex.length == SEED_LENGTH * 2 || hex.length == FULL_SECRET_KEY_LENGTH * 2) {
      "Hex Solana private key must be 64 or 128 hex characters"
    }
    return ByteArray(hex.length / 2) { index ->
      val high = hexDigit(hex[index * 2])
      val low = hexDigit(hex[index * 2 + 1])
      ((high shl 4) or low).toByte()
    }
  }

  private fun hexDigit(c: Char): Int =
    when (c) {
      in '0'..'9' -> c - '0'
      in 'a'..'f' -> c - 'a' + 10
      in 'A'..'F' -> c - 'A' + 10
      else -> throw IllegalArgumentException("Invalid hex character in Solana private key")
    }

  private fun isAllZero(bytes: ByteArray): Boolean = bytes.all { it.toInt() == 0 }
}
