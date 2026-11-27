package xyz.mcxross.flare.venue.decibel

import kotlin.test.Test
import kotlin.test.assertEquals
import xyz.mcxross.flare.venue.model.ActionState

class DecibelErrorTranslatorTest {
  @Test
  fun translatesMoveAbortsAndPreservesGenericMessages() {
    assertEquals(
      "There isn’t enough available margin for it.",
      translateDecibelFailure("Move abort in 0x1::perp: EINSUFFICIENT_EQUITY"),
    )
    assertEquals(
      "Flare’s builder account isn’t set up on the exchange yet.",
      translateDecibelFailure(
        "Move abort in 0x1::dex_accounts_entry: EBUILDER_SUBACCOUNT_NOT_FOUND(0x1):",
      ),
    )
    assertEquals(
      "The minimum deposit for DLP vaults is 10 USDC.",
      translateDecibelFailure("ECONTRIBUTION_AMOUNT_TOO_LOW"),
    )
    assertEquals(
      "The minimum redemption for DLP vaults is 5 shares.",
      translateDecibelFailure("EREDEMPTION_AMOUNT_TOO_LOW"),
    )
    assertEquals(
      "Order size is too small",
      (ActionState.Failed("Order size is too small").translateDecibelFailureState()
          as ActionState.Failed)
        .message,
    )
  }
}
