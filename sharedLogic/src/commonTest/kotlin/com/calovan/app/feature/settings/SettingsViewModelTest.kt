package com.calovan.app.feature.settings

import com.calovan.app.BareCapabilities
import com.calovan.app.data.AccountRepository
import com.calovan.app.data.CredentialFormat
import com.calovan.app.data.CredentialParser
import com.calovan.app.data.FeePayment
import com.calovan.app.data.SessionRepository
import com.calovan.app.data.WalletProfile
import com.calovan.app.data.WalletRepository
import com.calovan.app.security.VaultPrompt
import com.calovan.app.store.AccountProfile
import com.calovan.app.store.AppPreferences
import com.calovan.app.testVenue
import com.calovan.app.testing.FakeSessionRepository
import com.calovan.app.testing.MemoryPreferences
import com.calovan.app.testing.SetupAccounts
import com.calovan.app.testing.SetupWallets
import com.calovan.app.venue.WithdrawalTerms
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.NetworkFee
import com.calovan.app.venue.model.RewardPoints
import com.calovan.app.venue.model.Rewards
import com.calovan.app.venue.model.SelfPayOffer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

  private val testDispatcher = UnconfinedTestDispatcher()

  @BeforeTest
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
  }

  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private class FakeWalletRepository :
    SetupWallets(
      initialProfile = WalletProfile(ownerAddress = "0xowner", apiWalletAddress = "0xapi"),
    ) {
    val removed = mutableListOf<String>()

    override suspend fun exportOwnerMnemonic(prompt: VaultPrompt): String = "word1 word2"

    override suspend fun exportApiWallet(prompt: VaultPrompt): String = "key"

    override suspend fun removeOwner(prompt: VaultPrompt) {
      removed += "owner"
    }

    override suspend fun removeApiWallet(prompt: VaultPrompt) {
      removed += "api"
    }
  }

  private class FakeAccountRepository : SetupAccounts() {
    var withdrawCallCount = 0
    var lastWithdrawAmount = ""
    var lastWithdrawDestination: String? = null
    var rewardReads = 0
    val transfers = mutableListOf<Pair<String, String>>()
    lateinit var preferences: AppPreferences
    val approvals = mutableListOf<FeePayment>()
    var onApproveResult: (FeePayment) -> ActionState = { ActionState.Committed("0x") }

    override suspend fun delegateApiWallet(
      prompt: VaultPrompt,
      feePayment: FeePayment,
    ): ActionState = ActionState.Committed("0xdel")

    override fun depositUsdc(
      amount: String,
      prompt: VaultPrompt,
      feePayment: FeePayment,
    ): Flow<ActionState> = flowOf(ActionState.Committed("0xdep"))

    override fun withdrawUsdc(
      amount: String,
      destination: String?,
      prompt: VaultPrompt,
      feePayment: FeePayment,
    ): Flow<ActionState> {
      withdrawCallCount++
      lastWithdrawAmount = amount
      lastWithdrawDestination = destination
      return flowOf(ActionState.Committed("0xwithdraw_hash_123"))
    }

    override fun transferUsdc(
      amount: String,
      destination: String,
      prompt: VaultPrompt,
    ): Flow<ActionState> {
      transfers += amount to destination
      return flowOf(ActionState.Committed("0xsend"))
    }

    override suspend fun approveBuilderFee(
      builderAddress: String,
      feeBps: UInt,
      prompt: VaultPrompt,
      feePayment: FeePayment,
      product: MarketKind,
    ): ActionState {
      approvals += feePayment
      return onApproveResult(feePayment)
    }

    override suspend fun rewards(): Rewards {
      rewardReads++
      return Rewards(points = RewardPoints(total = 120.0))
    }

    override suspend fun redeemReferralCode(code: String): Boolean = true

    override fun contribute(
      vaultAddress: String,
      amount: String,
      prompt: VaultPrompt,
      feePayment: FeePayment,
    ): Flow<ActionState> = flowOf(ActionState.Committed("0xvault"))

    override fun redeem(
      vaultAddress: String,
      shares: String,
      prompt: VaultPrompt,
      feePayment: FeePayment,
    ): Flow<ActionState> = flowOf(ActionState.Committed("0xvault"))
  }

  @Test
  fun withdrawIntentValidationAndSubmission() = runTest {
    val fakeAccounts = FakeAccountRepository()
    val vm =
      SettingsViewModel(
        preferences = AppPreferences(MemoryPreferences()),
        wallets = FakeWalletRepository(),
        accounts = fakeAccounts,
        sessions = FakeSessionRepository(),
        rewardsRepository = fakeAccounts,
        venue = testVenue(),
        credentials = AddressCredentials,
      )

    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

    // Test input changes
    vm.onIntent(SettingsIntent.ChangeWithdrawDestination("0xa11ce"))
    assertEquals("0xa11ce", vm.uiState.value.withdrawDestination)

    vm.onIntent(SettingsIntent.ChangeWithdrawAmount("25.5"))
    assertEquals("25.5", vm.uiState.value.withdrawAmount)

    // Test submission without destination
    vm.onIntent(SettingsIntent.ChangeWithdrawDestination(""))
    vm.onIntent(SettingsIntent.SubmitWithdraw)
    assertEquals("Enter a valid Aptos address.", vm.uiState.value.withdrawError)

    // Test submission with invalid amount
    vm.onIntent(SettingsIntent.ChangeWithdrawDestination("0xa11ce"))
    vm.onIntent(SettingsIntent.ChangeWithdrawAmount("0"))
    vm.onIntent(SettingsIntent.SubmitWithdraw)
    assertEquals("Enter an amount greater than zero.", vm.uiState.value.withdrawError)

    // Test valid submission
    vm.onIntent(SettingsIntent.ChangeWithdrawAmount("50.0"))
    vm.onIntent(SettingsIntent.SubmitWithdraw)
    assertEquals(1, fakeAccounts.withdrawCallCount)
    assertEquals("50.0", fakeAccounts.lastWithdrawAmount)
    assertEquals("0xa11ce", fakeAccounts.lastWithdrawDestination)
    val tx = vm.uiState.value.withdrawTransaction
    kotlin.test.assertIs<ActionState.Committed>(tx)
    assertEquals("0xwithdraw_hash_123", tx.reference)

    // Test dismiss
    vm.onIntent(SettingsIntent.DismissWithdraw)
    assertEquals("", vm.uiState.value.withdrawDestination)
    assertEquals("", vm.uiState.value.withdrawAmount)
    assertNull(vm.uiState.value.withdrawTransaction)
    assertNull(vm.uiState.value.withdrawError)
  }

  @Test
  fun aSendOnTheVenueIsATransferAndAWithdrawalNamesItsNetwork() = runTest {
    val fakeAccounts = FakeAccountRepository()
    val venue =
      testVenue().copy(withdrawal = WithdrawalTerms("Arbitrum", "1", internalTransfers = true))
    val vm =
      SettingsViewModel(
        AppPreferences(MemoryPreferences()),
        FakeWalletRepository(),
        fakeAccounts,
        FakeSessionRepository(),
        fakeAccounts,
        venue,
        AddressCredentials,
      )
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

    vm.onIntent(SettingsIntent.ChangeWithdrawAmount("5"))
    vm.onIntent(SettingsIntent.SubmitWithdraw)
    assertEquals("Enter a valid Arbitrum address.", vm.uiState.value.withdrawError)
    vm.onIntent(SettingsIntent.SetWithdrawOnVenue(true))
    vm.onIntent(SettingsIntent.SubmitWithdraw)
    assertEquals("Enter a valid Aptos address.", vm.uiState.value.withdrawError)

    vm.onIntent(SettingsIntent.ChangeWithdrawDestination("0xa11ce"))
    vm.onIntent(SettingsIntent.SubmitWithdraw)

    assertEquals(listOf("5" to "0xa11ce"), fakeAccounts.transfers)
    assertEquals(0, fakeAccounts.withdrawCallCount)
    assertEquals(ActionState.Committed("0xsend"), vm.uiState.value.withdrawTransaction)
    vm.onIntent(SettingsIntent.DismissWithdraw)
    assertFalse(vm.uiState.value.withdrawOnVenue)
  }

  @Test
  fun removingAKeySignsOutOfTheVenueSession() = runTest {
    val wallets = FakeWalletRepository()
    val sessions = FakeSessionRepository()
    val vm = settingsViewModel(wallets, sessions)

    vm.onIntent(SettingsIntent.RemoveApi)
    vm.onIntent(SettingsIntent.RemoveOwner)

    assertEquals(listOf("api", "owner"), wallets.removed)
    assertEquals(2, sessions.invalidateCalls)
    assertNull(vm.uiState.value.error)
  }

  @Test
  fun removingAKeyWorksForVenuesWithoutASession() = runTest {
    val wallets = FakeWalletRepository()
    val vm = settingsViewModel(wallets, sessions = null)

    vm.onIntent(SettingsIntent.RemoveApi)

    assertEquals(listOf("api"), wallets.removed)
    assertNull(vm.uiState.value.error)
  }

  @Test
  fun venueSettingsComeFromTheDescriptor() = runTest {
    val accounts = FakeAccountRepository()
    val preferences = AppPreferences(MemoryPreferences())
    preferences.registerProfile(AccountProfile("owner", ownerAddress = "0xowner"))
    val vm =
      SettingsViewModel(
        preferences,
        FakeWalletRepository(),
        accounts,
        null,
        accounts,
        testVenue(),
        AddressCredentials,
      )
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

    assertEquals("https://proxy.test", vm.uiState.value.proxyUrl)
    assertEquals("0xb0b", vm.uiState.value.defaultBuilderAddress)
    assertEquals(120.0, vm.uiState.value.rewards?.points?.total)
    assertEquals(1, accounts.rewardReads)
  }

  @Test
  fun venuesWithoutRewardsOrTradingAccountsNeverLoadThem() = runTest {
    val accounts = FakeAccountRepository()
    val preferences = AppPreferences(MemoryPreferences())
    preferences.registerProfile(AccountProfile("owner", ownerAddress = "0xowner"))
    val vm =
      SettingsViewModel(
        preferences,
        FakeWalletRepository(),
        accounts,
        null,
        null,
        testVenue(BareCapabilities),
        AddressCredentials,
      )
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

    assertEquals(BareCapabilities, vm.uiState.value.capabilities)
    assertNull(vm.uiState.value.rewards)
    assertEquals(0, accounts.rewardReads)
  }

  private suspend fun kotlinx.coroutines.test.TestScope.creatingAccounts(
    accounts: FakeAccountRepository,
    builderApproved: Boolean,
    selected: String? = null,
    spotOptedIn: Boolean = false,
  ): SettingsViewModel {
    val preferences = AppPreferences(MemoryPreferences())
    accounts.preferences = preferences
    preferences.registerProfile(
      AccountProfile("owner", ownerAddress = "0xowner", selectedSubaccount = selected),
    )
    preferences.setBuilderSupport("0xbuilder", builderFeeBps = 5, builderApproved = builderApproved)
    selected?.let { preferences.setBuilderApproval(it, 1_000, spot = false) }
    if (spotOptedIn) preferences.setSpotBuilderApproved(true, "0xbuilder")
    val vm =
      SettingsViewModel(
        preferences,
        FakeWalletRepository(),
        accounts,
        null,
        accounts,
        testVenue(),
        AddressCredentials,
      )
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
    return vm
  }

  @Test
  fun anUnsponsoredBuilderApprovalWaitsForTheWalletToPay() = runTest {
    val accounts = FakeAccountRepository()
    accounts.onApproveResult = { feePayment ->
      if (feePayment == FeePayment.SPONSORED)
        ActionState.Failed(
          "Fee sponsorship is unavailable. You can choose to pay fees with APT.",
          reference = "sponsor:0x1",
          definitelyNotSubmitted = true,
          selfPay = SelfPayOffer(200uL, 2_000uL),
        )
      else ActionState.Committed("0xapproved")
    }
    val preferences = AppPreferences(MemoryPreferences())
    preferences.registerProfile(AccountProfile("owner", ownerAddress = "0xowner"))
    val vm =
      SettingsViewModel(
        preferences,
        FakeWalletRepository(),
        accounts,
        null,
        accounts,
        testVenue(),
        AddressCredentials,
      )
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

    vm.onIntent(SettingsIntent.SetBuilderFeeBps(MarketKind.PERP, 5))
    assertEquals(BuilderSelfPay(MarketKind.PERP, 5, 200uL), vm.uiState.value.builderSelfPay)
    assertNull(vm.uiState.value.error)

    vm.onIntent(SettingsIntent.ConfirmBuilderSelfPay)
    assertEquals(listOf(FeePayment.SPONSORED, FeePayment.SELF_PAY), accounts.approvals)
    assertNull(vm.uiState.value.builderSelfPay)
    assertNull(vm.uiState.value.error)
    assertEquals(5, preferences.values.first().builderFeeBps)
  }

  @Test
  fun anAbortedBuilderApprovalExplainsItselfWithoutOfferingSelfPay() = runTest {
    val accounts = FakeAccountRepository()
    accounts.onApproveResult = {
      ActionState.Failed(
        "Calovan’s builder account isn’t set up on the exchange yet.",
        definitelyNotSubmitted = false,
      )
    }
    val vm =
      SettingsViewModel(
        AppPreferences(MemoryPreferences()),
        FakeWalletRepository(),
        accounts,
        null,
        accounts,
        testVenue(),
        AddressCredentials,
      )
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

    vm.onIntent(SettingsIntent.SetBuilderFeeBps(MarketKind.PERP, 5))
    assertNull(vm.uiState.value.builderSelfPay)
    assertEquals(
      "Calovan’s builder account isn’t set up on the exchange yet.",
      vm.uiState.value.error,
    )
    assertEquals(listOf(FeePayment.SPONSORED), accounts.approvals)
  }

  @Test
  fun withdrawalCompletionDoesNotWaitForRefreshOrBecomeAFailureIfRefreshFails() = runTest {
    val preferences = AppPreferences(MemoryPreferences())
    preferences.registerProfile(
      AccountProfile("first", ownerAddress = "0x1", selectedSubaccount = "0x3"),
    )
    val gate = CompletableDeferred<Unit>()
    var refreshStarted = false
    val accounts =
      object : AccountRepository by FakeAccountRepository() {
        override fun withdrawUsdc(
          amount: String,
          destination: String?,
          prompt: VaultPrompt,
          feePayment: FeePayment,
        ) = flowOf(ActionState.Committed("confirmed"))

        override suspend fun restoreTrading() {
          refreshStarted = true
          gate.await()
          error("Refresh failed")
        }
      }
    val vm =
      SettingsViewModel(
        preferences,
        FakeWalletRepository(),
        accounts,
        null,
        null,
        testVenue(),
        AddressCredentials,
      )
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
    runCurrent()
    vm.onIntent(SettingsIntent.OpenWithdraw)
    vm.onIntent(SettingsIntent.ChangeWithdrawDestination("0x1"))
    vm.onIntent(SettingsIntent.ChangeWithdrawAmount("1"))
    vm.onIntent(SettingsIntent.SubmitWithdraw)
    runCurrent()
    kotlin.test.assertIs<ActionState.Committed>(vm.uiState.value.withdrawTransaction)
    kotlin.test.assertTrue(refreshStarted)
    assertFalse(vm.uiState.value.withdrawing)
    gate.complete(Unit)
    runCurrent()
    assertNull(vm.uiState.value.withdrawError)
    kotlin.test.assertIs<ActionState.Committed>(vm.uiState.value.withdrawTransaction)
  }

  @Test
  fun withdrawalFeesResolveImmediatelyForMaxAndRejectOldAccountResults() = runTest {
    val preferences = AppPreferences(MemoryPreferences())
    preferences.registerProfile(
      AccountProfile("first", ownerAddress = "0x1", selectedSubaccount = "0x3"),
    )
    val gate = CompletableDeferred<Unit>()
    val reads = mutableListOf<String>()
    val accounts =
      object : AccountRepository by FakeAccountRepository() {
        override suspend fun estimateFundingFee(amount: String, withdrawing: Boolean): NetworkFee {
          reads += amount
          if (amount == "2") withContext(NonCancellable) { gate.await() }
          return NetworkFee(amount.toULong() * 100uL, 5_000uL)
        }
      }
    val vm =
      SettingsViewModel(
        preferences,
        FakeWalletRepository(),
        accounts,
        null,
        null,
        testVenue(),
        AddressCredentials,
      )
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
    runCurrent()
    vm.onIntent(SettingsIntent.OpenWithdraw)
    vm.onIntent(SettingsIntent.ChangeWithdrawAmount("1", immediate = true))
    runCurrent()
    assertEquals(NetworkFee(100uL, 5_000uL), vm.uiState.value.withdrawNetworkFee)
    vm.onIntent(SettingsIntent.ChangeWithdrawAmount("1.0"))
    runCurrent()
    assertEquals(listOf("1"), reads)
    vm.onIntent(SettingsIntent.ChangeWithdrawAmount("2"))
    advanceTimeBy(176)
    runCurrent()
    preferences.registerProfile(
      AccountProfile("second", ownerAddress = "0x4", selectedSubaccount = "0x5"),
    )
    runCurrent()
    vm.onIntent(SettingsIntent.ChangeWithdrawAmount("3", immediate = true))
    runCurrent()
    gate.complete(Unit)
    runCurrent()
    assertEquals(NetworkFee(300uL, 5_000uL), vm.uiState.value.withdrawNetworkFee)
    vm.onIntent(SettingsIntent.DismissWithdraw)
    runCurrent()
    assertNull(vm.uiState.value.withdrawNetworkFee)
  }

  private fun settingsViewModel(wallets: WalletRepository, sessions: SessionRepository?) =
    SettingsViewModel(
      preferences = AppPreferences(MemoryPreferences()),
      wallets = wallets,
      accounts = FakeAccountRepository(),
      sessions = sessions,
      rewardsRepository = FakeAccountRepository(),
      venue = testVenue(),
      credentials = AddressCredentials,
    )

  /** Accepts `0x` addresses; nothing here parses keys. */
  private object AddressCredentials : CredentialParser {
    override fun detect(input: String) = CredentialFormat.UNKNOWN

    override fun normalize(input: String) = input

    override fun keyAddress(input: String): String? = null

    override fun sameAddress(first: String, second: String) = first == second

    override fun isAddress(input: String) = input.trim().matches(Regex("0x[0-9a-fA-F]+"))
  }
}
