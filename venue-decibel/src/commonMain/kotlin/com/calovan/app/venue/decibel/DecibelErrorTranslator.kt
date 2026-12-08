package com.calovan.app.venue.decibel

import com.calovan.app.venue.model.ActionState

/**
 * Translates Decibel/Aptos Move VM abort identifiers into user-facing copy at the venue boundary so
 * `:sharedLogic` remains free of Decibel-specific error codes and DLP strings.
 */
internal fun translateDecibelFailure(raw: String): String {
  val detail = raw.trim()
  if (detail.isEmpty()) return raw
  return when {
    detail.mentions("EINSUFFICIENT_EQUITY") -> "There isn’t enough available margin for it."
    detail.mentions("EBUILDER_SUBACCOUNT_NOT_FOUND") ->
      "Calovan’s builder account isn’t set up on the exchange yet."
    detail.mentions("EBUILDER_NOT_REGISTERED") ->
      "Builder fees aren’t approved for this market yet."
    detail.mentions("EINVALID_MAX_FEE") -> "The builder fee is higher than the one you approved."
    detail.mentions("ECONTRIBUTION_AMOUNT_TOO_LOW") ->
      "The minimum deposit for DLP vaults is 10 USDC."
    detail.mentions("EREDEMPTION_AMOUNT_TOO_LOW") ->
      "The minimum redemption for DLP vaults is 5 shares."
    detail.mentions("EINSUFFICIENT_SHARES") -> "You don’t have enough vault shares."
    detail.mentions("EVAULT_LOCKED", "ELOCKED") -> "This vault is currently locked."
    detail.mentions("INSUFFICIENT_BALANCE_FOR_TRANSACTION_FEE") ->
      "The network fee couldn’t be covered."
    detail.mentions("SEQUENCE_NUMBER") -> "Another action was still in flight. Try again."
    else -> raw
  }
}

internal fun ActionState.translateDecibelFailureState(): ActionState =
  when (this) {
    is ActionState.Failed -> copy(message = translateDecibelFailure(message))
    else -> this
  }

private fun String.mentions(vararg needles: String): Boolean = needles.any {
  contains(it, ignoreCase = true)
}
