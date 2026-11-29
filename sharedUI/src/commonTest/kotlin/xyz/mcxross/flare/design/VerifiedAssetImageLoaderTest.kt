package xyz.mcxross.flare.design

import coil3.Extras
import coil3.network.NetworkRequest
import coil3.network.ktor3.asNetworkClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest
import okio.Buffer
import xyz.mcxross.flare.core.sha256Hex

class VerifiedAssetImageLoaderTest {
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
}
