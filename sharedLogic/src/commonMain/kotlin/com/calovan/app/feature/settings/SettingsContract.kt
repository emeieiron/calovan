package com.calovan.app.feature.settings

import com.calovan.app.data.SetupNeed
import com.calovan.app.data.WalletProfile
import com.calovan.app.feature.referrals.ReferralUiState
import com.calovan.app.store.CalovanPreferences
import com.calovan.app.store.WithdrawalContinuation
import com.calovan.app.venue.VenueCapabilities
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.NetworkFee
import com.calovan.app.venue.model.Rewards
import com.calovan.app.venue.model.TradingKey

data class SettingsUiState(
  /** What the venue supports; screens hide the rest. */
  val capabilities: VenueCapabilities = VenueCapabilities.All,
  val showsNetworkFees: Boolean = true,
  /** What the wallet still needs when its setup was left for later; its actions wait meanwhile. */
  val setupNeed: SetupNeed? = null,
  val preferences: CalovanPreferences = CalovanPreferences(),
  val profile: WalletProfile = WalletProfile(),
  val proxyUrl: String = "",
  val defaultBuilderAddress: String = "",
  val maxBuilderFeeBps: Int = 10,
  val revealedSecretLabel: String? = null,
  val revealedSecret: String? = null,
  val delegations: List<TradingKey> = emptyList(),
  val delegationsLoaded: Boolean = false,
  val referral: ReferralUiState = ReferralUiState(),
  val referralManaged: Boolean = false,
  val rewards: Rewards? = null,
  val withdrawDestination: String = "",
  /** Sending to another account on the venue rather than withdrawing off it. */
  val withdrawOnVenue: Boolean = false,
  val withdrawAmount: String = "",
  val withdrawTransaction: ActionState? = null,
  val withdrawNetworkFee: NetworkFee? = null,
  val withdrawFeeError: String? = null,
  val withdrawing: Boolean = false,
  /** Why the last withdrawal attempt failed, as reported; screens phrase it for people. */
  val withdrawError: String? = null,
  /** What the trading account can withdraw right now, when known. */
  val withdrawable: Double? = null,
  /** A withdrawal that was interrupted part-way and must be finished before another starts. */
  val pendingWithdrawal: WithdrawalContinuation? = null,
  val busy: Boolean = false,
  /** The product whose builder approval is being written on-chain. */
  val builderPending: MarketKind? = null,
  /**
   * A builder change Flare couldn't sponsor, which the wallet can pay for once the person agrees.
   */
  val builderSelfPay: BuilderSelfPay? = null,
  val error: String? = null,
)

/** [basisPoints] is the rate being approved, or null for a revocation. */
data class BuilderSelfPay(val product: MarketKind, val basisPoints: Int?, val estimate: ULong)

sealed interface SettingsIntent {
  data object LoadDelegations : SettingsIntent

  data class RevokeDelegate(val address: String) : SettingsIntent

  data class ChangeWithdrawDestination(val address: String) : SettingsIntent

  data class ChangeWithdrawAmount(val amount: String, val immediate: Boolean = false) :
    SettingsIntent

  /** Whether the USDC goes to another account on the venue instead of leaving it. */
  data class SetWithdrawOnVenue(val onVenue: Boolean) : SettingsIntent

  /** Opens the withdrawal, picking up an interrupted one where it stopped. */
  data object OpenWithdraw : SettingsIntent

  data object SubmitWithdraw : SettingsIntent

  /** Leaves a failed attempt to change the recipient or amount. */
  data object EditWithdraw : SettingsIntent

  data object DismissWithdraw : SettingsIntent

  data class SetSlippage(val basisPoints: Int) : SettingsIntent

  data class SetConfirmTransactions(val confirm: Boolean) : SettingsIntent

  /** Perpetuals and spot each hold their own rate and on-chain approval. */
  data class SetBuilderFeeBps(val product: MarketKind, val basisPoints: Int) : SettingsIntent

  data class RevokeBuilderFee(val product: MarketKind) : SettingsIntent

  /** Retries the builder change Flare couldn't sponsor, with the wallet paying the network fee. */
  data object ConfirmBuilderSelfPay : SettingsIntent

  data class ChangeReferralCode(val code: String) : SettingsIntent

  data object RedeemReferralCode : SettingsIntent

  data object ExportOwner : SettingsIntent

  data object ExportApi : SettingsIntent

  data object HideSecret : SettingsIntent

  data object RemoveOwner : SettingsIntent

  data object RemoveApi : SettingsIntent
}
