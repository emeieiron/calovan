package xyz.mcxross.flare.feature.trade

import xyz.mcxross.flare.data.OrderFeeReview
import xyz.mcxross.flare.venue.VenueChain
import xyz.mcxross.flare.venue.model.ActionState

/** The order review shows one network-fee value, using estimates only when available. */
fun TradeUiState.orderNetworkFeeText(chain: VenueChain): String {
  val review = feeReview
  val entryFee = entryNetworkFee
  // Entry-stage fees already aggregate all preceding configuration phases.
  if (entryFee != null)
    return if (entryFee.covered) "Covered by Flare" else "≈ ${chain.feeAmount(entryFee.estimate)}"
  return review?.feeText(chain) ?: "—"
}

/** One reviewed fee: covered by Flare, or what the wallet would pay. */
fun OrderFeeReview.feeText(chain: VenueChain): String {
  if (sponsorshipAvailable != false) return "Covered by Flare"
  return estimatedFee?.let { "≈ ${chain.feeAmount(it)}" }
    ?: "Up to ${chain.feeAmount(maximumTotal)}"
}

fun TradeUiState.orderReceiptFeeText(chain: VenueChain): String {
  val fee = (transaction as? ActionState.Committed)?.networkFee ?: return "—"
  val actual = fee.actual ?: return "—"
  return if (fee.covered) "Covered by Flare" else chain.feeAmount(actual)
}

/** Null unless Flare can't cover the fee and the wallet can't pay it either. */
fun OrderFeeReview.paymentError(feeToken: String): String? =
  if (!isPaymentBlocked) null
  else if (localFeeReady == false || feePayerBalance == null)
    "Couldn’t prepare network fees. Try again."
  else "Add $feeToken to cover network fees."
