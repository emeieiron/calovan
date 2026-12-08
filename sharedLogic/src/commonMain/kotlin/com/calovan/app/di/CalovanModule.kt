package com.calovan.app.di

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.room3.RoomDatabase
import com.calovan.app.core.CalovanRuntimeConfig
import com.calovan.app.data.AccountSetupGate
import com.calovan.app.data.AlertPolicyLimits
import com.calovan.app.data.AssetCatalogRepository
import com.calovan.app.data.DefaultAssetCatalogRepository
import com.calovan.app.data.PriceAlertMonitor
import com.calovan.app.data.PriceAlertRemoteSync
import com.calovan.app.data.PushTokenProvider
import com.calovan.app.data.WorkerPriceAlertRemoteSync
import com.calovan.app.data.createPushTokenProvider
import com.calovan.app.design.PlatformNotifier
import com.calovan.app.design.createPlatformNotifier
import com.calovan.app.feature.auto.AutoTradingRuntime
import com.calovan.app.feature.auto.AutoTradingViewModel
import com.calovan.app.feature.onboarding.OnboardingViewModel
import com.calovan.app.feature.portfolio.PortfolioViewModel
import com.calovan.app.feature.predictions.PredictionDetailViewModel
import com.calovan.app.feature.settings.JevSettingsViewModel
import com.calovan.app.feature.settings.SettingsViewModel
import com.calovan.app.feature.strategies.StrategiesViewModel
import com.calovan.app.feature.trade.ActiveRoomController
import com.calovan.app.feature.trade.TradeRoomClient
import com.calovan.app.feature.trade.TradeViewModel
import com.calovan.app.jev.JevClient
import com.calovan.app.security.JevCredentials
import com.calovan.app.security.VenueWalletVault
import com.calovan.app.store.AppPreferences
import com.calovan.app.store.CalovanDatabase
import com.calovan.app.store.PreferencesSwapOperationStore
import com.calovan.app.store.SwapOperationStore
import com.calovan.app.store.VenueStorage
import com.calovan.app.store.buildCalovanDatabase
import com.calovan.app.strategies.DecisionModel
import com.calovan.app.venue.Venue
import com.calovan.app.venue.VenueDescriptor
import org.koin.core.module.Module
import org.koin.core.module.dsl.bind
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.dsl.onClose

/**
 * Isolated per-venue module bridging process-wide [root] clients and foreground vault with
 * [storage]-namespaced database, preferences, wallet vault facade, and ViewModels.
 */
fun calovanVenueModule(
  root: CalovanAppRoot,
  venue: Venue,
  runtime: CalovanRuntimeConfig,
  storage: VenueStorage,
  reusablePhraseProvider: ReusablePhraseProvider? = null,
  resolveSharedAssetCatalog: ((() -> DefaultAssetCatalogRepository) -> AssetCatalogRepository)? =
    null,
  resolveSharedActiveRoom: ((() -> ActiveRoomController) -> ActiveRoomController)? = null,
): Module = module {
  single { root.httpClient }
  single(named("ws")) { root.wsHttpClient }
  single { root.jevClient }
  single { root.jevKeyChecker }
  single { TradeRoomClient(get(), get(named("ws")), get<CalovanRuntimeConfig>()) }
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
      resolveSharedActiveRoom = resolveSharedActiveRoom,
    ),
  )
  includes(venue.module())
}

private fun venueStorageAndFeatureModule(
  databaseBuilder: RoomDatabase.Builder<CalovanDatabase>?,
  preferences: DataStore<Preferences>,
  databaseOverride: CalovanDatabase? = null,
  resolveSharedAssetCatalog: ((() -> DefaultAssetCatalogRepository) -> AssetCatalogRepository)? =
    null,
  resolveSharedActiveRoom: ((() -> ActiveRoomController) -> ActiveRoomController)? = null,
) = module {
  single { VenueWalletVault(get(), get()) }
  single {
    databaseOverride
      ?: buildCalovanDatabase(requireNotNull(databaseBuilder) { "Missing databaseBuilder" })
  } onClose { db -> if (databaseOverride == null) db?.close() }
  single { get<CalovanDatabase>().marketCacheDao() }
  single { get<CalovanDatabase>().predictionFeedDao() }
  single { get<CalovanDatabase>().assetCatalogDao() }
  single { get<CalovanDatabase>().transactionJournalDao() }
  single { get<CalovanDatabase>().priceAlertDao() }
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
        get<CalovanRuntimeConfig>().let { cfg ->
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
  if (resolveSharedActiveRoom != null) {
    single<ActiveRoomController> {
      resolveSharedActiveRoom {
        ActiveRoomController(
          roomClient = getOrNull(),
          markets = get(),
          accounts = get(),
          wallets = get(),
          preferences = get(),
          venue = get(),
        )
      }
    }
  } else {
    single {
      ActiveRoomController(
        roomClient = getOrNull(),
        markets = get(),
        accounts = get(),
        wallets = get(),
        preferences = get(),
        venue = get(),
      )
    } onClose { it?.close() }
  }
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
      referrals = getOrNull(),
    )
  }
}
