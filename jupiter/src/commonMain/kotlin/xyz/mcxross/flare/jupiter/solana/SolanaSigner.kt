package xyz.mcxross.flare.jupiter.solana

import xyz.mcxross.fastkrypto.ed25519PublicKeyFromPrivate
import xyz.mcxross.fastkrypto.ed25519Sign
import xyz.mcxross.fastkrypto.ed25519Verify

/** Ed25519 transaction signer for Solana using `fastkrypto`. */
interface SolanaSigner : AutoCloseable {
  val publicKeyBytes: ByteArray
  val address: SolanaAddress

  fun sign(message: ByteArray): ByteArray
}

class FastKryptoSolanaSigner
private constructor(
  private val privateKeySeed: ByteArray,
  private val publicKey: ByteArray,
) : SolanaSigner {
  private var closed: Boolean = false

  override val publicKeyBytes: ByteArray
    get() = publicKey.copyOf()

  override val address: SolanaAddress = SolanaAddress.fromBytes(publicKey)

  override fun sign(message: ByteArray): ByteArray {
    check(!closed) { "Solana signer has been closed" }
    val signature = ed25519Sign(privateKey = privateKeySeed, message = message)
    require(signature.size == 64) {
      "Expected 64-byte Ed25519 signature, got ${signature.size}"
    }
    check(ed25519Verify(publicKey = publicKey, message = message, signature = signature)) {
      "Ed25519 signature self-verification failed"
    }
    return signature
  }

  override fun close() {
    if (!closed) {
      privateKeySeed.fill(0)
      closed = true
    }
  }

  companion object {
    fun fromSeed(seed32: ByteArray): FastKryptoSolanaSigner {
      require(seed32.size == SolanaKeys.SEED_LENGTH) { "Solana seed must be 32 bytes" }
      val seedCopy = seed32.copyOf()
      return try {
        val publicKey = ed25519PublicKeyFromPrivate(seedCopy)
        FastKryptoSolanaSigner(seedCopy, publicKey)
      } catch (t: Throwable) {
        seedCopy.fill(0)
        throw t
      }
    }

    fun fromPrivateKey(raw: String): FastKryptoSolanaSigner {
      val seed = SolanaKeys.parsePrivateKeySeed(raw)
      return try {
        fromSeed(seed)
      } finally {
        seed.fill(0)
      }
    }

    fun fromMnemonic(
      phrase: String,
      passphrase: String = "",
      accountIndex: Int = SolanaKeys.DEFAULT_ACCOUNT_INDEX,
    ): FastKryptoSolanaSigner {
      val seed = SolanaKeys.derivePrivateKeySeedFromMnemonic(phrase, passphrase, accountIndex)
      return try {
        fromSeed(seed)
      } finally {
        seed.fill(0)
      }
    }

    fun fromCredential(raw: String): FastKryptoSolanaSigner {
      val trimmed = raw.trim()
      return if (trimmed.contains(' ') || trimmed.contains('\n') || trimmed.contains('\t')) {
        fromMnemonic(trimmed)
      } else {
        fromPrivateKey(trimmed)
      }
    }
  }
}
