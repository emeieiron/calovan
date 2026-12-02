package xyz.mcxross.flare.jupiter.solana

import kotlin.test.Test
import kotlin.test.assertEquals

class SolanaKeyParsingTest {
  @Test
  fun parsesBase58KeypairExportedByWallets() {
    val seed = SolanaKeys.parsePrivateKeySeed(KEYPAIR)
    assertEquals(ADDRESS, SolanaAddress.fromBytes(SolanaKeys.publicKeyFromSeed(seed)).base58)
  }

  @Test
  fun parsesGeneratedKeypair() {
    val (address, secret) = SolanaKeys.generateKeypairBase58()
    val seed = SolanaKeys.parsePrivateKeySeed(secret)
    assertEquals(address.base58, SolanaAddress.fromBytes(SolanaKeys.publicKeyFromSeed(seed)).base58)
  }

  private companion object {
    // A throwaway test key; it holds no funds.
    const val KEYPAIR =
      "4ayVkTLwPPEHCaNrLN9wjHpWPTw11T7CKgf3sGqJCUvykATCCRXXDRTgXeFU2FMzSd7V47Qn5EZ38pDAmZBZ83e9"
    const val ADDRESS = "CAAgRNarSNGaBSFMtumJWyfd8KD8Cgv5SC3uEypQrQbb"
  }
}
