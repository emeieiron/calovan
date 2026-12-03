package xyz.mcxross.flare.di

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.room3.RoomDatabase
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import org.koin.core.module.Module
import org.koin.core.module.dsl.bind
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.dsl.onClose
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.data.AccountSetupGate
import xyz.mcxross.flare.data.AlertPolicyLimits
import xyz.mcxross.flare.data.AssetCatalogRepository
import xyz.mcxross.flare.data.DefaultAssetCatalogRepository
import xyz.mcxross.flare.data.PriceAlertMonitor
import xyz.mcxross.flare.data.PriceAlertRemoteSync
import xyz.mcxross.flare.data.PushTokenProvider
import xyz.mcxross.flare.data.WorkerPriceAlertRemoteSync
import xyz.mcxross.flare.data.createPushTokenProvider
import xyz.mcxross.flare.design.PlatformNotifier
import xyz.mcxross.flare.design.createPlatformNotifier
import xyz.mcxross.flare.feature.auto.AutoTradingRuntime
import xyz.mcxross.flare.feature.auto.AutoTradingViewModel
import xyz.mcxross.flare.feature.markets.MarketsViewModel
import xyz.mcxross.flare.feature.onboarding.OnboardingViewModel
import xyz.mcxross.flare.feature.portfolio.PortfolioViewModel
import xyz.mcxross.flare.feature.predictions.PredictionDetailViewModel
import xyz.mcxross.flare.feature.settings.DirectJevKeyChecker
import xyz.mcxross.flare.feature.settings.JevKeyChecker
import xyz.mcxross.flare.feature.settings.JevSettingsViewModel
import xyz.mcxross.flare.feature.settings.SettingsViewModel
import xyz.mcxross.flare.feature.strategies.StrategiesViewModel
import xyz.mcxross.flare.feature.trade.ActiveRoomController
import xyz.mcxross.flare.feature.trade.TradeRoomClient
import xyz.mcxross.flare.feature.trade.TradeViewModel
import xyz.mcxross.flare.jev.JevClient
import xyz.mcxross.flare.security.ForegroundWalletVault
import xyz.mcxross.flare.security.JevCredentials
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.FlareDatabase
import xyz.mcxross.flare.store.PreferencesSwapOperationStore
import xyz.mcxross.flare.store.SwapOperationStore
import xyz.mcxross.flare.store.VenueStorage
import xyz.mcxross.flare.store.VenueStorageNamespace
import xyz.mcxross.flare.store.buildFlareDatabase
import xyz.mcxross.flare.strategies.DecisionModel
import xyz.mcxross.flare.venue.Venue
import xyz.mcxross.flare.venue.VenueDescriptor

/**
 * The bindings every Flare build shares in a single-venue configuration, wrapping root clients and
 * storage alongside [venueModule].
 */
fun flareModule(
  venue: Venue,
  runtime: FlareRuntimeConfig,
  databaseBuilder: RoomDatabase.Builder<FlareDatabase>,
  preferences: DataStore<Preferences>,
  walletVault: ForegroundWalletVault,
) = module {
  includes(venue.module())
  single { venue.descriptor }
  single { runtime }
  single {
    HttpClient {
      install(ContentNegotiation) {
        json(
          Json {
            ignoreUnknownKeys = true
            explicitNulls = false
          },
        )
      }
      install(HttpTimeout) {
        connectTimeoutMillis = 10_000
        requestTimeoutMillis = 20_000
        socketTimeoutMillis = 20_000
      }
    }
  } onClose { it?.close() }
  single(named("ws")) {
    HttpClient {
      install(WebSockets)
      install(HttpTimeout) {
        connectTimeoutMillis = 10_000
        requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
        socketTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
      }
    }
  } onClose { it?.close() }
  single(named("jev")) {
    HttpClient {
      followRedirects = false
      install(ContentNegotiation) {
        json(
          Json {
            ignoreUnknownKeys = true
            explicitNulls = false
          },
        )
      }
      install(HttpTimeout) {
        requestTimeoutMillis = 10_000
        connectTimeoutMillis = 10_000
        socketTimeoutMillis = 10_000
      }
    }
  } onClose { it?.close() }
  single { JevClient(get(named("jev"))) } onClose { it?.close() }
  single<JevKeyChecker> { DirectJevKeyChecker(get(named("jev"))) }
  single { TradeRoomClient(get(), get(named("ws")), get<FlareRuntimeConfig>()) }
  single { walletVault }
  single<VenueStorageNamespace> { VenueStorageNamespace.LegacySingleVenue }
  includes(
    venueStorageAndFeatureModule(
      databaseBuilder = databaseBuilder,
      preferences = preferences,
    ),
  )
}

/**
 * Isolated per-venue module bridging process-wide [root] clients and foreground vault with
 * [storage]-namespaced database, preferences, wallet vault facade, and ViewModels.
 */
fun flareVenueModule(
  root: FlareAppRoot,
  venue: Venue,
  runtime: FlareRuntimeConfig,
  storage: VenueStorage,
  reusablePhraseProvider: ReusablePhraseProvider? = null,
  resolveSharedAssetCatalog: ((() -> DefaultAssetCatalogRepository) -> AssetCatalogRepository)? =
    null,
): Module = module {
  single { root.httpClient }
  single(named("ws")) { root.wsHttpClient }
  single(named("jev")) { root.jevHttpClient }
  single { root.jevClient }
  single { root.jevKeyChecker }
  single { TradeRoomClient(get(), get(named("ws")), get<FlareRuntimeConfig>()) }
  single { root.walletVault }
  root.appStatePreferences?.let { appState -> single { appState } }
  reusablePhraseProvider?.let { provider -> single { provider } }
  single { storage.namespace }
  single { venue.descriptor }
  single { runtime }
  includes(
    venueStorageAndFeatureModule(
      databaseBuilder = storage.databaseBuilder,
      databaseOverride = storage.databaseOverride,
      preferences = storage.preferences,
      resolveSharedAssetCatalog = resolveSharedAssetCatalog,
    ),
  )
  includes(venue.module())
}

private fun venueStorageAndFeatureModule(
  databaseBuilder: RoomDatabase.Builder<FlareDatabase>?,
  preferences: DataStore<Preferences>,
  databaseOverride: FlareDatabase? = null,
  resolveSharedAssetCatalog: ((() -> DefaultAssetCatalogRepository) -> AssetCatalogRepository)? =
    null,
) = module {
  single { VenueWalletVault(get(), get()) }
  single {
    databaseOverride
      ?: buildFlareDatabase(requireNotNull(databaseBuilder) { "Missing databaseBuilder" })
  } onClose { db -> if (databaseOverride == null) db?.close() }
  single { get<FlareDatabase>().marketCacheDao() }
  single { get<FlareDatabase>().predictionFeedDao() }
  single { get<FlareDatabase>().assetCatalogDao() }
  single { get<FlareDatabase>().transactionJournalDao() }
  single { get<FlareDatabase>().priceAlertDao() }
  single { get<FlareDatabase>().sessionRecapDao() }
  single<PlatformNotifier> { createPlatformNotifier() }
  single<PushTokenProvider> { createPushTokenProvider() }
  single<PriceAlertRemoteSync> {
    WorkerPriceAlertRemoteSync(
      http = get(),
      runtime = get(),
      venue = get(),
      preferences = get(),
      tokenProvider = get(),
    )
  }
  single {
    PriceAlertMonitor(
      alerts = get(),
      markets = get(),
      notifier = get(),
      onRoomAlertHit = { symbol, targetPrice, direction ->
        getOrNull<ActiveRoomController>()?.sendPriceAlertHit(symbol, targetPrice, direction)
      },
      remoteSync = get(),
      tokenProvider = get(),
      venueDisplayName = get<VenueDescriptor>().displayName,
      preferences = get(),
      assetCatalog = get(),
      initialLimits =
        get<FlareRuntimeConfig>().let { cfg ->
          AlertPolicyLimits(
            maxActiveAlerts = cfg.defaultMaxActiveAlerts,
            duplicateToleranceBps = cfg.defaultDuplicateAlertToleranceBps,
          )
        },
    )
  }
  single { preferences }
  singleOf(::AppPreferences)
  single<SwapOperationStore> { PreferencesSwapOperationStore(get()) }
  single { JevCredentials(get(), get(), getOrNull()) }
  single<DecisionModel> {
    val credentials = get<JevCredentials>()
    val client = get<JevClient>()
    DecisionModel { query -> credentials.withKey { key -> client.evaluate(query, key) } }
  }
  viewModelOf(::JevSettingsViewModel)
  single {
    AutoTradingRuntime(get(), get(), get(), get(), get(), get(), get(), get(), get())
  } onClose { it?.close() }
  single {
    ActiveRoomController(
      roomClient = getOrNull(),
      markets = get(),
      accounts = get(),
      wallets = get(),
      preferences = get(),
      venue = get(),
      recaps = get(),
    )
  } onClose { it?.close() }
  viewModelOf(::AutoTradingViewModel)
  viewModel { StrategiesViewModel(get(), get(), get(), get(), get(), get()) }
  single { AccountSetupGate(get(), get()) }
  if (resolveSharedAssetCatalog != null) {
    single<AssetCatalogRepository> {
      resolveSharedAssetCatalog { DefaultAssetCatalogRepository(get(), get()) }
    }
  } else {
    singleOf(::DefaultAssetCatalogRepository) { bind<AssetCatalogRepository>() } onClose
      {
        it?.close()
      }
  }
  viewModel {
    MarketsViewModel(get(), get(), get(), getOrNull(), computeDispatcher = Dispatchers.Default)
  }
  viewModel {
    OnboardingViewModel(get(), get(), get(), get(), get(), get(), getOrNull(), getOrNull())
  }
  // Only venues with vaults bind a VaultsRepository.
  viewModel {
    PortfolioViewModel(
      accounts = get(),
      wallets = get(),
      preferences = get(),
      trading = get(),
      markets = get(),
      marketDetails = get(),
      venue = get(),
      vaultsRepository = getOrNull(),
      rewardsRepository = getOrNull(),
      assetCatalog = getOrNull(),
      setupGate = getOrNull(),
      swaps = getOrNull(),
      predictionsRepository = getOrNull(),
      sessionRecapDao = get(),
    )
  }
  viewModel { (eventId: String, marketId: String?) ->
    PredictionDetailViewModel(
      eventId = eventId,
      initialMarketId = marketId,
      predictions = get(),
      accounts = get(),
      venue = get(),
      setupGate = getOrNull(),
    )
  }
  viewModel {
    TradeViewModel(
      charts = get(),
      markets = get(),
      marketDetails = get(),
      trading = get(),
      accounts = get(),
      wallets = get(),
      preferences = get(),
      venue = get(),
      activeRoom = get(),
      setupGate = getOrNull(),
      priceAlertMonitor = get(),
      priceAlertDao = get(),
      sessionRecapDao = get(),
    )
  }
  // Only venues with a backend session or reward programs bind those ports.
  viewModel {
    SettingsViewModel(
      preferences = get(),
      wallets = get(),
      accounts = get(),
      sessions = getOrNull(),
      rewardsRepository = getOrNull(),
      venue = get(),
      credentials = get(),
      setupGate = getOrNull(),
      walletBalances = getOrNull(),
      referrals = getOrNull(),
    )
  }
}
