package xyz.mcxross.flare.data

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.URLProtocol
import io.ktor.http.parseUrl
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import xyz.mcxross.flare.core.normalizeSha256
import xyz.mcxross.flare.store.AssetCatalogDao
import xyz.mcxross.flare.store.AssetCatalogSyncEntity
import xyz.mcxross.flare.store.AssetMetadataEntity

private const val ASSET_CATALOG_URL = "https://flare.mcxross.xyz/api/assets/v1/manifest.json"
private const val ASSET_CATALOG_ORIGIN = "https://flare.mcxross.xyz"
private const val ASSET_CATALOG_HOST = "flare.mcxross.xyz"

@Serializable
data class AssetManifest(
  val schemaVersion: Int,
  val revision: String,
  val assets: List<AssetManifestEntry>,
)

@Serializable
data class AssetManifestEntry(
  val symbol: String,
  val name: String,
  val kind: String,
  val icon: String? = null,
  val sha256: String? = null,
)

data class AssetMetadata(
  val symbol: String,
  val name: String,
  val kind: String,
  val iconUrl: String?,
  val sha256: String?,
)

interface AssetCatalogRepository {
  val assets: StateFlow<Map<String, AssetMetadata>>

  suspend fun refresh()

  fun assetFor(symbol: String): AssetMetadata? = assets.value[assetKey(symbol)]
}

class DefaultAssetCatalogRepository(
  private val httpClient: HttpClient,
  private val cache: AssetCatalogDao,
) : AssetCatalogRepository {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val refreshMutex = Mutex()

  override val assets: StateFlow<Map<String, AssetMetadata>> =
    cache
      .observeAssets()
      .map { rows -> rows.associate { it.symbolKey to it.toDomain() } }
      .stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, emptyMap())

  override suspend fun refresh() {
    refreshMutex.withLock {
      val manifest = httpClient.get(ASSET_CATALOG_URL).body<AssetManifest>()
      require(manifest.schemaVersion == 1) {
        "Unsupported asset catalog schema ${manifest.schemaVersion}"
      }
      val refreshedAtMs = Clock.System.now().toEpochMilliseconds()
      if (cache.revision() == manifest.revision) {
        cache.upsertSync(
          AssetCatalogSyncEntity(revision = manifest.revision, refreshedAtMs = refreshedAtMs),
        )
        return@withLock
      }
      cache.replaceCatalog(
        assets = manifest.assets.map { entry -> entry.toEntity(manifest.revision, refreshedAtMs) },
        sync = AssetCatalogSyncEntity(revision = manifest.revision, refreshedAtMs = refreshedAtMs),
      )
    }
  }

  fun close() {
    scope.cancel()
  }
}

fun assetKey(symbol: String): String = symbol.trim().uppercase()

fun resolveAssetIconUrl(path: String?): String? {
  val raw = path?.trim()?.takeIf { it.isNotEmpty() } ?: return null
  if (raw.any { it.isWhitespace() || it.isISOControl() } || '\\' in raw || '@' in raw) {
    return null
  }
  if (raw.startsWith("//")) return null

  val schemeDelimiter = raw.indexOf(':')
  val firstPathBoundary =
    listOf(raw.indexOf('/'), raw.indexOf('?'), raw.indexOf('#')).filter { it >= 0 }.minOrNull()
      ?: raw.length
  val hasScheme = schemeDelimiter in 1 until firstPathBoundary

  val resolved =
    if (hasScheme) {
      val parsed = parseUrl(raw) ?: return null
      if (parsed.protocol != URLProtocol.HTTPS || parsed.host.isBlank()) return null
      if (parsed.user != null || parsed.password != null) return null
      if (hasUnsafePath(parsed.encodedPath)) return null
      parsed.toString()
    } else {
      if (hasUnsafePath(raw)) return null
      val candidate = "$ASSET_CATALOG_ORIGIN/${raw.trimStart('/')}"
      val parsed = parseUrl(candidate) ?: return null
      if (
        parsed.protocol != URLProtocol.HTTPS ||
          !parsed.host.equals(ASSET_CATALOG_HOST, ignoreCase = true) ||
          parsed.user != null ||
          parsed.password != null ||
          hasUnsafePath(parsed.encodedPath)
      ) {
        return null
      }
      parsed.toString()
    }
  return resolved
}

private fun hasUnsafePath(value: String): Boolean {
  val lower = value.lowercase()
  if ("%2e" in lower || "%2f" in lower || "%5c" in lower) return true
  val pathOnly = value.substringBefore('?').substringBefore('#')
  return pathOnly.split('/').any { segment -> segment == "." || segment == ".." }
}

private fun sanitizeAssetIcon(rawIcon: String?, rawSha256: String?): Pair<String?, String?> {
  val resolvedUrl = resolveAssetIconUrl(rawIcon) ?: return null to null
  if (rawSha256 == null) return resolvedUrl to null
  val digest = normalizeSha256(rawSha256) ?: return null to null
  return resolvedUrl to digest
}

private fun AssetManifestEntry.toEntity(revision: String, updatedAtMs: Long): AssetMetadataEntity {
  val (resolvedIconUrl, validSha256) = sanitizeAssetIcon(icon, sha256)
  return AssetMetadataEntity(
    symbolKey = assetKey(symbol),
    symbol = symbol,
    name = name,
    kind = kind,
    iconUrl = resolvedIconUrl,
    sha256 = validSha256,
    revision = revision,
    updatedAtMs = updatedAtMs,
  )
}

private fun AssetMetadataEntity.toDomain(): AssetMetadata {
  val (resolvedIconUrl, validSha256) = sanitizeAssetIcon(iconUrl, sha256)
  return AssetMetadata(
    symbol = symbol,
    name = name,
    kind = kind,
    iconUrl = resolvedIconUrl,
    sha256 = validSha256,
  )
}
