package xyz.mcxross.flare.venue.jupiter

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import xyz.mcxross.flare.venue.FeePolicy
import xyz.mcxross.flare.venue.Network

class JupiterVenueTest {
  @Test
  fun descriptorAndCapabilitiesExposeSolanaAndPredictions() {
    val venue = JupiterVenue()
    val descriptor = venue.descriptor

    assertEquals("jupiter", descriptor.id)
    assertEquals("Jupiter", descriptor.displayName)
    assertEquals(Network.MAINNET, descriptor.network)
    assertEquals("Solana", descriptor.chain.name)
    assertEquals("SOL", descriptor.chain.feeToken)
    assertEquals(9, descriptor.chain.feeTokenDecimals)
    assertEquals(FeePolicy.NativeGas, descriptor.feePolicy)
    assertTrue(descriptor.capabilities.spot)
    assertTrue(descriptor.capabilities.predictions)
    assertFalse(descriptor.capabilities.twap)
    assertFalse(descriptor.capabilities.subaccounts)
    assertFalse(descriptor.setup.enableTrading)
    assertEquals(listOf("crypto", "equity"), descriptor.perpCategories)
    assertEquals("Solscan", descriptor.explorer.name)
  }
}
