package com.calovan.app.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calovan.app.data.AccountRepository
import com.calovan.app.data.CredentialParser
import com.calovan.app.data.FeePayment
import com.calovan.app.data.SetupTransactionException
import com.calovan.app.data.TradingRepository
import com.calovan.app.data.WalletRepository
import com.calovan.app.design.actionFailure
import com.calovan.app.di.ReusablePhraseProvider
import com.calovan.app.feature.referrals.ReferralController
import com.calovan.app.feature.referrals.ReferralRepository
import com.calovan.app.feature.referrals.ReferralUiState
import com.calovan.app.security.VaultPrompt
import com.calovan.app.store.AppPreferences
import com.calovan.app.store.tradingAccountNickname
import com.calovan.app.venue.VenueDescriptor
import com.calovan.app.venue.model.ActionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class OnboardingViewModel(
  wallets: WalletRepository,
  credentials: CredentialParser,
  accounts: AccountRepository,
  private val preferences: AppPreferences,
  private val venue: VenueDescriptor,
  trading: TradingRepository,
  referrals: ReferralRepository? = null,
  private val reusablePhrases: ReusablePhraseProvider? = null,
) : ViewModel() {
  private val local = MutableStateFlow(OnboardingUiState())
  private val effectChannel = Channel<OnboardingEffect>(Channel.BUFFERED)
  private var actionJob: Job? = null
  private var subflowMode: String? = null
  private var previousProfileId: String? = null
  private var createdProfileId: String? = null
  private val referralController = ReferralController(referrals, viewModelScope)

  private val setupPrompt = VaultPrompt("Continue setup", "Confirm your identity")

  private val setupController =
    OnboardingSetupController(
      wallets = wallets,
      credentials = credentials,
      accounts = accounts,
      preferences = preferences,
      trading = trading,
      referrals = referrals,
      referralController = referralController,
      setup = venue.setup,
      builderFee = venue.builderFee,
      setupPrompt = setupPrompt,
      scope = viewModelScope,
      local = local,
      subflowModeProvider = { subflowMode },
      showStep = ::show,
      onFinishSetup = ::finishSetupInternal,
      onLeaveSetupForLater = ::leaveSetupForLater,
      launchAction = ::launchAction,
    )

  private val backupController =
    OnboardingBackupController(
      wallets = wallets,
      setup = venue.setup,
      local = local,
      chooseTradingAccount = { showListFirst ->
        setupController.chooseTradingAccount(showListFirst)
      },
      activeProfile = { setupController.activeProfile() },
      onCreatedProfile = { createdProfileId = it },
      launchAction = ::launchAction,
      reusablePhrases = reusablePhrases,
      venueId = venue.id,
      venueDisplayName = venue.displayName,
      isWalletOnly = { isWalletOnlyMode(subflowMode) },
      onFinishWalletOnly = { finishWalletOnlyInternal(wallets) },
    )

  init {
    viewModelScope.launch {
      preferences.values.collect { saved ->
        referralController.context(saved.activeProfileId, saved.ownerAddress)
      }
    }
    if (reusablePhrases != null) {
      viewModelScope.launch {
        val sources = runCatching { reusablePhrases.sourcesFor(venue.id) }.getOrDefault(emptyList())
        local.value = local.value.copy(reusablePhraseSources = sources)
      }
    }
  }

  val effects = effectChannel.receiveAsFlow()

  val uiState: StateFlow<OnboardingUiState> =
    combine(local, wallets.profile, preferences.values, referralController.state) {
        state,
        profile,
        saved,
        referral ->
        val active = saved.profiles.firstOrNull { it.id == saved.activeProfileId }
        state.copy(
          profile = profile,
          referral =
            referral.takeIf {
              it.profileId == saved.activeProfileId && it.owner == saved.ownerAddress
            } ?: ReferralUiState(),
          profiles = saved.profiles,
          activeProfileId = saved.activeProfileId,
          subaccounts =
            state.subaccounts.map { account ->
              account.copy(label = active?.tradingAccountNickname(account.address) ?: account.label)
            },
        )
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = OnboardingUiState(),
      )

  fun onIntent(intent: OnboardingIntent) {
    when (intent) {
      is OnboardingIntent.ChangeReferralCode -> referralController.change(intent.code)
      is OnboardingIntent.InitializeMode -> initializeMode(intent.mode, intent.profileId)
      is OnboardingIntent.SetBuilderOptIn ->
        local.value = local.value.copy(builderOptIn = intent.enabled, error = null)
      is OnboardingIntent.SelectProfile ->
        launchAction("That account couldn’t be opened.") {
          clearSensitiveState()
          preferences.activateProfile(intent.id)
          if (preferences.values.first().onboardingComplete)
            effectChannel.send(OnboardingEffect.Completed)
        }
      is OnboardingIntent.ChangeTradingAccount -> {
        local.value =
          local.value.copy(
            tradingAccountInput = intent.value,
            tradingAccountCheck = TradingAccountCheck.UNKNOWN,
            error = null,
          )
        setupController.checkTradingAccount()
      }
      // The wallet pays only after the person has seen that it can, and agreed.
      OnboardingIntent.ConfirmSetupSelfPay ->
        if (local.value.setupFee is SetupFee.WalletCanPay) {
          when (local.value.setupOperation) {
            SetupOperation.CREATE_ACCOUNT -> setupController.createSubaccount(FeePayment.SELF_PAY)
            SetupOperation.ENABLE_TRADING,
            null -> setupController.enableTrading(FeePayment.SELF_PAY)
          }
        }
      OnboardingIntent.RetrySetup ->
        if (local.value.step == OnboardingStep.OPEN_ACCOUNT) setupController.openAccount()
        else
          when (local.value.setupOperation) {
            SetupOperation.CREATE_ACCOUNT -> setupController.createSubaccount()
            SetupOperation.ENABLE_TRADING,
            null -> setupController.enableTrading()
          }
      OnboardingIntent.CreateOwner -> backupController.createOwner()
      is OnboardingIntent.ReuseExistingPhrase -> backupController.reuseExistingPhrase(intent.source)
      OnboardingIntent.ShowImport -> show(OnboardingStep.IMPORT)
      OnboardingIntent.ImportCredential ->
        if (local.value.apiImport) setupController.importTradingKey()
        else backupController.importOwner()
      is OnboardingIntent.SetApiImport -> {
        local.value = local.value.copy(apiImport = intent.enabled, error = null)
        setupController.checkTradingAccount()
      }
      OnboardingIntent.RevealBackup -> backupController.revealBackup()
      OnboardingIntent.ReviewBackup ->
        local.value = local.value.copy(step = OnboardingStep.CONFIRM_BACKUP)
      OnboardingIntent.ConfirmBackup -> backupController.confirmBackup()
      OnboardingIntent.DiscoverSubaccounts -> setupController.discoverSubaccounts()
      OnboardingIntent.ResumeReads -> setupController.resumeReads()
      OnboardingIntent.CreateSubaccount -> setupController.createSubaccount()
      is OnboardingIntent.SelectSubaccount ->
        local.value = local.value.copy(selectedSubaccount = intent.address, input = intent.address)
      OnboardingIntent.ContinueSubaccount -> setupController.continueSubaccount()
      OnboardingIntent.OpenAccount -> setupController.openAccount()
      OnboardingIntent.EnableTrading -> setupController.enableTrading()
      OnboardingIntent.ContinueSetup -> setupController.prepareOwnerAccount()
      OnboardingIntent.FinishSetup ->
        if (local.value.builderNotice != null) {
          launchAction("Setup couldn’t finish.") {
            local.value = local.value.copy(builderNotice = null)
            finishSetupInternal()
          }
        }
      OnboardingIntent.ClearSensitiveState -> {
        setupController.cancelOnClear()
        actionJob?.cancel()
        actionJob = null
        backupController.clearSecrets()
      }
      OnboardingIntent.Back -> handleBack()
      is OnboardingIntent.ChangeInput -> {
        local.value = local.value.copy(input = intent.value, error = null)
        setupController.checkTradingAccount()
      }
      is OnboardingIntent.ChangeConfirmation ->
        backupController.changeConfirmation(intent.index, intent.value)
    }
  }

  private fun initializeMode(mode: String, profileId: String?) {
    if (mode.uppercase() == RESUME) {
      resume(profileId)
    } else if (subflowMode == null) {
      subflowMode = mode
      viewModelScope.launch {
        previousProfileId = preferences.values.first().activeProfileId
        when (mode.uppercase()) {
          "CREATE",
          WALLET_ONLY_CREATE -> backupController.createOwner()
          "IMPORT",
          WALLET_ONLY_IMPORT -> show(OnboardingStep.IMPORT)
          "SETUP",
          WALLET_ONLY -> {
            show(OnboardingStep.WELCOME)
            local.value = local.value.copy(startedOver = true)
          }
          CONTINUE,
          WALLET_ONLY_RESUME -> {
            profileId?.let { preferences.activateProfile(it) }
            setupController.prepareOwnerAccount()
          }
        }
      }
      local.value = local.value.copy(inApp = true, walletOnly = isWalletOnlyMode(mode))
    }
  }

  private fun handleBack() {
    setupController.cancelAccountLookup()
    if (local.value.step == OnboardingStep.OPEN_ACCOUNT && local.value.accountOpened) {
      // The account exists on chain; the only way from here is forward.
    } else if (
      local.value.step == OnboardingStep.ENABLE_TRADING && local.value.subaccounts.size > 1
    ) {
      local.value = local.value.copy(step = OnboardingStep.SUBACCOUNT, error = null)
    } else if (local.value.step == OnboardingStep.CONFIRM_BACKUP) {
      local.value =
        local.value.copy(
          step = OnboardingStep.SHOW_BACKUP,
          confirmations = emptyMap(),
          error = null,
        )
    } else if (subflowMode != null) {
      val returnToWelcome =
        (subflowMode.equals(SETUP, ignoreCase = true) ||
          subflowMode.equals(WALLET_ONLY, ignoreCase = true)) &&
          local.value.step != OnboardingStep.WELCOME
      val toClean = createdProfileId
      if (returnToWelcome) createdProfileId = null
      viewModelScope.launch {
        if (toClean != null) {
          val current = preferences.values.first()
          val profile = current.profiles.firstOrNull { it.id == toClean }
          if (profile?.onboardingComplete != true) {
            preferences.removeProfile(toClean)
          }
        }
        val previous = previousProfileId
        if (previous != null && preferences.values.first().profiles.any { it.id == previous }) {
          preferences.activateProfile(previous)
        }
        if (returnToWelcome) {
          show(OnboardingStep.WELCOME)
          local.value = local.value.copy(startedOver = true)
        } else {
          effectChannel.send(OnboardingEffect.Cancelled)
        }
      }
    } else {
      // Stepping back to the start of a first setup leaves nothing half made behind.
      val toClean = createdProfileId
      createdProfileId = null
      viewModelScope.launch {
        if (toClean != null) {
          val profile = preferences.values.first().profiles.firstOrNull { it.id == toClean }
          if (profile?.onboardingComplete != true) preferences.removeProfile(toClean)
        }
        show(OnboardingStep.WELCOME)
        local.value = local.value.copy(startedOver = true)
      }
    }
  }

  /**
   * Opens the app with setup left for later: a wallet set up here starts on the markets, and adds
   * funds and enables trading from there, where its actions say what they still wait for.
   */
  private suspend fun leaveSetupForLater() {
    preferences.deferSetup()
    createdProfileId = null
    clearSensitiveState()
    effectChannel.send(OnboardingEffect.Completed)
  }

  /**
   * Picks up a first setup that stopped, such as after the app was closed. It stays the first
   * setup: stepping back from it returns to the start and leaves no half-made wallet behind. Asked
   * again, as when the app unlocks once more, it keeps the place it already has.
   */
  private fun resume(profileId: String?) {
    if (profileId == null) return
    createdProfileId = profileId
    if (local.value.step != OnboardingStep.WELCOME) return
    viewModelScope.launch {
      if (preferences.values.first().profiles.any { it.id == profileId }) {
        preferences.activateProfile(profileId)
        setupController.prepareOwnerAccount()
      } else {
        local.value = local.value.copy(startedOver = true)
      }
    }
  }

  private suspend fun finishSetupInternal() {
    createdProfileId = null
    preferences.setOnboardingComplete(true)
    clearSensitiveState()
    effectChannel.send(OnboardingEffect.Completed)
  }

  /**
   * Completes venue-neutral multichain wallet creation without forcing an on-chain trading-account
   * activation flow until the user actually trades on that venue.
   */
  private suspend fun finishWalletOnlyInternal(wallets: WalletRepository) {
    val owner = wallets.profile.first().ownerAddress
    val setup = venue.setup
    createdProfileId = null
    when {
      !setup.openTradingAccount && !setup.enableTrading && !setup.tradingAccounts -> {
        if (owner != null) preferences.setSelectedSubaccount(owner)
        preferences.setOnboardingComplete(true)
      }
      setup.enableTrading && !setup.openTradingAccount && !setup.tradingAccounts -> {
        if (owner != null) preferences.setSelectedSubaccount(owner)
        preferences.deferSetup()
      }
      else -> {
        // Smart trading-account venues (e.g. Decibel) stay NEEDS_SETUP until traded on.
      }
    }
    clearSensitiveState()
    effectChannel.send(OnboardingEffect.Completed)
  }

  private fun show(step: OnboardingStep) {
    clearSensitiveState(step)
  }

  private fun clearSensitiveState(step: OnboardingStep = OnboardingStep.WELCOME) {
    setupController.cancelAccountLookup()
    local.value =
      OnboardingUiState(
        step = step,
        profile = local.value.profile,
        busy = local.value.busy,
        builderOptIn = local.value.builderOptIn,
        inApp = local.value.inApp,
        startedOver = local.value.startedOver,
        reusablePhraseSources = local.value.reusablePhraseSources,
      )
  }

  /** [outcome] states what did not happen, so a failure reads as a result instead of a log line. */
  private fun launchAction(outcome: String, block: suspend () -> Unit) {
    if (local.value.busy) return
    actionJob = viewModelScope.launch {
      local.value = local.value.copy(busy = true, error = null)
      try {
        block()
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: SetupTransactionException) {
        val failed = error.transaction as? ActionState.Failed
        local.value =
          if (failed?.selfPay != null) {
            local.value.copy(
              setupTransaction = failed,
              setupFee = setupController.assessFee(failed),
            )
          } else {
            local.value.copy(
              setupTransaction = error.transaction,
              error =
                actionFailure(
                  failed?.message,
                  if (local.value.setupOperation == SetupOperation.CREATE_ACCOUNT) {
                    "Your trading account wasn’t opened."
                  } else {
                    "Trading wasn’t enabled on this device."
                  },
                ),
            )
          }
      } catch (error: Throwable) {
        local.value = local.value.copy(error = actionFailure(error.message, outcome))
      } finally {
        local.value = local.value.copy(busy = false)
      }
    }
  }
}
