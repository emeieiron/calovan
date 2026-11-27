package xyz.mcxross.flare.jupiter.solana

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SolanaKeysTest {
  @Test
  fun mnemonicDerivationProducesDeterministic32ByteKeyAndAddress() {
    val phrase =
      "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    FastKryptoSolanaSigner.fromMnemonic(phrase).use { signer0 ->
      assertEquals(32, signer0.publicKeyBytes.size)
      // Golden SLIP-0010 Ed25519 m/44'/501'/0'/0' address for "abandon ... about"
      assertEquals("HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk", signer0.address.base58)
      val msg = "flare-solana-test".encodeToByteArray()
      val sig = signer0.sign(msg)
      assertEquals(64, sig.size)
      assertTrue(xyz.mcxross.fastkrypto.ed25519Verify(signer0.publicKeyBytes, msg, sig))

      // Different account index derives a different address
      FastKryptoSolanaSigner.fromMnemonic(phrase, accountIndex = 1).use { signer1 ->
        assertNotEquals(signer0.address, signer1.address)
      }
    }
  }

  @Test
  fun parsesAllSupportedSecretKeyFormatsEquivalently() {
    val (generatedAddr, secretBase58) = SolanaKeys.generateKeypairBase58()
    val rawBytes = Base58.decode(secretBase58)
    val seedOnlyBase58 = Base58.encode(rawBytes.copyOfRange(0, 32))
    val jsonArray =
      rawBytes.joinToString(prefix = "[", postfix = "]") { (it.toInt() and 0xFF).toString() }
    val hexSeed =
      "0x" +
        rawBytes.copyOfRange(0, 32).joinToString("") { b ->
          val v = b.toInt() and 0xFF
          v.toString(16).padStart(2, '0')
        }

    FastKryptoSolanaSigner.fromPrivateKey(secretBase58).use { s1 ->
      FastKryptoSolanaSigner.fromPrivateKey(seedOnlyBase58).use { s2 ->
        FastKryptoSolanaSigner.fromPrivateKey(jsonArray).use { s3 ->
          FastKryptoSolanaSigner.fromPrivateKey(hexSeed).use { s4 ->
            assertEquals(generatedAddr, s1.address)
            assertEquals(generatedAddr, s2.address)
            assertEquals(generatedAddr, s3.address)
            assertEquals(generatedAddr, s4.address)
          }
        }
      }
    }
  }

  @Test
  fun rejectsMismatched64ByteSecretKeyAndClosedSigner() {
    val (_, secret1) = SolanaKeys.generateKeypairBase58()
    val (_, secret2) = SolanaKeys.generateKeypairBase58()
    val corrupted =
      Base58.decode(secret1).copyOfRange(0, 32) + Base58.decode(secret2).copyOfRange(32, 64)
    assertFailsWith<IllegalArgumentException> {
      SolanaKeys.parsePrivateKeySeed(Base58.encode(corrupted))
    }

    val signer = FastKryptoSolanaSigner.fromPrivateKey(secret1)
    signer.close()
    assertFailsWith<IllegalStateException> {
      signer.sign(byteArrayOf(1, 2, 3))
    }
    assertFalse(SolanaKeys.validateMnemonic("not a valid mnemonic phrase"))
  }
}
