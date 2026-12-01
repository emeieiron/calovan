package xyz.mcxross.flare.feature.onboarding

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
import xyz.mcxross.flare.di.ReusablePhraseProvider
import xyz.mcxross.flare.di.ReusablePhraseSource
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.testVenue
import xyz.mcxross.flare.testing.MemoryPreferences
import xyz.mcxross.flare.testing.SETUP_OWNER
import xyz.mcxross.flare.testing.SETUP_PHRASE
import xyz.mcxross.flare.testing.SetupAccounts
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

  private class FakePhraseProvider(
    private val sources: List<ReusablePhraseSource>,
    private val phrase: String,
  ) : ReusablePhraseProvider {
    var reads = 0

    override suspend fun sourcesFor(targetVenueId: String): List<ReusablePhraseSource> = sources

    override suspend fun readPhrase(source: ReusablePhraseSource, prompt: VaultPrompt): String {
      reads += 1
      return phrase
    }
  }
}
