package xyz.mcxross.flare.di

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.data.AssetCatalogRepository
import xyz.mcxross.flare.data.DefaultAssetCatalogRepository
import xyz.mcxross.flare.feature.settings.DirectJevKeyChecker
import xyz.mcxross.flare.feature.settings.JevKeyChecker
import xyz.mcxross.flare.jev.JevClient
import xyz.mcxross.flare.security.ForegroundWalletVault
import xyz.mcxross.flare.store.AppStatePreferences
import xyz.mcxross.flare.store.VenueStorageNamespace
import xyz.mcxross.flare.store.VenueStorageProvider
import xyz.mcxross.flare.venue.Venue

/** Process-wide clients and foreground vault shared across all venue containers. */
class FlareAppRoot(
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
  val root: FlareAppRoot,
  private val storageProvider: VenueStorageProvider,
  private val namespaceForVenue: (Venue) -> VenueStorageNamespace,
  private val roomBaseUrl: String = FlareRuntimeConfig.DEFAULT_ROOM_BASE_URL,
  private val edgeWorkerUrl: String = FlareRuntimeConfig.DEFAULT_EDGE_WORKER_URL,
  private val reusablePhraseProvider: ReusablePhraseProvider? = null,
) {
  private val containers = mutableMapOf<VenueStorageNamespace, VenueContainer>()
  private var sharedAssetCatalog: DefaultAssetCatalogRepository? = null

  fun cachedContainerOrNull(namespace: VenueStorageNamespace): VenueContainer? =
    containers[namespace]

  fun cachedContainers(): List<VenueContainer> = containers.values.toList()

  fun containerFor(venue: Venue): VenueContainer {
    val namespace = namespaceForVenue(venue)
    return containers.getOrPut(namespace) {
      val storage = storageProvider.storageFor(venue, namespace)
      val runtime =
        FlareRuntimeConfig(
          network = venue.descriptor.network,
          roomBaseUrl = roomBaseUrl,
          edgeWorkerUrl = edgeWorkerUrl,
        )
      val application = koinApplication {
        modules(
          flareVenueModule(
            root = root,
            venue = venue,
            runtime = runtime,
            storage = storage,
            reusablePhraseProvider = reusablePhraseProvider,
            resolveSharedAssetCatalog = { create ->
              sharedAssetCatalog ?: create().also { sharedAssetCatalog = it }
            },
          ),
        )
      }
      VenueContainer(venue = venue, namespace = namespace, koinApplication = application)
    }
  }

  fun close() {
    sharedAssetCatalog?.close()
    sharedAssetCatalog = null
    containers.values.forEach(VenueContainer::close)
    containers.clear()
    root.close()
  }
}
