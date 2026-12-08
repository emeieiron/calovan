package com.calovan.app.di

import com.calovan.app.core.CalovanRuntimeConfig
import com.calovan.app.data.DefaultAssetCatalogRepository
import com.calovan.app.feature.settings.DirectJevKeyChecker
import com.calovan.app.feature.settings.JevKeyChecker
import com.calovan.app.feature.trade.ActiveRoomController
import com.calovan.app.jev.JevClient
import com.calovan.app.security.ForegroundWalletVault
import com.calovan.app.store.AppStatePreferences
import com.calovan.app.store.VenueStorageNamespace
import com.calovan.app.store.VenueStorageProvider
import com.calovan.app.venue.Venue
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication

/** Process-wide clients and foreground vault shared across all venue containers. */
class CalovanAppRoot(
  val walletVault: ForegroundWalletVault,
  val appStatePreferences: AppStatePreferences? = null,
) {
  val httpClient: HttpClient = HttpClient {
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

  val wsHttpClient: HttpClient = HttpClient {
    install(WebSockets)
    install(HttpTimeout) {
      connectTimeoutMillis = 10_000
      requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
      socketTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
    }
  }

  val jevHttpClient: HttpClient = HttpClient {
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

  val jevClient: JevClient = JevClient(jevHttpClient)
  val jevKeyChecker: JevKeyChecker = DirectJevKeyChecker(jevHttpClient)

  fun close() {
    jevClient.close()
    jevHttpClient.close()
    wsHttpClient.close()
    httpClient.close()
  }
}

class VenueContainer(
  val venue: Venue,
  val namespace: VenueStorageNamespace,
  val koinApplication: KoinApplication,
) {
  fun close() {
    koinApplication.close()
  }
}

/**
 * Caches one isolated Koin container per [VenueStorageNamespace] so switching venues or recreating
 * an Android activity reuses the open Room database and DataStore instance.
 */
class VenueContainerRegistry(
  val root: CalovanAppRoot,
  private val storageProvider: VenueStorageProvider,
  private val namespaceForVenue: (Venue) -> VenueStorageNamespace,
  private val roomBaseUrl: String = CalovanRuntimeConfig.DEFAULT_ROOM_BASE_URL,
  private val edgeWorkerUrl: String = CalovanRuntimeConfig.DEFAULT_EDGE_WORKER_URL,
  private val reusablePhraseProvider: ReusablePhraseProvider? = null,
) {
  private val containers = mutableMapOf<VenueStorageNamespace, VenueContainer>()
  private var sharedAssetCatalog: DefaultAssetCatalogRepository? = null
  private var sharedActiveRoom: ActiveRoomController? = null

  fun sharedActiveRoomOrNull(): ActiveRoomController? = sharedActiveRoom

  fun cachedContainerOrNull(namespace: VenueStorageNamespace): VenueContainer? =
    containers[namespace]

  fun cachedContainers(): List<VenueContainer> = containers.values.toList()

  fun containerFor(venue: Venue): VenueContainer {
    val namespace = namespaceForVenue(venue)
    return containers.getOrPut(namespace) {
      val storage = storageProvider.storageFor(venue, namespace)
      val runtime =
        CalovanRuntimeConfig(
          network = venue.descriptor.network,
          roomBaseUrl = roomBaseUrl,
          edgeWorkerUrl = edgeWorkerUrl,
        )
      val application = koinApplication {
        modules(
          calovanVenueModule(
            root = root,
            venue = venue,
            runtime = runtime,
            storage = storage,
            reusablePhraseProvider = reusablePhraseProvider,
            resolveSharedAssetCatalog = { create ->
              sharedAssetCatalog ?: create().also { sharedAssetCatalog = it }
            },
            resolveSharedActiveRoom = { create ->
              sharedActiveRoom ?: create().also { sharedActiveRoom = it }
            },
          ),
        )
      }
      VenueContainer(venue = venue, namespace = namespace, koinApplication = application)
    }
  }

  fun close() {
    sharedActiveRoom?.close()
    sharedActiveRoom = null
    sharedAssetCatalog?.close()
    sharedAssetCatalog = null
    containers.values.forEach(VenueContainer::close)
    containers.clear()
    root.close()
  }
}
