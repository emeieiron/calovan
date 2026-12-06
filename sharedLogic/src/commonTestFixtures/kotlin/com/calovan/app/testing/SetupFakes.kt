package com.calovan.app.testing

import com.calovan.app.data.AccountHistoryKind
import com.calovan.app.data.AccountHistorySnapshot
import com.calovan.app.data.AccountRepository
import com.calovan.app.data.AccountSnapshot
import com.calovan.app.data.CredentialFormat
import com.calovan.app.data.CredentialParser
import com.calovan.app.data.FeePayment
import com.calovan.app.data.OwnerBackup
import com.calovan.app.data.PendingTransaction
import com.calovan.app.data.ReconciliationResult
import com.calovan.app.data.RewardsRepository
import com.calovan.app.data.TradingRepository
import com.calovan.app.data.VaultsRepository
import com.calovan.app.data.WalletProfile
import com.calovan.app.data.WalletRepository
import com.calovan.app.security.VaultPrompt
import com.calovan.app.store.AccountProfile
import com.calovan.app.store.AppPreferences
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.PortfolioChartRange
import com.calovan.app.venue.model.PortfolioMetric
import com.calovan.app.venue.model.Rewards
import com.calovan.app.venue.model.SeriesPoint
import com.calovan.app.venue.model.TradeAction
import com.calovan.app.venue.model.TradingAccount
import com.calovan.app.venue.model.TradingKey
import com.calovan.app.venue.model.TwapOrder
import com.calovan.app.venue.model.VaultPosition
import com.calovan.app.venue.model.VaultSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

const val SETUP_OWNER = "0xowner"
const val SETUP_PHRASE = "abandon abandon about"
val SetupBackupWords = listOf("alpha", "bravo", "charlie", "delta", "echo", "foxtrot")

/**
 * Keys held by the device for tests. With [preferences] it saves each wallet's profile, as the
 * venues' wallet repositories do.
 */
open class SetupWallets(
  private val preferences: AppPreferences? = null,
  initialProfile: WalletProfile = WalletProfile(),
) : WalletRepository {
  override val profile = MutableStateFlow(initialProfile)
  override val authorizationGeneration: Long = 0L

  override fun requireAuthorization(generation: Long) {}

  override suspend fun createOwner(prompt: VaultPrompt): OwnerBackup {
    preferences?.registerProfile(
      AccountProfile("owner_$SETUP_OWNER", ownerAddress = SETUP_OWNER, createdInApp = true),
    )
    profile.value = profile.value.copy(ownerAddress = SETUP_OWNER, ownerBackupConfirmed = false)
    return OwnerBackup(SETUP_OWNER, SetupBackupWords)
  }

  override suspend fun importOwner(phrase: String, prompt: VaultPrompt): String {
    preferences?.registerProfile(
      AccountProfile("owner_$SETUP_OWNER", ownerAddress = SETUP_OWNER, ownerBackupConfirmed = true),
    )
    profile.value = profile.value.copy(ownerAddress = SETUP_OWNER, ownerBackupConfirmed = true)
    return SETUP_OWNER
  }

  override suspend fun confirmOwnerBackup() {
    preferences?.setOwnerBackupConfirmed(true)
    profile.value = profile.value.copy(ownerBackupConfirmed = true)
  }

  override suspend fun createApiWallet(prompt: VaultPrompt): String {
    preferences?.setApiWallet("0xapi")
    profile.value = profile.value.copy(apiWalletAddress = "0xapi")
    return "0xapi"
  }

  override suspend fun importApiWallet(
    key: String,
    prompt: VaultPrompt,
    verify: suspend (address: String) -> Unit,
  ): String = error("Not used")

  override suspend fun exportOwnerMnemonic(prompt: VaultPrompt): String =
    SetupBackupWords.joinToString(" ")

  override suspend fun exportApiWallet(prompt: VaultPrompt): String = error("Not used")

  override suspend fun removeOwner(prompt: VaultPrompt) {}

  override suspend fun removeApiWallet(prompt: VaultPrompt) {}

  override fun lock() {}
}

object SetupCredentials : CredentialParser {
  override fun detect(input: String) = CredentialFormat.RECOVERY_PHRASE

  override fun normalize(input: String) = input

  override fun keyAddress(input: String): String? = null

  override fun sameAddress(first: String, second: String) = first == second

  override fun isAddress(input: String) = input.startsWith("0x")
}

/**
 * The account side of tests, recording what it was asked in [events]. [awaitingDeposit] stands for
 * an exchange that enables trading only once the account is funded; [depositCheckGate], when set,
 * holds the deposit check until it completes. With [preferences] it saves the selected account.
 */
open class SetupAccounts(
  private val preferences: AppPreferences? = null,
  initialSnapshot: AccountSnapshot = AccountSnapshot(),
  initialHistory: AccountHistorySnapshot = AccountHistorySnapshot(),
) : AccountRepository, VaultsRepository, RewardsRepository {
  val events = mutableListOf<String>()
  val listed =
    listOf(
      TradingAccount("0xa1", SETUP_OWNER, primary = true),
      TradingAccount("0xa2", SETUP_OWNER),
    )
  val mutableSnapshot = MutableStateFlow(initialSnapshot)
  val mutableHistory = MutableStateFlow(initialHistory)
  override val snapshot: StateFlow<AccountSnapshot> = mutableSnapshot
  override val history: StateFlow<AccountHistorySnapshot> = mutableHistory

  var awaitingDeposit = false
  var approveResult: ActionState = ActionState.Committed("0x")
  var depositCheckFails = false
  var depositChecks = 0
  var depositCheckGate: CompletableDeferred<Unit>? = null

  override suspend fun delegations(): List<TradingKey> = emptyList()

  override suspend fun revokeDelegation(address: String, prompt: VaultPrompt): ActionState =
    error("Not used")

  override suspend fun restoreTrading() {}

  override suspend fun importTradingKey(key: String, subaccount: String, prompt: VaultPrompt) {}

  override suspend fun discoverOwnerSubaccounts(prompt: VaultPrompt): List<TradingAccount> {
    events += "discover"
    return listed
  }

  override suspend fun subaccounts(owner: String): List<TradingAccount> = listed

  override suspend fun selectTradingAccount(subaccount: String, prompt: VaultPrompt) {
    events += "select $subaccount"
    preferences?.setSelectedSubaccount(subaccount)
  }

  override suspend fun createSubaccount(prompt: VaultPrompt, feePayment: FeePayment): ActionState =
    error("Not used")

  override suspend fun openTradingAccount(prompt: VaultPrompt): String {
    events += "open"
    return "0xa1"
  }

  override suspend fun delegateApiWallet(
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): ActionState = error("Not used")

  override suspend fun prepareTradingWallet(prompt: VaultPrompt, feePayment: FeePayment) {
    events += "prepare"
  }

  override suspend fun awaitsFirstDeposit(): Boolean {
    depositChecks++
    depositCheckGate?.await()
    check(!depositCheckFails) { "Offline" }
    return awaitingDeposit
  }

  override fun depositUsdc(amount: String, prompt: VaultPrompt, feePayment: FeePayment) =
    emptyFlow<ActionState>()

  override fun withdrawUsdc(
    amount: String,
    destination: String?,
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ) = emptyFlow<ActionState>()

  override suspend fun approveBuilderFee(
    builderAddress: String,
    feeBps: UInt,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    product: MarketKind,
  ): ActionState {
    events += "approve builder"
    return approveResult
  }

  override suspend fun revokeBuilderFee(
    builderAddress: String,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    product: MarketKind,
  ): ActionState = error("Not used")

  override suspend fun portfolioChart(range: PortfolioChartRange, metric: PortfolioMetric) =
    emptyList<SeriesPoint>()

  override suspend fun rewards(): Rewards? = null

  override suspend fun redeemReferralCode(code: String) = false

  override suspend fun activeTwaps() = emptyList<TwapOrder>()

  override suspend fun twapHistory(limit: Int) = emptyList<TwapOrder>()

  override suspend fun vaults(limit: Int) = emptyList<VaultSummary>()

  override suspend fun vaultPositions() = emptyList<VaultPosition>()

  override fun contribute(
    vaultAddress: String,
    amount: String,
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ) = emptyFlow<ActionState>()

  override fun redeem(
    vaultAddress: String,
    shares: String,
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ) = emptyFlow<ActionState>()

  override suspend fun refresh() {}

  override suspend fun refreshHistory() {}

  override suspend fun loadMoreHistory(kind: AccountHistoryKind) {}

  override fun startLive() {}
}

object SetupTrading : TradingRepository {
  override val pendingTransactions: Flow<List<PendingTransaction>> = MutableStateFlow(emptyList())

  override fun execute(
    action: TradeAction,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    onPrepared: suspend (String) -> Unit,
  ): Flow<ActionState> = emptyFlow()

  override suspend fun transactionStatus(reference: String) = ActionState.Pending(reference)

  override suspend fun tradingKeyFeeBalance() = 0uL

  override fun topUpTradingKey(amount: ULong, prompt: VaultPrompt) = emptyFlow<ActionState>()

  override suspend fun reconcilePending() = ReconciliationResult(0, 0)
}
