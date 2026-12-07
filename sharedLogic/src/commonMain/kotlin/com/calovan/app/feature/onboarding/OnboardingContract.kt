package com.calovan.app.feature.onboarding

import com.calovan.app.data.WalletProfile
import com.calovan.app.di.ReusablePhraseSource
import com.calovan.app.feature.referrals.ReferralUiState
import com.calovan.app.security.VaultPrompt
import com.calovan.app.store.AccountProfile
import com.calovan.app.store.LEGACY_PROFILE_ID
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.TradingAccount

enum class OnboardingStep {
  WELCOME,
  IMPORT,
  SHOW_BACKUP,
  CONFIRM_BACKUP,
  SUBACCOUNT,
  /** A wallet Flare created opens its trading account and enables trading in one go. */
  OPEN_ACCOUNT,
  ENABLE_TRADING,
}

/**
 * What happens to a setup step's network fee after Flare couldn't cover it. Nothing is charged to
 * the wallet unless the person agrees to it here.
 */
sealed interface SetupFee {
  /** About what the fee itself comes to, in the fee token's smallest unit, as are the others. */
  val estimate: ULong

  /** The wallet can pay the fee, from its [balance]. */
  data class WalletCanPay(override val estimate: ULong, val balance: ULong) : SetupFee

  /**
   * The wallet can't pay yet: the network sets aside [reserve] before running the transaction, and
   * [address] holds only [balance].
   */
  data class WalletNeedsFunds(
    override val estimate: ULong,
    val reserve: ULong,
    val balance: ULong,
    val address: String,
  ) : SetupFee

  /** The wallet's balance couldn't be checked, so the step can only be tried again. */
  data class Unchecked(override val estimate: ULong) : SetupFee

  /**
   * A wallet Flare just created holds no fee token, so only Flare can pay; the step waits, saved,
   * until Flare can cover it.
   */
  data class AwaitingSponsor(override val estimate: ULong) : SetupFee
}

/** What the chain says about the trading account entered with a trading key. */
enum class TradingAccountCheck {
  UNKNOWN,
  TRADING_ACCOUNT,
  CLOSED,
  /** The key's own address, not the account it trades for. */
  KEY_ADDRESS,
  /** An address that isn't a trading account, most likely the owner's wallet. */
  WALLET,
}

/** The two on-chain steps of setup, so a fee fallback retries the step that failed. */
enum class SetupOperation {
  CREATE_ACCOUNT,
  ENABLE_TRADING,
}

data class OnboardingUiState(
  val step: OnboardingStep = OnboardingStep.WELCOME,
  val profile: WalletProfile = WalletProfile(),
  val profiles: List<AccountProfile> = emptyList(),
  val activeProfileId: String = LEGACY_PROFILE_ID,
  val input: String = "",
  val apiImport: Boolean = false,
  val tradingAccountInput: String = "",
  val tradingAccountCheck: TradingAccountCheck = TradingAccountCheck.UNKNOWN,
  val backupWords: List<String> = emptyList(),
  /** The phrase stays covered until the person asks to see it. */
  val backupRevealed: Boolean = false,
  val confirmationIndices: List<Int> = emptyList(),
  /** For each position to confirm, the right word and two others from the phrase, shuffled. */
  val confirmationOptions: Map<Int, List<String>> = emptyMap(),
  val confirmations: Map<Int, String> = emptyMap(),
  val subaccounts: List<TradingAccount> = emptyList(),
  val subaccountsLoaded: Boolean = false,
  val accountLookupError: String? = null,
  val selectedSubaccount: String? = null,
  /** A new wallet's trading account is open, whether or not trading is enabled yet. */
  val accountOpened: Boolean = false,
  val referral: ReferralUiState = ReferralUiState(),
  val setupTransaction: ActionState? = null,
  val setupOperation: SetupOperation? = null,
  /** Set when Flare couldn't cover the current step's network fee. */
  val setupFee: SetupFee? = null,
  val builderOptIn: Boolean = true,
  /**
   * Why builder support didn't turn on; setup is otherwise done and waits for the person to go on.
   */
  val builderNotice: String? = null,
  /** Setup was opened from inside the app, rather than as the first thing it shows. */
  val inApp: Boolean = false,
  /** Only the wallet is made here; no venue setup stages follow. */
  val walletOnly: Boolean = false,
  /** A resumed first setup went back to its start, so its first step is the welcome page again. */
  val startedOver: Boolean = false,
  /**
   * Other venues on this device holding a BIP-39 recovery phrase that can derive this venue's key.
   */
  val reusablePhraseSources: List<ReusablePhraseSource> = emptyList(),
  /** Sibling venue names that failed to derive during multichain provisioning, if any. */
  val failedSiblingVenues: List<String> = emptyList(),
  val busy: Boolean = false,
  val error: String? = null,
) {
  companion object {
    val Empty = OnboardingUiState()
  }
}

sealed interface OnboardingIntent {
  data class ChangeReferralCode(val code: String) : OnboardingIntent

  data class SetBuilderOptIn(val enabled: Boolean) : OnboardingIntent

  data class ChangeTradingAccount(val value: String) : OnboardingIntent

  data class SelectProfile(val id: String) : OnboardingIntent

  data object ConfirmSetupSelfPay : OnboardingIntent

  /** Runs the step whose fee couldn't be covered again, asking Flare to cover it once more. */
  data object RetrySetup : OnboardingIntent

  data object CreateOwner : OnboardingIntent

  data class ReuseExistingPhrase(val source: ReusablePhraseSource) : OnboardingIntent

  data object ShowImport : OnboardingIntent

  data object ImportCredential : OnboardingIntent

  data class SetApiImport(val enabled: Boolean) : OnboardingIntent

  data object RevealBackup : OnboardingIntent

  data object ReviewBackup : OnboardingIntent

  data object ConfirmBackup : OnboardingIntent

  data object DiscoverSubaccounts : OnboardingIntent

  data object ResumeReads : OnboardingIntent

  data object CreateSubaccount : OnboardingIntent

  data class SelectSubaccount(val address: String) : OnboardingIntent

  data object ContinueSubaccount : OnboardingIntent

  data object OpenAccount : OnboardingIntent

  data object EnableTrading : OnboardingIntent

  data object ContinueSetup : OnboardingIntent

  /** Leaves setup after reading why builder support didn't turn on. */
  data object FinishSetup : OnboardingIntent

  data class InitializeMode(val mode: String, val profileId: String? = null) : OnboardingIntent

  data object ClearSensitiveState : OnboardingIntent

  data object Back : OnboardingIntent

  data class ChangeInput(val value: String) : OnboardingIntent

  data class ChangeConfirmation(val index: Int, val value: String) : OnboardingIntent
}

sealed interface OnboardingEffect {
  data object Completed : OnboardingEffect

  data object Cancelled : OnboardingEffect
}

internal const val TRADING_ACCOUNT_CHECK_DELAY_MS = 400L

/** A first setup picked up where it stopped, as opposed to one opened from inside the app. */
const val RESUME = "RESUME"

/** Setting up a venue wallet from inside the app starting on the welcome choice step. */
const val SETUP = "SETUP"

/**
 * Creating or importing the universal multichain Flare wallet from a venue-neutral entry point
 * (e.g. Portfolio) without forcing any venue's on-chain account opening until traded on.
 */
const val WALLET_ONLY = "WALLET_ONLY"

/** Direct universal wallet creation straight into phrase reveal/backup (skips Welcome). */
const val WALLET_ONLY_CREATE = "WALLET_ONLY_CREATE"

/** Direct universal recovery-phrase import straight into Import (skips Welcome). */
const val WALLET_ONLY_IMPORT = "WALLET_ONLY_IMPORT"

/** Resuming an unconfirmed universal wallet backup straight into phrase reveal/verify. */
const val WALLET_ONLY_RESUME = "WALLET_ONLY_RESUME"

internal fun isWalletOnlyMode(mode: String?): Boolean =
  mode != null &&
    (mode.equals(WALLET_ONLY, ignoreCase = true) ||
      mode.equals(WALLET_ONLY_CREATE, ignoreCase = true) ||
      mode.equals(WALLET_ONLY_IMPORT, ignoreCase = true) ||
      mode.equals(WALLET_ONLY_RESUME, ignoreCase = true))

/** Finishing, from inside the app, a setup that was left for later. */
const val CONTINUE = "CONTINUE"

internal val OpenAccountPrompt = VaultPrompt("Open trading account", "Confirm your identity")
internal val EnableTradingPrompt = VaultPrompt("Enable trading", "Confirm your identity")
