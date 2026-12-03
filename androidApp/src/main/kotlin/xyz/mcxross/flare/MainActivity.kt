package xyz.mcxross.flare

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import xyz.mcxross.flare.design.FlareSplashScreen
import xyz.mcxross.flare.design.FlareTheme
import xyz.mcxross.flare.feature.trade.RoomInvite
import xyz.mcxross.flare.feature.trade.parseRoomInvite
import xyz.mcxross.flare.security.UnavailableWalletVault
import xyz.mcxross.flare.store.VenueStorage
import xyz.mcxross.flare.store.VenueStorageNamespace
import xyz.mcxross.flare.store.VenueStorageProvider
import xyz.mcxross.flare.store.androidDatabaseBuilder
import xyz.mcxross.flare.store.androidPreferencesDataStore

class MainActivity : FragmentActivity() {
  private val pendingRoomInvite = MutableStateFlow<RoomInvite?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    // One splash on every Android version. The app's first frame repeats it exactly, so the splash
    // is removed at once instead of fading out through black before the app appears.
    installSplashScreen().setOnExitAnimationListener { splash -> splash.remove() }
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)
    val app = application as FlareApplication
    app.walletVault.attach(this)
    captureRoomInvite(intent)

    setContent {
      val scope = rememberCoroutineScope()
      val appState by
        app.appStatePreferences.values.collectAsStateWithLifecycle(
          initialValue = app.appStatePreferences.latestValues,
        )
      val multiVenueStatusFlow = remember(app.host) { app.host.observeMultiVenueProfileStatus() }
      val multiVenueStatus by multiVenueStatusFlow.collectAsStateWithLifecycle(initialValue = null)
      val summariesFlow = remember(app.host) { app.host.observeVenueSummaries() }
      val venueSummaries by summariesFlow.collectAsStateWithLifecycle(initialValue = emptyList())

      val resolvedAppState = appState
      val resolvedMultiVenueStatus = multiVenueStatus
      if (resolvedAppState == null || resolvedMultiVenueStatus == null) {
        FlareTheme { FlareSplashScreen() }
      } else {
        val showFirstInstallIntro =
          !resolvedAppState.hasSeenIntro && !resolvedMultiVenueStatus.anyVenueHasProfiles
        App(
          host = app.host,
          venues = app.venues,
          activeVenueId = resolvedAppState.activeVenueId,
          onSelectVenue = { venueId ->
            scope.launch { app.appStatePreferences.setActiveVenueId(venueId) }
          },
          venueSummaries = venueSummaries,
          multiVenueStatus = resolvedMultiVenueStatus,
          browsingAllowed = true,
          onAllowBrowsing = {
            scope.launch { app.appStatePreferences.setBrowsingAllowed(true) }
          },
          showFirstInstallIntro = showFirstInstallIntro,
          onIntroFinished = {
            scope.launch { app.appStatePreferences.setHasSeenIntro(true) }
          },
          isForeground = app.isForeground,
          configureImageLoader = false,
          pendingRoomInvite = pendingRoomInvite,
          onConsumeRoomInvite = { pendingRoomInvite.value = null },
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    captureRoomInvite(intent)
  }

  private fun captureRoomInvite(intent: Intent?) {
    val raw = intent?.dataString ?: return
    parseRoomInvite(raw)?.let { pendingRoomInvite.value = it }
  }
}

@Preview
@Composable
fun AppAndroidPreview() {
  val context = LocalContext.current
  val venues = remember(context) { VenueRegistry.venues(context) }
  val storageProvider =
    remember(context) {
      VenueStorageProvider { _, namespace ->
        VenueStorage(
          databaseBuilder = androidDatabaseBuilder(context, namespace),
          preferences = androidPreferencesDataStore(context, namespace),
          namespace = namespace,
        )
      }
    }
  val host =
    remember(context) {
      xyz.mcxross.flare.di.FlareAppHost(
        walletVault = UnavailableWalletVault(),
        storageProvider = storageProvider,
        namespaceForVenue = { VenueStorageNamespace.Namespaced(it.descriptor.id) },
      )
    }
  App(
    host = host,
    venues = venues,
    activeVenueId = venues.first().descriptor.id,
  )
}
