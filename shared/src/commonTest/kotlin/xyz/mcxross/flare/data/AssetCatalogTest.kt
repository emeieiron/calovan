package xyz.mcxross.flare.data

import coil3.Extras
import coil3.network.NetworkRequest
import coil3.network.ktor3.asNetworkClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okio.Buffer
import xyz.mcxross.flare.core.sha256Hex
import xyz.mcxross.flare.core.verifySha256
import xyz.mcxross.flare.design.AssetSha256ExtraKey
import xyz.mcxross.flare.design.VerifyingAssetNetworkClient
import xyz.mcxross.flare.design.resolveAssetIdentity
import xyz.mcxross.flare.design.resolveMarketIdentity
import xyz.mcxross.flare.store.AssetCatalogDao
import xyz.mcxross.flare.store.AssetCatalogSyncEntity
import xyz.mcxross.flare.store.AssetMetadataEntity
import xyz.mcxross.flare.testing.AcceptingOrderRules
import xyz.mcxross.flare.venue.model.Market
import xyz.mcxross.flare.venue.model.MarketKind

class AssetCatalogTest {
  @Test
  fun manifestDecodesMixedAssetKindsAndUnknownFields() {
    val manifest = Json {
      ignoreUnknownKeys = true
    }
      .decodeFromString<AssetManifest>(
        """{"schemaVersion":1,"revision":"abc","ignored":true,"assets":[{"symbol":"BTC","name":"Bitcoin","kind":"crypto","icon":"/assets/btc.svg","sha256":"hash"},{"symbol":"AAPL","name":"Apple","kind":"equity","icon":null}]}""",
      )

    assertEquals("abc", manifest.revision)
    assertEquals(listOf("crypto", "equity"), manifest.assets.map(AssetManifestEntry::kind))
    assertNull(manifest.assets[1].icon)
  }

  @Test
  fun assetKeysAreCaseInsensitiveAndPathsResolveOnlyOverHttps() {
    assertEquals("KPEPE", assetKey("kPEPE"))
    assertEquals(
      "https://flare.mcxross.xyz/assets/kpepe.svg",
      resolveAssetIconUrl("/assets/kpepe.svg"),
    )
    assertEquals(
      "https://example.test/icon.svg",
      resolveAssetIconUrl("https://example.test/icon.svg"),
    )
    assertEquals(
      "https://example.test/icon.svg",
      resolveAssetIconUrl("HTTPS://example.test/icon.svg"),
    )

    assertNull(resolveAssetIconUrl("http://example.test/icon.svg"))
    assertNull(resolveAssetIconUrl("//evil.example/icon.svg"))
    assertNull(resolveAssetIconUrl("javascript:alert(1)"))
    assertNull(resolveAssetIconUrl("https://flare.mcxross.xyz@evil.example/icon.svg"))
    assertNull(resolveAssetIconUrl("https://flare.mcxross.xyz/../secret.svg"))
    assertNull(resolveAssetIconUrl("/assets/%2e%2e/secret.svg"))
    assertNull(resolveAssetIconUrl("/assets\\bad.svg"))
    assertNull(resolveAssetIconUrl("https://example.test/bad path.svg"))
  }

  @Test
  fun sha256HelpersMatchStandardVectors() {
    assertEquals(
      "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
      sha256Hex(ByteArray(0)),
    )
    val abc = "abc".encodeToByteArray()
    val abcHash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    assertEquals(abcHash, sha256Hex(abc))
    assertTrue(verifySha256(abc, abcHash.uppercase()))
  }

  @Test
  fun catalogFailsClosedOnMalformedDigestsOrInsecureCachedRows() = runTest {
    val dao = InMemoryAssetCatalogDao()
    val abcHash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    val client =
      HttpClient(
        MockEngine {
          respond(
            content =
              """{"schemaVersion":1,"revision":"r1","assets":[{"symbol":"BTC","name":"Bitcoin","kind":"crypto","icon":"/assets/btc.svg","sha256":"$abcHash"},{"symbol":"BADHASH","name":"Bad Hash","kind":"crypto","icon":"/assets/bad.svg","sha256":"not-hex"},{"symbol":"HTTP","name":"Insecure","kind":"crypto","icon":"http://evil.test/a.svg","sha256":"$abcHash"}]}""",
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, "application/json"),
          )
        },
      ) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
      }
    val repository = DefaultAssetCatalogRepository(client, dao)
    try {
      repository.refresh()
      val btc = dao.entities.value.first { it.symbol == "BTC" }
      assertEquals("https://flare.mcxross.xyz/assets/btc.svg", btc.iconUrl)
      assertEquals(abcHash, btc.sha256)

      val badHash = dao.entities.value.first { it.symbol == "BADHASH" }
      assertNull(badHash.iconUrl)
      assertNull(badHash.sha256)

      val insecure = dao.entities.value.first { it.symbol == "HTTP" }
      assertNull(insecure.iconUrl)
      assertNull(insecure.sha256)

      // Pre-existing insecure DB rows also fail closed when mapped to domain metadata.
      dao.entities.value =
        listOf(
          AssetMetadataEntity(
            "LEGACY",
            "LEGACY",
            "Legacy",
            "crypto",
            "http://evil.test/x.svg",
            null,
            "r0",
            1L,
          ),
        )
      val domain =
        dao.observeAssets().first().single().let { row ->
          // Re-check through repository flow when it emits
          row
        }
      assertEquals("http://evil.test/x.svg", domain.iconUrl)
      val emitted = repository.assets.first { "LEGACY" in it }
      assertNull(emitted.getValue("LEGACY").iconUrl)
    } finally {
      repository.close()
      client.close()
    }
  }

  @Test
  fun verifyingNetworkClientEnforcesHttpsDigestAndMaxSize() = runTest {
    val payload = "<svg/>".encodeToByteArray()
    val validHash = sha256Hex(payload)
    val wrongHash = "0".repeat(64)

    val engine = MockEngine { request ->
      when (request.url.encodedPath) {
        "/ok.svg" -> respond(payload, HttpStatusCode.OK)
        "/redirect" ->
          respond(
            ByteArray(0),
            HttpStatusCode.Found,
            headersOf(HttpHeaders.Location, "http://evil.test/downgraded.svg"),
          )
        "/large.svg" -> respond(ByteArray(128) { 1 }, HttpStatusCode.OK)
        else -> respond(ByteArray(0), HttpStatusCode.NotFound)
      }
    }
    val ktorClient = HttpClient(engine) { followRedirects = false }
    val networkClient = VerifyingAssetNetworkClient(ktorClient.asNetworkClient(), maxBytes = 64)
    try {
      val extrasValid = Extras.Builder().apply { set(AssetSha256ExtraKey, validHash) }.build()
      val loaded =
        networkClient.executeRequest(
          NetworkRequest("https://flare.mcxross.xyz/ok.svg", extras = extrasValid),
        ) { response ->
          val buffer = Buffer()
          response.body!!.writeTo(buffer)
          buffer.readByteArray()
        }
      assertEquals("<svg/>", loaded.decodeToString())

      val extrasMismatch = Extras.Builder().apply { set(AssetSha256ExtraKey, wrongHash) }.build()
      assertFailsWith<IllegalStateException> {
        networkClient.executeRequest(
          NetworkRequest("https://flare.mcxross.xyz/ok.svg", extras = extrasMismatch),
        ) {}
      }

      assertFailsWith<IllegalArgumentException> {
        networkClient.executeRequest(
          NetworkRequest("http://flare.mcxross.xyz/ok.svg", extras = extrasValid),
        ) {}
      }

      assertFailsWith<IllegalStateException> {
        networkClient.executeRequest(
          NetworkRequest("https://flare.mcxross.xyz/large.svg", extras = extrasValid),
        ) {}
      }
    } finally {
      ktorClient.close()
    }
  }

  @Test
  fun identityUsesMetadataWhenAvailableAndProtocolFallbackOtherwise() {
    val known =
      resolveAssetIdentity(
        symbol = "kPEPE",
        fallbackName = "kPEPE-USD",
        metadata =
          AssetMetadata("kPEPE", "1000PEPE", "crypto", "https://flare.mcxross.xyz/a.svg", "abc"),
      )
    val unknown = resolveAssetIdentity("NEW", "NEW-USD", null)

    assertEquals("1000PEPE", known.name)
    assertEquals("kPEPE", known.symbol)
    assertEquals("abc", known.iconSha256)
    assertEquals("NEW-USD", unknown.name)
    assertEquals("NEW", unknown.symbol)
    assertNull(unknown.iconSha256)
  }

  @Test
  fun aPairWithAnUnusualQuoteIsNamedAsThePair() {
    val hype = AssetMetadata("HYPE", "Hyperliquid", "crypto", null, null)
    fun spot(id: String, pair: String, quote: String?) =
      Market(
        id,
        "HYPE",
        pair,
        MarketKind.SPOT,
        "crypto",
        4,
        2,
        1,
        false,
        AcceptingOrderRules,
        quoteAsset = quote,
      )

    assertEquals("Hyperliquid", resolveMarketIdentity(spot("@1", "HYPE/USDC", null), hype).name)
    assertEquals("HYPE/TZERO", resolveMarketIdentity(spot("@2", "HYPE/TZERO", "TZERO"), hype).name)
  }
}

private class InMemoryAssetCatalogDao : AssetCatalogDao {
  val entities = MutableStateFlow<List<AssetMetadataEntity>>(emptyList())
  private var savedRevision: String? = null

  override fun observeAssets(): Flow<List<AssetMetadataEntity>> = entities

  override suspend fun revision(id: Int): String? = savedRevision

  override suspend fun clearAssets() {
    entities.value = emptyList()
  }

  override suspend fun upsertAssets(assets: List<AssetMetadataEntity>) {
    entities.value = assets
  }

  override suspend fun upsertSync(sync: AssetCatalogSyncEntity) {
    savedRevision = sync.revision
  }
}
