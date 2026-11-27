package xyz.mcxross.flare.feature.settings

import xyz.mcxross.flare.data.SetupNeed
import xyz.mcxross.flare.data.WalletProfile
import xyz.mcxross.flare.data.WalletTokenBalance
import xyz.mcxross.flare.feature.referrals.ReferralUiState
import xyz.mcxross.flare.store.FlarePreferences
import xyz.mcxross.flare.store.WithdrawalContinuation
import xyz.mcxross.flare.store.accountNameError
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.NetworkFee
import xyz.mcxross.flare.venue.model.Rewards
import xyz.mcxross.flare.venue.model.TradingAccount
import xyz.mcxross.flare.venue.model.TradingKey

data class SettingsUiState(
  /** What the venue supports; screens hide the rest. */
  val capabilities: VenueCapabilities = VenueCapabilities.All,
  /** What the wallet still needs when its setup was left for later; its actions wait meanwhile. */
  val setupNeed: SetupNeed? = null,
  val preferences: FlarePreferences = FlarePreferences(),
  val profile: WalletProfile = WalletProfile(),
  val walletBalanceProfileId: String? = null,
  val walletBalanceAddress: String? = null,
  val walletBalances: List<WalletTokenBalance> = emptyList(),
  val proxyUrl: String = "",
  val defaultBuilderAddress: String = "",
  val revealedSecretLabel: String? = null,
  val revealedSecret: String? = null,
  val delegations: List<TradingKey> = emptyList(),
  val delegationsLoaded: Boolean = false,
  val subaccountsByOwner: Map<String, List<TradingAccount>> = emptyMap(),
  /** False until the first read of the trading accounts has come back. */
  val subaccountsLoaded: Boolean = false,
  /** Accounts opened here that the exchange may not list yet. */
  val openedSubaccounts: Set<String> = emptySet(),
  val creatingSubaccount: Boolean = false,
  val referral: ReferralUiState = ReferralUiState(),
  val referralManaged: Boolean = false,
  val referralCodeInput: String = "",
  val referralRedeemed: Boolean = false,
  val referralMessage: String? = null,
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
  val nameEditor: AccountNameEditor? = null,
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

/** The target is captured when editing begins, independently of the currently selected wallet. */
data class AccountNameEditor(
  val profileId: String,
  val address: String,
  val tradingAccount: Boolean,
  val originalName: String,
  val defaultName: String,
  val hasCustomName: Boolean,
  val name: String = originalName,
  val useDefault: Boolean = false,
  val saving: Boolean = false,
  val error: String? = null,
) {
  val canSave: Boolean
    get() =
      !saving &&
        (if (useDefault) hasCustomName
        else accountNameError(name) == null && name.trim() != originalName)
}

sealed interface SettingsIntent {
  data object LoadDelegations : SettingsIntent

  data object LoadSubaccounts : SettingsIntent

  data object RefreshWalletBalances : SettingsIntent

  data class RevokeDelegate(val address: String) : SettingsIntent

  data class SelectProfile(val id: String) : SettingsIntent

  data class SelectSubaccount(val profileId: String, val subaccountAddress: String) : SettingsIntent

  data class RenameWallet(val profileId: String) : SettingsIntent

  data class RenameTradingAccount(val profileId: String, val address: String) : SettingsIntent

  data class ChangeAccountName(val name: String) : SettingsIntent

  data object SaveAccountName : SettingsIntent

  data object UseDefaultAccountName : SettingsIntent

  data object DismissAccountName : SettingsIntent

  data object CreateSubaccountForActiveProfile : SettingsIntent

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
