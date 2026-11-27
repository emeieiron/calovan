package xyz.mcxross.flare.feature.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.MarketKind

internal class SettingsBuilderFeeController(
  private val preferences: AppPreferences,
  private val accounts: AccountRepository,
  private val capabilities: VenueCapabilities,
  private val maxBuilderFeeBps: Int,
  private val local: MutableStateFlow<SettingsUiState>,
  private val launchAction: (String, suspend () -> Unit) -> Unit,
) {
  /**
   * Builder support is the person's choice for the wallet, but a venue may approve it per trading
   * account: the selected account gets it for each product the wallet has it on for.
   */
  suspend fun approveBuilderSupport(prompt: VaultPrompt) {
    for (product in listOf(MarketKind.PERP, MarketKind.SPOT)) {
      // Read each time: where one approval covers both products, the first one already did.
      val settings = preferences.values.first()
      val builder = settings.builderAddress ?: local.value.defaultBuilderAddress
      if (builder.isBlank()) return
      val spot = product == MarketKind.SPOT
      val wanted =
        if (spot) settings.spotBuilderOptedIn && !settings.spotBuilderApproved
        else settings.builderOptedIn && !settings.builderApproved
      val rate = if (spot) settings.spotBuilderFeeBps else settings.builderFeeBps
      if (!wanted || rate <= 0) continue
      val result =
        accounts.approveBuilderFee(builder, maxBuilderFeeBps.toUInt(), prompt, product = product)
      check(result is ActionState.Committed) {
        "Your trading account is ready, but builder support wasn’t turned on for it."
      }
    }
  }

  fun setBuilderRate(product: MarketKind, basisPoints: Int, feePayment: FeePayment) =
    launchAction("Your builder fee setting didn’t change.") {
      local.update { it.copy(builderSelfPay = null) }
      val current = preferences.values.first()
      val approved =
        if (product == MarketKind.PERP) current.builderApproved else current.spotBuilderApproved
      // A rate only applies once its product is approved on-chain.
      if (basisPoints > 0 && !approved && !approveBuilder(product, basisPoints, feePayment)) {
        return@launchAction
      }
      when (product) {
        MarketKind.PERP -> preferences.setBuilderFeeBps(basisPoints)
        MarketKind.SPOT -> preferences.setSpotBuilderFeeBps(basisPoints)
      }
    }

  fun revokeBuilder(product: MarketKind, feePayment: FeePayment) =
    launchAction("Builder support wasn’t revoked.") {
      local.update { it.copy(builderSelfPay = null) }
      val current = preferences.values.first()
      withBuilderPending(product) {
        val result =
          accounts.revokeBuilderFee(
            builderAddress = current.builderAddress ?: local.value.defaultBuilderAddress,
            prompt = VaultPrompt("Revoke builder support", "Confirm your identity"),
            feePayment = feePayment,
            product = product,
          )
        check(result is ActionState.Committed || offerBuilderSelfPay(result, product, null)) {
          (result as? ActionState.Failed)?.message ?: "Revoking builder support failed. Try again."
        }
      }
    }

  fun confirmBuilderSelfPay() {
    local.value.builderSelfPay?.let { offer ->
      val rate = offer.basisPoints
      if (rate == null) revokeBuilder(offer.product, FeePayment.SELF_PAY)
      else setBuilderRate(offer.product, rate, FeePayment.SELF_PAY)
    }
  }

  /**
   * Approves Flare's builder up to the venue's cap, so later rate changes need no new approval.
   * False when Flare couldn't sponsor it and the wallet's offer to pay is waiting for the person.
   */
  private suspend fun approveBuilder(
    product: MarketKind,
    basisPoints: Int,
    feePayment: FeePayment,
  ): Boolean =
    withBuilderPending(product) {
      val result =
        accounts.approveBuilderFee(
          builderAddress = local.value.defaultBuilderAddress,
          feeBps = maxBuilderFeeBps.toUInt(),
          prompt = VaultPrompt("Approve builder support", "Confirm your identity"),
          feePayment = feePayment,
          product = product,
        )
      if (result is ActionState.Committed) return@withBuilderPending true
      check(offerBuilderSelfPay(result, product, basisPoints)) {
        (result as? ActionState.Failed)?.message ?: "Approving builder support failed. Try again."
      }
      false
    }

  /** Offers self-pay only for a sponsorship that definitely wasn't submitted. */
  private fun offerBuilderSelfPay(
    result: ActionState,
    product: MarketKind,
    basisPoints: Int?,
  ): Boolean {
    val estimate =
      (result as? ActionState.Failed)?.selfPay?.estimate?.takeIf { capabilities.sponsoredFees }
        ?: return false
    local.update { it.copy(builderSelfPay = BuilderSelfPay(product, basisPoints, estimate)) }
    return true
  }

  private suspend fun <T> withBuilderPending(product: MarketKind, block: suspend () -> T): T {
    local.update { it.copy(builderPending = product) }
    return try {
      block()
    } finally {
      local.update { it.copy(builderPending = null) }
    }
  }
}
