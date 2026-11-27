package xyz.mcxross.flare.venue.jupiter

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import xyz.mcxross.flare.data.CredentialFormat
import xyz.mcxross.flare.jupiter.solana.SolanaProgramIds

class JupiterCredentialParserTest {
  @Test
  fun validatesSolanaAddressesCaseSensitively() {
    assertTrue(JupiterCredentialParser.isAddress(SolanaProgramIds.USDC_MINT))
    assertTrue(JupiterCredentialParser.isAddress(SolanaProgramIds.SOL_MINT))
    assertFalse(JupiterCredentialParser.isAddress("0x1234567890abcdef"))
    assertFalse(JupiterCredentialParser.isAddress(""))

    assertTrue(
      JupiterCredentialParser.sameAddress(SolanaProgramIds.USDC_MINT, SolanaProgramIds.USDC_MINT),
    )
    assertFalse(
      JupiterCredentialParser.sameAddress(
        SolanaProgramIds.USDC_MINT,
        SolanaProgramIds.USDC_MINT.lowercase(),
      ),
    )
  }

  @Test
  fun detectsCredentialFormatsSafely() {
    val twelveWords =
      "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    assertEquals(CredentialFormat.RECOVERY_PHRASE, JupiterCredentialParser.detect(twelveWords))
    assertEquals(
      CredentialFormat.PRIVATE_KEY,
      JupiterCredentialParser.detect("0x" + "11".repeat(32)),
    )
    assertEquals(
      CredentialFormat.PRIVATE_KEY,
      JupiterCredentialParser.detect((1..64).joinToString(prefix = "[", postfix = "]")),
    )
    assertEquals(CredentialFormat.UNKNOWN, JupiterCredentialParser.detect("invalid-key"))
  }
}
