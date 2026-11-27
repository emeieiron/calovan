package xyz.mcxross.flare.jupiter.api

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.request
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.appendPathSegments
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import xyz.mcxross.flare.jupiter.JupiterConfig

data class JupiterApiError(
  val statusCode: Int,
  override val message: String,
  val retryable: Boolean,
  val endpointPath: String? = null,
) : Exception(message)

/**
 * Shared HTTP client wrapper targeting the Flare Jupiter Worker proxy (`workerBaseUrl`).
 *
 * Mirrors `:decibel`'s `DecibelApi`:
 * - Idempotent GET retries up to 3 times on 429/5xx/transport failure with `Retry-After` backoff.
 * - Non-idempotent POST/DELETE execute once (`maxAttempts = 1`) so order/transaction mutations
 *   cannot be silently duplicated.
 * - Dynamic path segments are validated against blank, `.`, and `..` and encoded via
 *   `appendPathSegments(encodeSlash = true)`.
 */
internal class JupiterApi(
  private val client: HttpClient,
  private val config: JupiterConfig,
  val json: Json,
) {
  suspend inline fun <reified T> get(
    path: String,
    crossinline parameters: HttpRequestBuilder.() -> Unit = {},
  ): T {
    val cleanSegments = path.trim('/').split('/').filter { it.isNotEmpty() }
    validateSegments(cleanSegments)
    return request(
      httpMethod = HttpMethod.Get,
      pathSegments = cleanSegments,
      encodeSlash = true,
      endpointPath = normalizedSegmentsPath(cleanSegments),
      maxAttempts = JUPITER_GET_MAX_ATTEMPTS,
      jsonContentType = false,
      parameters = parameters,
    )
  }

  suspend inline fun <reified T> get(
    segments: List<String>,
    crossinline parameters: HttpRequestBuilder.() -> Unit = {},
  ): T {
    validateSegments(segments)
    return request(
      httpMethod = HttpMethod.Get,
      pathSegments = segments,
      encodeSlash = true,
      endpointPath = normalizedSegmentsPath(segments),
      maxAttempts = JUPITER_GET_MAX_ATTEMPTS,
      jsonContentType = false,
      parameters = parameters,
    )
  }

  suspend inline fun <reified T> post(
    segments: List<String>,
    crossinline parameters: HttpRequestBuilder.() -> Unit = {},
  ): T {
    validateSegments(segments)
    return request(
      httpMethod = HttpMethod.Post,
      pathSegments = segments,
      encodeSlash = true,
      endpointPath = normalizedSegmentsPath(segments),
      maxAttempts = 1,
      jsonContentType = true,
      parameters = parameters,
    )
  }

  suspend inline fun <reified T> delete(
    segments: List<String>,
    crossinline parameters: HttpRequestBuilder.() -> Unit = {},
  ): T {
    validateSegments(segments)
    return request(
      httpMethod = HttpMethod.Delete,
      pathSegments = segments,
      encodeSlash = true,
      endpointPath = normalizedSegmentsPath(segments),
      maxAttempts = 1,
      jsonContentType = true,
      parameters = parameters,
    )
  }

  suspend inline fun <reified T> patch(
    segments: List<String>,
    crossinline parameters: HttpRequestBuilder.() -> Unit = {},
  ): T {
    validateSegments(segments)
    return request(
      httpMethod = HttpMethod.Patch,
      pathSegments = segments,
      encodeSlash = true,
      endpointPath = normalizedSegmentsPath(segments),
      maxAttempts = 1,
      jsonContentType = true,
      parameters = parameters,
    )
  }

  @PublishedApi
  internal suspend inline fun <reified T> request(
    httpMethod: HttpMethod,
    pathSegments: List<String>,
    encodeSlash: Boolean,
    endpointPath: String,
    maxAttempts: Int,
    jsonContentType: Boolean,
    crossinline parameters: HttpRequestBuilder.() -> Unit = {},
  ): T {
    var attempt = 0
    var lastError: JupiterApiError? = null
    while (attempt < maxAttempts) {
      val response =
        try {
          client.request(config.normalizedWorkerBaseUrl) {
            method = httpMethod
            url { appendPathSegments(pathSegments, encodeSlash = encodeSlash) }
            if (jsonContentType) contentType(ContentType.Application.Json)
            parameters()
          }
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (error: Throwable) {
          attempt += 1
          lastError =
            JupiterApiError(
              endpointPath = endpointPath,
              statusCode = 0,
              message = error.message ?: "Jupiter request transport failed",
              retryable = maxAttempts > 1,
            )
          if (attempt >= maxAttempts) throw lastError
          delay(retryDelayMs(attempt))
          continue
        }

      val body = response.bodyAsText()
      if (response.status.value in 200..299) {
        try {
          return json.decodeFromString(body)
        } catch (error: SerializationException) {
          throw JupiterApiError(
            endpointPath = endpointPath,
            statusCode = response.status.value,
            message =
              "Jupiter returned an incompatible response for $endpointPath: ${error.message}",
            retryable = false,
          )
        }
      }

      val retryable = response.status in JUPITER_RETRYABLE_STATUSES
      lastError =
        JupiterApiError(
          endpointPath = endpointPath,
          statusCode = response.status.value,
          message = decodeJupiterMessage(json, body, response.status),
          retryable = retryable,
        )
      attempt += 1
      if (!retryable || attempt >= maxAttempts) throw lastError
      val retryAfterMs =
        response.headers[HttpHeaders.RetryAfter]
          ?.toLongOrNull()
          ?.coerceIn(0L, JUPITER_MAX_RETRY_DELAY_MS / 1_000L)
          ?.times(1_000L)
      delay(retryAfterMs ?: retryDelayMs(attempt))
    }
    throw checkNotNull(lastError)
  }
}

@PublishedApi internal const val JUPITER_GET_MAX_ATTEMPTS = 3
@PublishedApi internal const val JUPITER_MAX_RETRY_DELAY_MS = 10_000L

@PublishedApi
internal val JUPITER_RETRYABLE_STATUSES =
  setOf(
    HttpStatusCode.TooManyRequests,
    HttpStatusCode.InternalServerError,
    HttpStatusCode.BadGateway,
    HttpStatusCode.ServiceUnavailable,
    HttpStatusCode.GatewayTimeout,
  )

@PublishedApi internal fun retryDelayMs(attempt: Int): Long = 250L shl (attempt - 1).coerceIn(0, 5)

@PublishedApi
internal fun validateSegments(segments: List<String>) {
  require(segments.isNotEmpty()) { "Endpoint segments cannot be empty" }
  segments.forEach { segment ->
    require(segment.isNotBlank() && segment != "." && segment != "..") {
      "Invalid URL path segment: '$segment'"
    }
  }
}

@PublishedApi
internal fun normalizedSegmentsPath(segments: List<String>): String =
  "/" + segments.joinToString("/") { it.encodeURLPathPart() }

@PublishedApi
internal fun decodeJupiterMessage(json: Json, body: String, status: HttpStatusCode): String =
  runCatching {
    val envelope = json.parseToJsonElement(body) as? JsonObject
    listOf("message", "error", "detail").firstNotNullOfOrNull { key ->
      (envelope?.get(key) as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        ?.takeIf { it.isNotBlank() }
    }
  }
    .getOrNull() ?: "Jupiter request failed with HTTP ${status.value}"
