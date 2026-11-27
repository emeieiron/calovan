package xyz.mcxross.flare.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.AccountSetupGate
import xyz.mcxross.flare.data.CredentialParser
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.data.RewardsRepository
import xyz.mcxross.flare.data.SessionRepository
import xyz.mcxross.flare.data.WalletBalanceRepository
import xyz.mcxross.flare.data.WalletRepository
import xyz.mcxross.flare.data.gatedBy
import xyz.mcxross.flare.design.actionFailure
import xyz.mcxross.flare.feature.referrals.ReferralController
import xyz.mcxross.flare.feature.referrals.ReferralRepository
import xyz.mcxross.flare.feature.referrals.ReferralUiState
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.isAuthorizationCancelled
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.venue.VenueDescriptor

class SettingsViewModel(
  private val preferences: AppPreferences,
  private val wallets: WalletRepository,
  accounts: AccountRepository,
  /** The venue's backend session, signed out when a key is removed; null when it has none. */
  sessions: SessionRepository?,
  /** The venue's reward programs; null when it has none. */
  private val rewardsRepository: RewardsRepository?,
  venue: VenueDescriptor,
  credentials: CredentialParser,
  setupGate: AccountSetupGate? = null,
  walletBalances: WalletBalanceRepository? = null,
  private val referrals: ReferralRepository? = null,
) : ViewModel() {
  private val capabilities = venue.capabilities
  private val chainName = venue.chain.name
  private val local =
    MutableStateFlow(
      SettingsUiState(
        capabilities = capabilities,
        referralManaged = referrals != null,
        proxyUrl = venue.proxyUrl.orEmpty(),
        defaultBuilderAddress = venue.builderAddress.orEmpty(),
      ),
    )
  private val referralController = ReferralController(referrals, viewModelScope)

  private val builderController =
    SettingsBuilderFeeController(
      preferences = preferences,
      accounts = accounts,
      capabilities = capabilities,
      maxBuilderFeeBps = venue.maxBuilderFeeBps,
      local = local,
      launchAction = ::launchAction,
    )

  private val accountsController =
    SettingsAccountsController(
      preferences = preferences,
      wallets = wallets,
      accounts = accounts,
      sessions = sessions,
      credentials = credentials,
      capabilities = capabilities,
      builderController = builderController,
      scope = viewModelScope,
      local = local,
      launchAction = ::launchAction,
    )

  private val withdrawController =
    SettingsWithdrawController(
      preferences = preferences,
      accounts = accounts,
      credentials = credentials,
      walletBalances = walletBalances,
      capabilities = capabilities,
      chainName = chainName,
      withdrawalNetwork = venue.withdrawal?.network ?: chainName,
      scope = viewModelScope,
      local = local,
      uiStateProvider = { uiState },
      onWithdrawCommitted = { accountsController.loadSubaccounts() },
    )

  init {
    viewModelScope.launch {
      preferences.values.collect { saved ->
        referralController.context(saved.activeProfileId, saved.ownerAddress)
      }
    }
    setupGate?.let { gate ->
      viewModelScope.launch {
        gate.need.collect { need ->
          local.update { it.copy(setupNeed = need, capabilities = capabilities.gatedBy(need)) }
        }
      }
    }
    viewModelScope.launch {
      rewardsRepository?.let { repository ->
        // Parts that fail to load are simply left out here.
        val rewards = runSuspendCatching { repository.rewards() }.getOrNull()
        local.update { it.copy(rewards = rewards) }
      }
      accountsController.loadSubaccounts()
    }
    viewModelScope.launch { withdrawController.observeFeeContext() }
  }

  suspend fun followReferralsWhileVisible() {
    referralController.setVisible(true)
    try {
      awaitCancellation()
    } finally {
      referralController.setVisible(false)
    }
  }

  val uiState: StateFlow<SettingsUiState> =
    combine(
        local,
        preferences.values,
        wallets.profile,
        accounts.snapshot,
        referralController.state,
      ) { state, persisted, profile, snapshot, referral ->
        state.copy(
          preferences = persisted,
          referral =
            referral.takeIf {
              it.profileId == persisted.activeProfileId && it.owner == persisted.ownerAddress
            } ?: ReferralUiState(),
          profile = profile,
          withdrawable = snapshot.overview?.withdrawable,
          pendingWithdrawal =
            persisted.profiles.firstOrNull { it.id == persisted.activeProfileId }?.withdrawal,
        )
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), local.value)

  fun onIntent(intent: SettingsIntent) {
    when (intent) {
      SettingsIntent.RefreshWalletBalances -> withdrawController.refreshWalletBalances()
      is SettingsIntent.RenameWallet -> accountsController.openNameEditor(intent.profileId)
      is SettingsIntent.RenameTradingAccount ->
        accountsController.openNameEditor(intent.profileId, intent.address)
      is SettingsIntent.ChangeAccountName -> accountsController.changeAccountName(intent.name)
      SettingsIntent.UseDefaultAccountName -> accountsController.useDefaultAccountName()
      SettingsIntent.SaveAccountName -> accountsController.saveAccountName()
      SettingsIntent.DismissAccountName -> accountsController.dismissAccountName()
      SettingsIntent.LoadSubaccounts -> accountsController.loadSubaccounts()
      is SettingsIntent.ChangeReferralCode ->
        if (referrals != null) referralController.change(intent.code)
        else local.update { it.copy(referralCodeInput = intent.code, referralMessage = null) }
      SettingsIntent.RedeemReferralCode -> redeemReferralCode()
      SettingsIntent.LoadDelegations -> accountsController.loadDelegations()
      is SettingsIntent.RevokeDelegate -> accountsController.revokeDelegate(intent.address)
      is SettingsIntent.SelectProfile -> accountsController.selectProfile(intent.id)
      is SettingsIntent.SelectSubaccount ->
        accountsController.selectSubaccount(intent.profileId, intent.subaccountAddress)
      SettingsIntent.CreateSubaccountForActiveProfile ->
        accountsController.createSubaccountForActiveProfile()
      is SettingsIntent.ChangeWithdrawDestination ->
        withdrawController.changeWithdrawDestination(intent.address)
      is SettingsIntent.SetWithdrawOnVenue -> withdrawController.setWithdrawOnVenue(intent.onVenue)
      is SettingsIntent.ChangeWithdrawAmount ->
        withdrawController.changeWithdrawAmount(intent.amount, intent.immediate)
      SettingsIntent.DismissWithdraw -> withdrawController.dismissWithdraw()
      SettingsIntent.OpenWithdraw -> withdrawController.openWithdraw()
      SettingsIntent.SubmitWithdraw ->
        withdrawController.submitWithdraw(
          if (capabilities.sponsoredFees) FeePayment.AUTOMATIC else FeePayment.SPONSORED,
        )
      SettingsIntent.EditWithdraw -> withdrawController.editWithdraw()
      is SettingsIntent.SetConfirmTransactions ->
        launchAction("Your confirmation setting didn’t change.") {
          check(!preferences.values.first().autoTradingActive) {
            "Pause real auto trading before changing confirmations."
          }
          // Relaxing protection needs the person present; turning it back on never does.
          if (!intent.confirm) {
            wallets.confirmIdentity(VaultPrompt("Turn off confirmations", "Confirm your identity"))
          }
          preferences.setConfirmTransactions(intent.confirm)
        }
      is SettingsIntent.SetSlippage ->
        launchAction("Your slippage setting didn’t change.") {
          preferences.setSlippageBps(intent.basisPoints)
        }
      is SettingsIntent.SetBuilderFeeBps ->
        builderController.setBuilderRate(intent.product, intent.basisPoints, FeePayment.SPONSORED)
      is SettingsIntent.RevokeBuilderFee ->
        builderController.revokeBuilder(intent.product, FeePayment.SPONSORED)
      SettingsIntent.ConfirmBuilderSelfPay -> builderController.confirmBuilderSelfPay()
      SettingsIntent.ExportOwner -> accountsController.exportOwner()
      SettingsIntent.ExportApi -> accountsController.exportApi()
      SettingsIntent.HideSecret -> accountsController.hideSecret()
      SettingsIntent.RemoveOwner -> accountsController.removeOwner()
      SettingsIntent.RemoveApi -> accountsController.removeApi()
    }
  }

  private fun redeemReferralCode() {
    if (referrals != null) {
      launchAction("Your referral code wasn’t applied.") {
        referralController.apply(
          VaultPrompt(
            "Apply referral code",
            "Confirm your identity",
            requireFreshAuthorization = true,
          ),
        )
      }
    } else {
      launchAction("Redeeming referral code failed.") {
        val code = local.value.referralCodeInput.trim()
        check(code.isNotBlank()) { "Enter a referral code" }
        val repository = checkNotNull(rewardsRepository) { "Referral codes aren’t available here" }
        val success = repository.redeemReferralCode(code)
        if (success) {
          local.update {
            it.copy(
              referralRedeemed = true,
              referralMessage = "Referral code redeemed successfully!",
            )
          }
        } else {
          local.update {
            it.copy(referralMessage = "Invalid referral code or unable to redeem.")
          }
        }
      }
    }
  }

  private fun launchAction(outcome: String, block: suspend () -> Unit) {
    if (local.value.busy) return
    viewModelScope.launch {
      local.update { it.copy(busy = true, error = null) }
      try {
        runSuspendCatching { block() }
          .onFailure { error ->
            if (!error.isAuthorizationCancelled())
              local.update { it.copy(error = actionFailure(error.message, outcome)) }
          }
      } finally {
        local.update { it.copy(busy = false) }
      }
    }
  }

  /**
   * Owned by AccountRoute's visible lifecycle, so hidden screens do not poll or retain old reads.
   */
  suspend fun followWalletBalances() = withdrawController.followWalletBalances()
}
