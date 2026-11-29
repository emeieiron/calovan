package xyz.mcxross.flare.feature.portfolio

import androidx.compose.ui.graphics.Color
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.venue.model.ClaimState
import xyz.mcxross.flare.venue.model.VaultFactValue

/** Green for a gain, red for a loss, and the default where it is neither. */
internal fun amountColor(amount: Double): Color =
  when {
    amount > 0.0 -> FlareColors.Positive
    amount < 0.0 -> FlareColors.Negative
    else -> Color.Unspecified
  }

/** Only a signed measure earns a colour; an unsigned one is just a number. */
internal fun vaultFactColor(value: VaultFactValue): Color =
  if (value is VaultFactValue.Percent && value.signed) amountColor(value.percent)
  else Color.Unspecified

internal fun claimStateColor(state: ClaimState): Color =
  when (state) {
    ClaimState.READY -> FlareColors.Positive
    ClaimState.EXPIRED -> FlareColors.Negative
    else -> Color.Unspecified
  }
