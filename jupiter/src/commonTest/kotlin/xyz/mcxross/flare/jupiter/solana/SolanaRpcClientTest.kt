package xyz.mcxross.flare.jupiter.solana

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class SolanaRpcClientTest {
  @Test
  fun getBalanceFailsOverFromRateLimitedPrimaryToBackupNode() = runTest {
    val hitUrls = mutableListOf<String>()
    val engine = MockEngine { request ->
      val url = request.url.toString()
      hitUrls += url
      if (url.startsWith("https://helius.primary")) {
        respond(
          content = """{"error":"rate limited"}""",
          status = HttpStatusCode.TooManyRequests,
          headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
        )
      } else {
        respond(
          content =
            """{"jsonrpc":"2.0","id":1,"result":{"context":{"slot":100},"value":420000000}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
        )
      }
    }
    val client =
      SolanaRpcClient(
        httpClient = HttpClient(engine),
        endpoints = listOf("https://helius.primary/rpc", "https://backup.rpc"),
      )

    val balance = client.getBalance(SolanaAddress.parse(SolanaProgramIds.USDC_MINT))
    assertEquals(420_000_000L, balance)
    assertEquals(listOf("https://helius.primary/rpc", "https://backup.rpc"), hitUrls)

    // Subsequent call should go straight to the healthy backup while primary is cooling down.
    hitUrls.clear()
    client.getBalance(SolanaAddress.parse(SolanaProgramIds.USDC_MINT))
    assertEquals(listOf("https://backup.rpc"), hitUrls)
  }

  @Test
  fun sendTransactionNeverAutoRetriesAcrossEndpoints() = runTest {
    var attempts = 0
    val engine = MockEngine {
      attempts += 1
      respond(
        content = """{"error":"timeout"}""",
        status = HttpStatusCode.GatewayTimeout,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
      )
    }
    val client =
      SolanaRpcClient(
        httpClient = HttpClient(engine),
        endpoints = listOf("https://primary.rpc", "https://backup.rpc"),
      )

    assertFailsWith<SolanaRpcException> { client.sendTransaction("AQID") }
    assertEquals(1, attempts)
  }

  @Test
  fun parsesBlockhashAndTokenAccounts() = runTest {
    val engine = MockEngine { request ->
      val body = (request.body as TextContent).text
      val method = Json.parseToJsonElement(body).jsonObject["method"]!!.jsonPrimitive.content
      val responseJson =
        when (method) {
          "getLatestBlockhash" ->
            """{"jsonrpc":"2.0","id":1,"result":{"context":{"slot":1},"value":{"blockhash":"${SolanaProgramIds.SYSTEM_PROGRAM}","lastValidBlockHeight":999}}}"""
          "getTokenAccountsByOwner" ->
            """{"jsonrpc":"2.0","id":2,"result":{"value":[{"pubkey":"TokenAcct1111111111111111111111111111111111","account":{"owner":"${SolanaProgramIds.SPL_TOKEN}","data":{"parsed":{"info":{"mint":"${SolanaProgramIds.USDC_MINT}","owner":"11111111111111111111111111111111","tokenAmount":{"amount":"125000000","decimals":6,"uiAmountString":"125"}}}}}}]}}"""
          else -> """{"jsonrpc":"2.0","id":3,"result":null}"""
        }
      respond(
        content = responseJson,
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
      )
    }
    val client = SolanaRpcClient(HttpClient(engine), listOf("https://rpc.example"))

    val bh = client.getLatestBlockhash()
    assertEquals(999L, bh.lastValidBlockHeight)

    val tokens =
      client.getTokenAccountsByOwner(SolanaAddress.parse(SolanaProgramIds.SYSTEM_PROGRAM))
    assertEquals(1, tokens.size)
    assertEquals("125000000", tokens.first().amountRaw)
    assertEquals(6, tokens.first().decimals)
    assertTrue(tokens.first().uiAmountString == "125")
  }
}
