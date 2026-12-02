package xyz.mcxross.flare.feature.onboarding

import xyz.mcxross.flare.core.toDecimalString
import xyz.mcxross.flare.data.formatTokenBalance
import xyz.mcxross.flare.venue.VenueChain

private const val SHOWN_FEE_DECIMALS = 4

/**
 * Whether the welcome page shows. A setup started with a mode shows a spinner on that step while it
 * finds where to begin, until a resumed first setup steps back to its start.
 */
fun OnboardingUiState.showsWelcome(initialMode: String?): Boolean =
  step == OnboardingStep.WELCOME &&
    (initialMode == null ||
      initialMode.equals(SETUP, ignoreCase = true) ||
      initialMode.equals(WALLET_ONLY, ignoreCase = true) ||
      startedOver)

/** A fee to four decimals, rounded up so it's never understated. */
fun VenueChain.roundedFee(units: ULong): String {
  val step = shownStep()
  return "${((units + step - 1uL) / step).toDecimalString(SHOWN_FEE_DECIMALS)} $feeToken"
}

fun VenueChain.roundedBalance(units: ULong): String =
  "${formatTokenBalance(units.toDecimalString(feeTokenDecimals))} $feeToken"

/** Basis points as a percentage with two decimals, as in 0.05%. */
fun percentOfBps(bps: Int): String = "${bps / 100}.${(bps % 100).toString().padStart(2, '0')}%"

private fun VenueChain.shownStep(): ULong {
  var step = 1uL
  repeat((feeTokenDecimals - SHOWN_FEE_DECIMALS).coerceAtLeast(0)) { step *= 10uL }
  return step
}
