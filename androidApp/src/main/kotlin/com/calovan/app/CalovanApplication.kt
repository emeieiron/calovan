package com.calovan.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.PushTokenRegistry
import com.calovan.app.design.AndroidPlatformNotifier
import com.calovan.app.design.newImageLoader
import com.calovan.app.di.CalovanAppHost
import com.calovan.app.feature.trade.RoomAudioForegroundService
import com.calovan.app.feature.trade.RoomLiveUpdateNotificationFactory
import com.calovan.app.security.AndroidWalletVault
import com.calovan.app.store.AppStatePreferences
import com.calovan.app.store.VenueStorage
import com.calovan.app.store.VenueStorageNamespace
import com.calovan.app.store.VenueStorageProvider
import com.calovan.app.store.androidAppPreferencesDataStore
import com.calovan.app.store.androidDatabaseBuilder
import com.calovan.app.store.androidPreferencesDataStore
import com.calovan.app.venue.Venue
import dev.gitlive.firebase.Firebase
import dev.gitlive.firebase.initialize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * Process-wide host for the unified Calovan Android app so configuration changes and venue switches
 * reuse Room, DataStore, HTTP clients, Koin containers, and the unlocked vault while true
 * backgrounding locks synchronously.
 */
class CalovanApplication :
  Application(), Application.ActivityLifecycleCallbacks, SingletonImageLoader.Factory {
  lateinit var walletVault: AndroidWalletVault
    private set

  lateinit var venues: List<Venue>
    private set

  lateinit var appStatePreferences: AppStatePreferences
    private set

  lateinit var host: CalovanAppHost
    private set

  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val startedMainActivities = mutableSetOf<Activity>()
  private val mutableForeground = MutableStateFlow(false)
  val isForeground: StateFlow<Boolean> = mutableForeground.asStateFlow()

  override fun onCreate() {
    super.onCreate()
    AndroidPlatformNotifier.assetBitmapProvider = com.calovan.app.design.CoilAssetBitmapProvider
    AndroidPlatformNotifier.init(applicationContext)
    runCatching { Firebase.initialize(this) }
    walletVault = AndroidWalletVault(applicationContext)
    venues = VenueRegistry.venues(applicationContext)
    appStatePreferences = AppStatePreferences(androidAppPreferencesDataStore(applicationContext))
    host =
      CalovanAppHost(
        walletVault = walletVault,
        storageProvider =
          VenueStorageProvider { _, namespace ->
            VenueStorage(
              databaseBuilder = androidDatabaseBuilder(applicationContext, namespace),
              preferences = androidPreferencesDataStore(applicationContext, namespace),
              namespace = namespace,
            )
          },
        namespaceForVenue = { VenueStorageNamespace.Namespaced(it.descriptor.id) },
        roomBaseUrl = getString(R.string.calovan_rooms_url),
        edgeWorkerUrl = getString(R.string.calovan_edge_worker_url),
        venues = venues,
        appStatePreferences = appStatePreferences,
        preferencesProvider = { _, namespace ->
          androidPreferencesDataStore(applicationContext, namespace)
        },
      )
    appScope.launch {
      isForeground.collectLatest { active ->
        if (active) {
          launch { host.warmAssetCatalog() }
          runSuspendCatching { host.unifiedMarketsRepository.refresh() }
          host.unifiedMarketsRepository.connectLive()
        }
      }
    }
    appScope.launch {
      isForeground.collectLatest { active ->
        if (active) {
          runSuspendCatching { host.warmConfiguredVenues() }
        }
      }
    }
    appScope.launch {
      PushTokenRegistry.token.filterNotNull().collect { token ->
        host.syncAllVenueAlerts(token)
      }
    }
    RoomLiveUpdateNotificationFactory.ensureChannel(applicationContext)
    RoomAudioForegroundService.onToggleMic = { host.toggleActiveRoomMic() }
    RoomAudioForegroundService.onLeaveRoom = { host.leaveActiveRoom() }
    registerActivityLifecycleCallbacks(this)
  }

  override fun newImageLoader(context: PlatformContext): ImageLoader = host.newImageLoader(context)

  override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

  override fun onActivityStarted(activity: Activity) {
    if (activity !is MainActivity) return
    startedMainActivities += activity
    mutableForeground.value = true
  }

  override fun onActivityResumed(activity: Activity) = Unit

  override fun onActivityPaused(activity: Activity) = Unit

  override fun onActivityStopped(activity: Activity) {
    if (activity !is MainActivity) return
    startedMainActivities.remove(activity)
    if (startedMainActivities.isEmpty() && !activity.isChangingConfigurations) {
      mutableForeground.value = false
      host.onBackground()
    }
  }

  override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

  override fun onActivityDestroyed(activity: Activity) = Unit
}
