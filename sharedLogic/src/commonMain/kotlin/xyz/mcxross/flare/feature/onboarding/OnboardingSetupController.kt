package xyz.mcxross.flare.feature.onboarding

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import xyz.mcxross.flare.core.ReadOperation
import xyz.mcxross.flare.core.ReadRecoveryDiagnostics
import xyz.mcxross.flare.core.isReadAccessFailure
import xyz.mcxross.flare.core.readAccessMessage
import xyz.mcxross.flare.core.readBackoffMs
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.CredentialParser
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.data.TradingRepository
import xyz.mcxross.flare.data.WalletRepository
import xyz.mcxross.flare.design.lateActionFailure
import xyz.mcxross.flare.feature.referrals.ReferralController
import xyz.mcxross.flare.feature.referrals.ReferralEligibility
import xyz.mcxross.flare.feature.referrals.ReferralRepository
import xyz.mcxross.flare.feature.referrals.ReferralUiState
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.isAuthorizationCancelled
import xyz.mcxross.flare.store.AccountProfile
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.venue.BuilderFeeConfig
import xyz.mcxross.flare.venue.VenueSetup
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.TradingAccountStatus

internal class OnboardingSetupController(
  private val wallets: WalletRepository,
  private val credentials: CredentialParser,
  private val accounts: AccountRepository,
  private val preferences: AppPreferences,
  private val trading: TradingRepository,
  private val referrals: ReferralRepository?,
  private val referralController: ReferralController,
  private val setup: VenueSetup,
  private val builderFee: BuilderFeeConfig?,
  private val setupPrompt: VaultPrompt,
  private val scope: CoroutineScope,
  private val local: MutableStateFlow<OnboardingUiState>,
  private val subflowModeProvider: () -> String?,
  private val showStep: (OnboardingStep) -> Unit,
  private val onFinishSetup: suspend () -> Unit,
  private val onLeaveSetupForLater: suspend () -> Unit,
  private val launchAction: (String, suspend () -> Unit) -> Unit,
) {
  private var lookupJob: Job? = null
  private var lookupRevision = 0L
  private var lookupRecoveryPending = false
  private var tradingAccountCheckJob: Job? = null

  fun prepareOwnerAccount() =
    launchAction("Setup couldn’t continue.") { prepareOwnerAccountInternal() }

  suspend fun prepareOwnerAccountInternal() {
    val profile = wallets.profile.first()
    when {
      profile.apiOnly -> showStep(OnboardingStep.SUBACCOUNT)
      // The phrase is fetched only when the person reveals it.
      profile.ownerAddress != null && !profile.ownerBackupConfirmed ->
        local.value = local.value.copy(step = OnboardingStep.SHOW_BACKUP, backupRevealed = false)
      // A wallet made here resumes at opening its account, with whatever already went through kept.
      activeProfile()?.createdInApp == true && setup.openTradingAccount -> {
        val saved = activeProfile()
        local.value =
          local.value.copy(
            step = OnboardingStep.OPEN_ACCOUNT,
            accountOpened =
              saved?.selectedSubaccount != null || saved?.tradingAccountOpened == true,
            selectedSubaccount = saved?.selectedSubaccount,
          )
      }
      else -> chooseTradingAccount()
    }
  }

  /**
   * Picks the account to trade from: one of the owner's trading accounts where the venue has them,
   * otherwise the owner's own address. [showListFirst] shows the account list while it loads.
   */
  suspend fun chooseTradingAccount(showListFirst: Boolean = false) {
    if (setup.tradingAccounts) {
      if (showListFirst) local.value = local.value.copy(step = OnboardingStep.SUBACCOUNT)
      discoverSubaccountsInternal()
      return
    }
    val owner = checkNotNull(wallets.profile.first().ownerAddress) { "No account to set up" }
    accounts.selectTradingAccount(owner, setupPrompt)
    if (!setup.enableTrading) return onFinishSetup()
    // Setup never stops to ask for a deposit. Only finishing it from the app enables trading here,
    // and only once the first deposit has arrived.
    if (subflowModeProvider()?.uppercase() != CONTINUE || accounts.awaitsFirstDeposit())
      return onLeaveSetupForLater()
    local.value = local.value.copy(step = OnboardingStep.ENABLE_TRADING, selectedSubaccount = owner)
  }

  fun discoverSubaccounts() =
    launchAction("Flare couldn’t check for your accounts.") { discoverSubaccountsInternal() }

  fun resumeReads() {
    referralController.setVisible(true)
    if (lookupRecoveryPending && local.value.step == OnboardingStep.SUBACCOUNT) {
      scope.launch {
        val saved = preferences.values.first()
        recoverAccountLookup(
          saved.activeProfileId,
          saved.ownerAddress,
          wallets.authorizationGeneration,
        )
      }
    }
  }

  fun cancelOnClear() {
    referralController.setVisible(false)
    lookupRevision++
    lookupJob?.cancel()
  }

  private suspend fun discoverSubaccountsInternal() {
    cancelAccountLookup()
    val lookupVersion = lookupRevision
    lookupRecoveryPending = true
    val saved = preferences.values.first()
    val generation = wallets.authorizationGeneration
    local.value = local.value.copy(step = OnboardingStep.SUBACCOUNT, accountLookupError = null)
    val result =
      withTimeoutOrNull(8_000) {
        runSuspendCatching {
          wallets.requireAuthorization(generation)
          accounts.discoverOwnerSubaccounts(
            VaultPrompt("Find your accounts", "Confirm your identity"),
          )
        }
      }
    val current = preferences.values.first()
    if (
      lookupRevision != lookupVersion ||
        current.activeProfileId != saved.activeProfileId ||
        wallets.authorizationGeneration != generation
    )
      return
    val subaccounts = result?.getOrNull()
    if (subaccounts == null) {
      ReadRecoveryDiagnostics.failed(
        ReadOperation.ACCOUNT_LOOKUP,
        1,
        result?.exceptionOrNull(),
        result == null,
      )
      lookupRecoveryPending = true
      local.value = local.value.copy(subaccountsLoaded = false)
      recoverAccountLookup(saved.activeProfileId, saved.ownerAddress, generation)
      return
    }
    lookupRecoveryPending = false
    ReadRecoveryDiagnostics.recovered(ReadOperation.ACCOUNT_LOOKUP)
    val selected = subaccounts.firstOrNull()?.address
    local.value =
      local.value.copy(
        step = OnboardingStep.SUBACCOUNT,
        input = selected.orEmpty(),
        subaccounts = subaccounts,
        subaccountsLoaded = true,
        selectedSubaccount = selected,
      )
    if (subaccounts.size != 1 || selected == null) return
    accounts.selectTradingAccount(selected, setupPrompt)
    local.value = local.value.copy(step = OnboardingStep.ENABLE_TRADING)
    // A device that can already trade for this account needs no further transaction. A failure
    // here leaves the review step in place, so a retry reuses the same key.
    if (wallets.profile.first().apiWalletAddress != null) {
      runSuspendCatching { delegateApiAndFinish() }
    }
  }

  fun cancelAccountLookup() {
    lookupRevision++
    lookupJob?.cancel()
    lookupRecoveryPending = false
  }

  /** Recovery publishes a list only; selection and delegation remain explicit actions. */
  private fun recoverAccountLookup(profileId: String, owner: String?, generation: Long) {
    if (owner == null || lookupJob?.isActive == true) return
    val version = lookupRevision
    lookupRecoveryPending = true
    lookupJob = scope.launch {
      var attempt = 1
      while (
        currentCoroutineContext().isActive &&
          lookupRecoveryPending &&
          lookupRevision == version &&
          local.value.step == OnboardingStep.SUBACCOUNT
      ) {
        delay(readBackoffMs(attempt))
        val selected = preferences.values.first()
        if (
          selected.activeProfileId != profileId ||
            selected.ownerAddress != owner ||
            wallets.authorizationGeneration != generation
        )
          return@launch
        val result =
          withTimeoutOrNull(8_000) {
            runSuspendCatching {
              wallets.requireAuthorization(generation)
              accounts.discoverOwnerSubaccounts(
                VaultPrompt("Find your accounts", "Confirm your identity"),
              )
            }
          }
        val latest = preferences.values.first()
        if (
          lookupRevision != version ||
            local.value.step != OnboardingStep.SUBACCOUNT ||
            latest.activeProfileId != profileId ||
            latest.ownerAddress != owner ||
            wallets.authorizationGeneration != generation
        )
          return@launch
        val found = result?.getOrNull()
        if (found != null) {
          lookupRecoveryPending = false
          ReadRecoveryDiagnostics.recovered(ReadOperation.ACCOUNT_LOOKUP)
          local.value =
            local.value.copy(
              subaccounts = found,
              subaccountsLoaded = true,
              selectedSubaccount = found.firstOrNull()?.address,
              input = found.firstOrNull()?.address.orEmpty(),
              accountLookupError = null,
            )
          return@launch
        }
        attempt++
        ReadRecoveryDiagnostics.failed(
          ReadOperation.ACCOUNT_LOOKUP,
          attempt,
          result?.exceptionOrNull(),
          result == null,
        )
        val access = result?.exceptionOrNull()?.takeIf { it.isReadAccessFailure() }
        if (attempt >= 3 || access != null)
          local.value =
            local.value.copy(
              accountLookupError = access?.readAccessMessage() ?: "Accounts unavailable",
            )
      }
    }
  }

  fun createSubaccount(feePayment: FeePayment = FeePayment.SPONSORED) =
    launchAction("Your trading account wasn’t created.") {
      local.value =
        local.value.copy(
          setupOperation = SetupOperation.CREATE_ACCOUNT,
          setupTransaction = null,
          setupFee = null,
        )
      check(local.value.subaccountsLoaded && local.value.subaccounts.isEmpty()) {
        "Check for existing accounts before creating one."
      }
      val form = referralController.state.value
      val owner = preferences.values.first().ownerAddress
      val hasReferralIntent = owner != null && referrals?.pendingCode(owner) != null
      if (
        referrals != null &&
          (hasReferralIntent ||
            form.pending ||
            form.eligibility == ReferralEligibility.BOUND ||
            activeProfile()?.tradingAccountOpened == true ||
            form.enabled &&
              form.input.isNotBlank() &&
              form.eligibility == ReferralEligibility.ELIGIBLE)
      ) {
        accounts.confirmedSetup(VaultPrompt("Create trading account", "Confirm your identity")) {
          val referredAccount =
            checkNotNull(prepareReferralAccount(form, withinConfirmedSetup = true)) {
              "Your trading account isn’t available yet"
            }
          wallets.createApiWallet(setupPrompt)
          accounts.selectTradingAccount(referredAccount, setupPrompt)
          local.value =
            local.value.copy(
              accountOpened = true,
              selectedSubaccount = referredAccount,
              step = OnboardingStep.ENABLE_TRADING,
            )
          delegateApiAndFinish()
        }
        return@launchAction
      }
      val result =
        accounts.createSubaccount(
          VaultPrompt(title = "Create trading account", subtitle = "Confirm your identity"),
          feePayment = feePayment,
        )
      local.value = local.value.copy(setupTransaction = result)
      if (result !is ActionState.Committed) {
        val failed = result as? ActionState.Failed
        if (failed?.selfPay == null) error(failed?.message.orEmpty())
        local.value = local.value.copy(setupFee = assessFee(failed))
        return@launchAction
      }
      // Creating the account and enabling trading are one reviewed operation.
      discoverSubaccountsInternal()
      if (local.value.step == OnboardingStep.ENABLE_TRADING) delegateApiAndFinish()
    }

  /**
   * Opens a new wallet's trading account and enables trading, picking up after whatever part
   * already went through: the account is never opened twice, and enabling trading checks before it
   * repeats. Flare sponsors every fee; if it can't just now, the step stays saved for another try.
   */
  fun openAccount() =
    launchAction("Your trading account isn’t ready yet.") {
      local.value =
        local.value.copy(
          setupOperation = SetupOperation.CREATE_ACCOUNT,
          setupTransaction = null,
          setupFee = null,
        )
      // One confirmation covers the whole action: the trading key is stored while it's fresh, and
      // opening the account, enabling trading and builder support sign without asking again.
      val referralChoice = referralController.state.value
      accounts.confirmedSetup(OpenAccountPrompt) {
        wallets.createApiWallet(setupPrompt)
        val subaccount =
          prepareReferralAccount(referralChoice, withinConfirmedSetup = true)
            ?: accounts.openTradingAccount(setupPrompt)
        accounts.selectTradingAccount(subaccount, setupPrompt)
        local.value = local.value.copy(accountOpened = true, selectedSubaccount = subaccount)
        delegateApiAndFinish(FeePayment.SPONSORED)
      }
    }

  /**
   * Referral redemption may create an account. Resolve it before using the normal creation path.
   */
  private suspend fun prepareReferralAccount(
    form: ReferralUiState,
    withinConfirmedSetup: Boolean = false,
  ): String? {
    val repository = referrals ?: return null
    val saved = preferences.values.first()
    val owner = saved.ownerAddress ?: return null
    val pending = repository.pendingCode(owner)
    var preferred: String? = null
    if (activeProfile()?.tradingAccountOpened == true && pending == null) {
      // Once an account exists, a hidden suggested code must never become a new user choice.
    } else if (pending != null || form.pending) {
      val observed = runSuspendCatching {
        repository.status(owner)
      }
        .getOrElse { error ->
          if (error.isAuthorizationCancelled() || error.isReadAccessFailure()) throw error
          null
        }
      // This is an explicit action. Replaying the saved wallet/code pair is idempotent;
      // background reads never redeem, and an unresolved attempt never falls through to creation.
      val status =
        if (
          observed != null &&
            (observed.eligibility == ReferralEligibility.BOUND || observed.tradingAccount != null)
        )
          observed
        else
          repository.apply(
            owner,
            checkNotNull(pending ?: observed?.code ?: form.appliedCode) {
              "Referral confirmation pending"
            },
            setupPrompt.copy(requireFreshAuthorization = !withinConfirmedSetup),
          )
      check(status.eligibility == ReferralEligibility.BOUND || status.tradingAccount != null) {
        "Referral confirmation pending"
      }
      preferred = status.tradingAccount
    } else if (
      form.enabled && form.input.isNotBlank() && form.eligibility == ReferralEligibility.ELIGIBLE
    ) {
      check(form.canApply) { "Check your referral code" }
      check(referralController.state.value.input == form.input) { "The referral code changed" }
      val status =
        referralController.apply(
          setupPrompt.copy(requireFreshAuthorization = !withinConfirmedSetup),
        )
      check(status.eligibility == ReferralEligibility.BOUND || status.tradingAccount != null) {
        "Referral confirmation pending"
      }
      preferred = status.tradingAccount
    } else if (form.eligibility == ReferralEligibility.BOUND) {
      preferred = form.tradingAccount
    } else if (form.enabled && form.input.isNotBlank() && form.eligibility == null) {
      error("Referrals unavailable")
    } else if (activeProfile()?.tradingAccountOpened != true) return null
    val candidates = withTimeoutOrNull(10_000) { accounts.subaccounts(owner) }
    val account =
      if (preferred != null)
        candidates?.firstOrNull { credentials.sameAddress(it.address, preferred) }
      else candidates?.firstOrNull { it.primary } ?: candidates?.firstOrNull()
    check(account != null) { "Your trading account isn’t available yet" }
    check(preferences.values.first().activeProfileId == saved.activeProfileId) {
      "The selected wallet changed"
    }
    preferences.setTradingAccountOpened(saved.activeProfileId)
    return account.address
  }

  suspend fun activeProfile(): AccountProfile? {
    val saved = preferences.values.first()
    return saved.profiles.firstOrNull { it.id == saved.activeProfileId }
  }

  fun continueSubaccount() =
    launchAction("That account couldn’t be opened.") {
      val address = local.value.selectedSubaccount ?: local.value.input.trim()
      require(address.isNotBlank()) { "Select a trading account" }
      accounts.selectTradingAccount(address, setupPrompt)
      if (wallets.profile.first().ownerAddress != null) {
        local.value = local.value.copy(step = OnboardingStep.ENABLE_TRADING, input = "")
      } else {
        onFinishSetup()
      }
    }

  fun enableTrading(feePayment: FeePayment = FeePayment.SPONSORED) =
    launchAction("Trading wasn’t enabled on this device.") {
      // Enabling trading and builder support are separate transactions confirmed once, together.
      accounts.confirmedSetup(EnableTradingPrompt) {
        wallets.createApiWallet(setupPrompt)
        delegateApiAndFinish(feePayment)
      }
    }

  fun importTradingKey() =
    launchAction("That trading key wasn’t imported.") {
      accounts.importTradingKey(
        local.value.input.trim(),
        local.value.tradingAccountInput.trim(),
        VaultPrompt("Import trading account", "Confirm your identity"),
      )
      preferences.setBuilderSupport(
        builderAddress = builderFee?.address,
        builderFeeBps = 0,
        builderApproved = false,
        maxBps = builderFee?.maxBps ?: 10,
      )
      onFinishSetup()
    }

  /**
   * Looks the trading account up quietly after typing settles; the result only ever adds a hint.
   */
  fun checkTradingAccount() {
    tradingAccountCheckJob?.cancel()
    val state = local.value
    val address = state.tradingAccountInput.trim()
    if (!state.apiImport || !credentials.isAddress(address)) return
    tradingAccountCheckJob = scope.launch {
      delay(TRADING_ACCOUNT_CHECK_DELAY_MS)
      val ownAddress = credentials.keyAddress(state.input)
      val check =
        if (ownAddress != null && credentials.sameAddress(ownAddress, address)) {
          TradingAccountCheck.KEY_ADDRESS
        } else {
          when (accounts.tradingAccountStatus(address)) {
            TradingAccountStatus.ACTIVE -> TradingAccountCheck.TRADING_ACCOUNT
            TradingAccountStatus.INACTIVE -> TradingAccountCheck.CLOSED
            TradingAccountStatus.NOT_A_TRADING_ACCOUNT -> TradingAccountCheck.WALLET
            null -> TradingAccountCheck.UNKNOWN
          }
        }
      if (local.value.tradingAccountInput.trim() == address) {
        local.value = local.value.copy(tradingAccountCheck = check)
      }
    }
  }

  private suspend fun delegateApiAndFinish(feePayment: FeePayment = FeePayment.SPONSORED) {
    local.value =
      local.value.copy(
        setupOperation = SetupOperation.ENABLE_TRADING,
        setupTransaction = null,
        setupFee = null,
      )
    accounts.prepareTradingWallet(
      VaultPrompt(title = "Enable trading", subtitle = "Confirm your identity"),
      feePayment = feePayment,
    )
    val builder = builderFee
    if (activeProfile()?.builderApproved == true) {
      // Approved by an earlier attempt; nothing to send again.
    } else if (builder != null && builder.offeredInSetup && local.value.builderOptIn) {
      val approval = runSuspendCatching {
        // Always sponsored: agreeing to pay for enabling trading isn't agreeing to pay for this
        // too.
        accounts.approveBuilderFee(
          builderAddress = builder.address,
          feeBps = builder.maxBps.toUInt(),
          prompt =
            VaultPrompt(title = "Approve builder support", subtitle = "Confirm your identity"),
          feePayment = FeePayment.SPONSORED,
        )
      }
      if (approval.getOrNull() is ActionState.Committed) {
        preferences.setBuilderFeeBps(builder.defaultBps, maxBps = builder.maxBps)
      } else {
        preferences.setBuilderSupport(
          builderAddress = builder.address,
          builderFeeBps = 0,
          builderApproved = false,
          maxBps = builder.maxBps,
        )
        val reason =
          (approval.getOrNull() as? ActionState.Failed)?.message
            ?: approval.exceptionOrNull()?.message
        val outcome = "Trading is enabled, but builder support wasn’t turned on."
        val explained = lateActionFailure(reason, outcome)
        local.value =
          local.value.copy(builderNotice = "$explained You can turn it on later in Settings.")
        return
      }
    } else {
      preferences.setBuilderSupport(
        builderAddress = builderFee?.address,
        builderFeeBps = 0,
        builderApproved = false,
        maxBps = builderFee?.maxBps ?: 10,
      )
    }
    onFinishSetup()
  }

  /**
   * Whether the wallet can pay a fee Flare couldn't cover. The network sets the whole gas limit
   * aside before running a transaction, so that reserve, not the smaller fee, is what the balance
   * must meet.
   */
  suspend fun assessFee(failed: ActionState.Failed): SetupFee {
    val offer = checkNotNull(failed.selfPay)
    val estimate = offer.estimate
    // A wallet made here has no fee token to pay with, so there's no balance to check or charge.
    if (activeProfile()?.createdInApp == true) return SetupFee.AwaitingSponsor(estimate)
    val reserve = maxOf(offer.reserve ?: estimate, estimate)
    val owner = wallets.profile.first().ownerAddress
    val balance = runSuspendCatching { trading.ownerFeeBalance() }.getOrNull()
    return when {
      owner == null || balance == null -> SetupFee.Unchecked(estimate)
      balance >= reserve -> SetupFee.WalletCanPay(estimate, balance)
      else -> SetupFee.WalletNeedsFunds(estimate, reserve, balance, owner)
    }
  }
}
