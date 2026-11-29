package xyz.mcxross.flare.design

import coil3.Extras
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.network.NetworkClient
import coil3.network.NetworkFetcher
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.NetworkResponseBody
import coil3.network.ktor3.asNetworkClient
import io.ktor.client.HttpClient
import io.ktor.client.statement.HttpResponse
import io.ktor.http.URLProtocol
import io.ktor.http.parseUrl
import okio.Buffer
import okio.Sink
import okio.Timeout
import okio.buffer
import xyz.mcxross.flare.core.verifySha256

internal const val MAX_ASSET_ICON_BYTES = 1024 * 1024

internal val AssetSha256ExtraKey: Extras.Key<String?> = Extras.Key(null)

/**
 * Enforces HTTPS-only requests/responses, a strict 1 MiB body limit, and SHA-256 verification (when
 * provided in [AssetSha256ExtraKey]) before Coil writes to disk cache or decodes an image.
 */
internal class VerifyingAssetNetworkClient(
  private val delegate: NetworkClient,
  private val maxBytes: Int = MAX_ASSET_ICON_BYTES,
) : NetworkClient {
  override suspend fun <T> executeRequest(
    request: NetworkRequest,
    block: suspend (response: NetworkResponse) -> T,
  ): T {
    requireHttpsUrl(request.url, "Only HTTPS asset icon URLs are allowed")
    val expectedSha256 = request.extras[AssetSha256ExtraKey]
    return delegate.executeRequest(request) { response ->
      (response.delegate as? HttpResponse)?.call?.request?.url?.let { finalUrl ->
        check(finalUrl.protocol == URLProtocol.HTTPS && finalUrl.host.isNotBlank()) {
          "Blocked non-HTTPS asset icon redirect"
        }
      }
      if (response.code !in 200..299) {
        return@executeRequest block(response)
      }
      val rawBody =
        response.body
          ?: if (expectedSha256 != null) error("Missing response body for verified asset icon")
          else return@executeRequest block(response)
      val bounded = BoundedBufferSink(maxBytes)
      val bufferedSink = bounded.buffer()
      try {
        rawBody.writeTo(bufferedSink)
        bufferedSink.flush()
      } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
      } catch (error: Throwable) {
        if (bounded.overflowed) {
          throw IllegalStateException("Asset icon exceeds maximum size of $maxBytes bytes", error)
        }
        throw error
      } finally {
        rawBody.close()
      }
      if (bounded.overflowed) {
        throw IllegalStateException("Asset icon exceeds maximum size of $maxBytes bytes")
      }
      val bytes = bounded.buffer.readByteArray()
      if (expectedSha256 != null) {
        check(verifySha256(bytes, expectedSha256)) { "Asset icon SHA-256 verification failed" }
      }
      val verifiedBody = NetworkResponseBody(Buffer().apply { write(bytes) })
      try {
        block(response.copy(body = verifiedBody))
      } finally {
        verifiedBody.close()
      }
    }
  }
}

private class BoundedBufferSink(private val maxBytes: Int) : Sink {
  val buffer = Buffer()
  var overflowed = false
    private set

  override fun write(source: Buffer, byteCount: Long) {
    if (byteCount < 0 || buffer.size + byteCount > maxBytes) {
      overflowed = true
      throw IllegalStateException("Asset icon exceeds maximum size of $maxBytes bytes")
    }
    buffer.write(source, byteCount)
  }

  override fun flush() {}

  override fun timeout(): Timeout = Timeout.NONE

  override fun close() {}
}

private fun requireHttpsUrl(rawUrl: String, message: String) {
  val parsed = parseUrl(rawUrl) ?: throw IllegalArgumentException(message)
  require(
    parsed.protocol == URLProtocol.HTTPS &&
      parsed.host.isNotBlank() &&
      parsed.user == null &&
      parsed.password == null,
  ) {
    message
  }
}

@OptIn(coil3.annotation.ExperimentalCoilApi::class)
fun createVerifiedImageLoader(context: PlatformContext, httpClient: HttpClient): ImageLoader {
  val noRedirectClient = httpClient.config { followRedirects = false }
  return ImageLoader.Builder(context)
    .components {
      add(
        NetworkFetcher.Factory(
          networkClient = { VerifyingAssetNetworkClient(noRedirectClient.asNetworkClient()) },
        ),
      )
    }
    .build()
}

fun xyz.mcxross.flare.di.FlareAppHost.newImageLoader(context: PlatformContext): ImageLoader =
  createVerifiedImageLoader(context, root.httpClient)
