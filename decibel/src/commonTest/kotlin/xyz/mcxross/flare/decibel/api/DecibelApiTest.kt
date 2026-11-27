package xyz.mcxross.flare.decibel.api

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import xyz.mcxross.flare.decibel.DecibelConfig

class DecibelApiTest {
  @Test
  fun buildsWorkerPathAndAuthenticationHeaders() = runTest {
    var requestPath = ""
    var authorization = ""
    var origin = ""
    val client =
      HttpClient(
        MockEngine { request ->
          requestPath = request.url.encodedPath
          authorization = request.headers[HttpHeaders.Authorization].orEmpty()
          origin = request.headers[HttpHeaders.Origin].orEmpty()
          respondJson("""{"value":"ok"}""")
        },
      )
    val api =
      DecibelApi(
        client,
        DecibelConfig(
          restBaseUrl = "https://worker.example/decibel",
          origin = "flare://mobile",
          accessToken = { "session-token" },
        ),
        xyz.mcxross.flare.decibel.DecibelClient.DefaultJson,
      )

    assertEquals("ok", api.get<TestResponse>("markets").value)
    assertEquals("/decibel/api/v1/markets", requestPath)
    assertEquals("Bearer session-token", authorization)
    assertEquals("flare://mobile", origin)
  }

  @Test
  fun retriesEligibleServerFailure() = runTest {
    var attempts = 0
    val client =
      HttpClient(
        MockEngine {
          attempts += 1
          if (attempts == 1) {
            respondJson(
              """{"status":"failed","message":"temporarily unavailable"}""",
              HttpStatusCode.ServiceUnavailable,
            )
          } else {
            respondJson("""{"value":"recovered"}""")
          }
        },
      )
    val api = api(client)

    assertEquals("recovered", api.get<TestResponse>("prices").value)
    assertEquals(2, attempts)
  }

  @Test
  fun doesNotRetryClientContractFailure() = runTest {
    var attempts = 0
    val client =
      HttpClient(
        MockEngine {
          attempts += 1
          respondJson(
            """{"status":"failed","message":"invalid market"}""",
            HttpStatusCode.BadRequest,
          )
        },
      )
    val api = api(client)

    val failure = assertFailsWith<DecibelApiError> { api.get<TestResponse>("orderbook") }
    assertEquals(400, failure.statusCode)
    assertEquals("invalid market", failure.message)
    assertTrue(!failure.retryable)
    assertEquals(1, attempts)
  }

  @Test
  fun supportsWorkerAndLegacyErrorEnvelopesWithoutExposingUnknownBodies() = runTest {
    val cases =
      listOf(
        """{"message":"legacy","error":"worker"}""" to "legacy",
        """{"error":"Subaccount scope mismatch"}""" to "Subaccount scope mismatch",
        """{"message":" ","error":"worker"}""" to "worker",
        """{"message":403,"error":"worker"}""" to "worker",
        """{"error":{"secret":"never expose"}}""" to "Decibel request failed with HTTP 403",
        """{"message":null,"error":false}""" to "Decibel request failed with HTTP 403",
        "<html>sensitive upstream response</html>" to "Decibel request failed with HTTP 403",
      )
    for ((body, expected) in cases) {
      val client = HttpClient(MockEngine { respondJson(body, HttpStatusCode.Forbidden) })
      try {
        val failure =
          assertFailsWith<DecibelApiError> {
            api(client).get<TestResponse>("delegations") {
              url.parameters.append("subaccount", "private")
            }
          }
        assertEquals(expected, failure.message)
        assertEquals(403, failure.statusCode)
        assertEquals("/api/v1/delegations", failure.endpointPath)
        assertTrue(!failure.retryable)
      } finally {
        client.close()
      }
    }
  }

  @Test
  fun postErrorsRetainStatusAndAnEndpointWithoutQueryOrFragment() = runTest {
    val client =
      HttpClient(MockEngine { respondJson("""{"error":"denied"}""", HttpStatusCode.Forbidden) })
    try {
      val failure =
        assertFailsWith<DecibelApiError> {
          api(client).post<TestResponse>("/referrals/redeem?private=value#private")
        }
      assertEquals("denied", failure.message)
      assertEquals(403, failure.statusCode)
      assertEquals("/api/v1/referrals/redeem", failure.endpointPath)
    } finally {
      client.close()
    }
  }

  @Test
  fun postNeverRetriesOnRetryableServerStatusOrTransportFailure() = runTest {
    var statusAttempts = 0
    val statusClient =
      HttpClient(
        MockEngine {
          statusAttempts += 1
          respondJson(
            """{"message":"temporarily unavailable"}""",
            HttpStatusCode.ServiceUnavailable,
          )
        },
      )
    try {
      val failure =
        assertFailsWith<DecibelApiError> {
          api(statusClient).post<TestResponse>("referrals/redeem")
        }
      assertEquals(503, failure.statusCode)
      assertEquals(1, statusAttempts)
    } finally {
      statusClient.close()
    }

    var transportAttempts = 0
    val transportClient =
      HttpClient(
        MockEngine {
          transportAttempts += 1
          error("connection reset")
        },
      )
    try {
      val failure =
        assertFailsWith<DecibelApiError> {
          api(transportClient).post<TestResponse>("referrals/redeem")
        }
      assertEquals(0, failure.statusCode)
      assertTrue(!failure.retryable)
      assertEquals(1, transportAttempts)
    } finally {
      transportClient.close()
    }
  }

  @Test
  fun segmentGetEncodesReservedCharactersAndPreservesMultiSegmentPaths() = runTest {
    val paths = mutableListOf<String>()
    val queries = mutableListOf<String>()
    val client =
      HttpClient(
        MockEngine { request ->
          paths += request.url.encodedPath
          queries += request.url.encodedQuery
          respondJson("""{"value":"ok"}""")
        },
      )
    try {
      val api = api(client)
      api.get<TestResponse>(listOf("referrals", "code", "a/b?c=1#d%20"))
      api.get<TestResponse>("points/tier")
      assertEquals("/decibel/api/v1/referrals/code/a%2Fb%3Fc=1%23d%2520", paths[0])
      assertEquals("", queries[0])
      assertEquals("/decibel/api/v1/points/tier", paths[1])
    } finally {
      client.close()
    }
  }

  private fun api(client: HttpClient) =
    DecibelApi(
      client,
      DecibelConfig(restBaseUrl = "https://worker.example/decibel"),
      xyz.mcxross.flare.decibel.DecibelClient.DefaultJson,
    )
}

@Serializable private data class TestResponse(val value: String)

private fun io.ktor.client.engine.mock.MockRequestHandleScope.respondJson(
  body: String,
  status: HttpStatusCode = HttpStatusCode.OK,
) =
  respond(
    content = body,
    status = status,
    headers = headersOf(HttpHeaders.ContentType, "application/json"),
  )
