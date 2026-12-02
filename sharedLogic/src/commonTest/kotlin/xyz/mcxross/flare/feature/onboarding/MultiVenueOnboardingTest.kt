package xyz.mcxross.flare.feature.onboarding

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import xyz.mcxross.flare.data.WalletProfile
import xyz.mcxross.flare.di.ReusablePhraseProvider
import xyz.mcxross.flare.di.ReusablePhraseSource
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AccountProfile
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.testVenue
import xyz.mcxross.flare.testing.MemoryPreferences
import xyz.mcxross.flare.testing.SETUP_OWNER
import xyz.mcxross.flare.testing.SETUP_PHRASE
import xyz.mcxross.flare.testing.SetupAccounts
import xyz.mcxross.flare.testing.SetupBackupWords
import xyz.mcxross.flare.testing.SetupCredentials
import xyz.mcxross.flare.testing.SetupTrading
import xyz.mcxross.flare.testing.SetupWallets
import xyz.mcxross.flare.venue.VenueSetup

@OptIn(ExperimentalCoroutinesApi::class)
class MultiVenueOnboardingTest {
  @BeforeTest
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
  }

  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun reusingPhraseOnDecibelRunsSmartTradingAccountDiscovery() = runTest {
    val accounts = SetupAccounts()
    val preferences = AppPreferences(MemoryPreferences())
    val source = ReusablePhraseSource("hyperliquid", "Hyperliquid", "owner_0xhl", "0xhl")
    val provider = FakePhraseProvider(listOf(source), SETUP_PHRASE)
    val vm =
      OnboardingViewModel(
        wallets = SetupWallets(preferences),
        credentials = SetupCredentials,
        accounts = accounts,
        preferences = preferences,
        venue = testVenue(setup = VenueSetup()),
        trading = SetupTrading,
        reusablePhrases = provider,
      )
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

    assertEquals(listOf(source), vm.uiState.value.reusablePhraseSources)
    vm.onIntent(OnboardingIntent.ReuseExistingPhrase(source))

    assertEquals(OnboardingStep.SUBACCOUNT, vm.uiState.value.step)
    assertEquals(listOf("discover"), accounts.events)
    assertEquals(1, provider.reads)
  }

  @Test
  fun reusingPhraseOnJupiterCompletesDirectWalletSetup() = runTest {
    val accounts = SetupAccounts()
    val preferences = AppPreferences(MemoryPreferences())
    val source = ReusablePhraseSource("decibel", "Decibel", "owner_0xdec", "0xdec")
    val provider = FakePhraseProvider(listOf(source), SETUP_PHRASE)
    val vm =
      OnboardingViewModel(
        wallets = SetupWallets(preferences),
        credentials = SetupCredentials,
        accounts = accounts,
        preferences = preferences,
        venue =
          testVenue(
            setup =
              VenueSetup(
                tradingAccounts = false,
                openTradingAccount = false,
                enableTrading = false,
              ),
          ),
        trading = SetupTrading,
        reusablePhrases = provider,
      )
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
    val effect = async(UnconfinedTestDispatcher(testScheduler)) { vm.effects.first() }

    vm.onIntent(OnboardingIntent.ReuseExistingPhrase(source))

    assertEquals(OnboardingEffect.Completed, effect.await())
    assertTrue(preferences.values.first().profiles.single().onboardingComplete)
    assertEquals(SETUP_OWNER, preferences.values.first().profiles.single().ownerAddress)
  }

  @Test
  fun setupModeShowsWelcomeAndBackFromImportReturnsToWelcomeWithoutCancellingSource() = runTest {
    val accounts = SetupAccounts()
    val preferences = AppPreferences(MemoryPreferences())
    val source = ReusablePhraseSource("decibel", "Decibel", "owner_0xdec", "0xdec")
    val provider = FakePhraseProvider(listOf(source), SETUP_PHRASE)
    val vm =
      OnboardingViewModel(
        wallets = SetupWallets(preferences),
        credentials = SetupCredentials,
        accounts = accounts,
        preferences = preferences,
        venue = testVenue(setup = VenueSetup()),
        trading = SetupTrading,
        reusablePhrases = provider,
      )
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

    vm.onIntent(OnboardingIntent.InitializeMode(SETUP))
    assertTrue(vm.uiState.value.showsWelcome(SETUP))
    assertEquals(OnboardingStep.WELCOME, vm.uiState.value.step)

    vm.onIntent(OnboardingIntent.ShowImport)
    assertEquals(OnboardingStep.IMPORT, vm.uiState.value.step)

    vm.onIntent(OnboardingIntent.Back)
    assertEquals(OnboardingStep.WELCOME, vm.uiState.value.step)
    assertTrue(vm.uiState.value.showsWelcome(SETUP))

    // Reuse phrase then back out before opening smart account: unfinished target profile is cleaned
    // while source phrase provider stays intact.
    vm.onIntent(OnboardingIntent.ReuseExistingPhrase(source))
    assertEquals(OnboardingStep.SUBACCOUNT, vm.uiState.value.step)
    vm.onIntent(OnboardingIntent.Back)
    assertEquals(OnboardingStep.WELCOME, vm.uiState.value.step)
    assertTrue(preferences.values.first().profiles.isEmpty())
    assertEquals(listOf(source), provider.sourcesFor("jupiter"))
  }

  @Test
  fun walletOnlyCreateSkipsWelcomeConfirmsBackupAndCompletesWithoutOpeningSmartAccount() = runTest {
    val accounts = SetupAccounts()
    val preferences = AppPreferences(MemoryPreferences())
    val provider = FakePhraseProvider(emptyList(), SETUP_PHRASE, failedSiblings = listOf("Decibel"))
    val vm =
      OnboardingViewModel(
        wallets = SetupWallets(preferences),
        credentials = SetupCredentials,
        accounts = accounts,
        preferences = preferences,
        venue =
          testVenue(
            setup =
              VenueSetup(
                tradingAccounts = false,
                openTradingAccount = false,
                enableTrading = false,
              ),
          ),
        trading = SetupTrading,
        reusablePhrases = provider,
      )
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
    val effect = async(UnconfinedTestDispatcher(testScheduler)) { vm.effects.first() }

    vm.onIntent(OnboardingIntent.InitializeMode(WALLET_ONLY_CREATE))
    assertEquals(OnboardingStep.SHOW_BACKUP, vm.uiState.value.step)
    assertFalse(vm.uiState.value.showsWelcome(WALLET_ONLY_CREATE))

    vm.onIntent(OnboardingIntent.RevealBackup)
    vm.onIntent(OnboardingIntent.ReviewBackup)
    assertEquals(OnboardingStep.CONFIRM_BACKUP, vm.uiState.value.step)

    for (index in vm.uiState.value.confirmationIndices) {
      vm.onIntent(OnboardingIntent.ChangeConfirmation(index, SetupBackupWords[index]))
    }
    vm.onIntent(OnboardingIntent.ConfirmBackup)

    assertEquals(OnboardingEffect.Completed, effect.await())
    assertTrue(preferences.values.first().profiles.single().ownerBackupConfirmed)
    assertTrue(preferences.values.first().profiles.single().onboardingComplete)
    assertEquals(1, provider.provisions)
  }

  @Test
  fun walletOnlyResumePreservesUnbackedProfileOnBackAndCompletesWhenConfirmed() = runTest {
    val accounts = SetupAccounts()
    val preferences = AppPreferences(MemoryPreferences())
    val pendingId = "owner_$SETUP_OWNER"
    preferences.registerProfile(
      AccountProfile(
        id = pendingId,
        ownerAddress = SETUP_OWNER,
        ownerBackupConfirmed = false,
        createdInApp = true,
        ownerIsRecoveryPhrase = true,
      ),
    )
    val wallets =
      SetupWallets(preferences).apply {
        profile.value = WalletProfile(ownerAddress = SETUP_OWNER, ownerBackupConfirmed = false)
      }
    val provider = FakePhraseProvider(emptyList(), SETUP_PHRASE)
    val vm =
      OnboardingViewModel(
        wallets = wallets,
        credentials = SetupCredentials,
        accounts = accounts,
        preferences = preferences,
        venue = testVenue(setup = VenueSetup()),
        trading = SetupTrading,
        reusablePhrases = provider,
      )
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
    val cancelled = async(UnconfinedTestDispatcher(testScheduler)) { vm.effects.first() }

    vm.onIntent(OnboardingIntent.InitializeMode(WALLET_ONLY_RESUME, pendingId))
    assertEquals(OnboardingStep.SHOW_BACKUP, vm.uiState.value.step)
    assertFalse(vm.uiState.value.backupRevealed)

    // Stepping back from a resumed backup leaves the pending profile intact for later resumption.
    vm.onIntent(OnboardingIntent.Back)
    assertEquals(OnboardingEffect.Cancelled, cancelled.await())
    assertEquals(1, preferences.values.first().profiles.size)
    assertFalse(preferences.values.first().profiles.single().ownerBackupConfirmed)
  }

  @Test
  fun walletOnlyImportSkipsWelcomeProvisionsSiblingsAndCompletes() = runTest {
    val accounts = SetupAccounts()
    val preferences = AppPreferences(MemoryPreferences())
    val provider = FakePhraseProvider(emptyList(), SETUP_PHRASE)
    val vm =
      OnboardingViewModel(
        wallets = SetupWallets(preferences),
        credentials = SetupCredentials,
        accounts = accounts,
        preferences = preferences,
        venue =
          testVenue(
            setup =
              VenueSetup(
                tradingAccounts = false,
                openTradingAccount = false,
                enableTrading = false,
              ),
          ),
        trading = SetupTrading,
        reusablePhrases = provider,
      )
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
    val effect = async(UnconfinedTestDispatcher(testScheduler)) { vm.effects.first() }

    val phrase12 =
      "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    vm.onIntent(OnboardingIntent.InitializeMode(WALLET_ONLY_IMPORT))
    assertEquals(OnboardingStep.IMPORT, vm.uiState.value.step)
    vm.onIntent(OnboardingIntent.ChangeInput(phrase12))
    vm.onIntent(OnboardingIntent.ImportCredential)

    assertEquals(OnboardingEffect.Completed, effect.await())
    assertEquals(1, provider.provisions)
    assertTrue(preferences.values.first().profiles.single().onboardingComplete)
  }

  private class FakePhraseProvider(
    private val sources: List<ReusablePhraseSource>,
    private val phrase: String,
    private val failedSiblings: List<String> = emptyList(),
  ) : ReusablePhraseProvider {
    var reads = 0
    var provisions = 0

    override suspend fun sourcesFor(targetVenueId: String): List<ReusablePhraseSource> = sources

    override suspend fun readPhrase(source: ReusablePhraseSource, prompt: VaultPrompt): String {
      reads += 1
      return phrase
    }

    override suspend fun provisionSiblingVenues(
      sourceVenueId: String,
      phrase: String,
      createdInApp: Boolean,
    ): List<String> {
      provisions += 1
      return failedSiblings
    }
  }
}
