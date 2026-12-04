package xyz.mcxross.flare.solana

import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

data class SolanaRpcException(
  val code: Int,
  override val message: String,
  val retryable: Boolean,
  val userMessage: String = message,
  val endpointIndex: Int? = null,
) : Exception(userMessage)

@Serializable
data class SolanaBlockhash(
  val blockhash: String,
  val lastValidBlockHeight: Long,
)

@Serializable
data class SplTokenAccount(
  val pubkey: String,
  val mint: String,
  val owner: String,
  val amountRaw: String,
  val decimals: Int,
  val uiAmountString: String,
  val programId: String,
)

@Serializable
data class SolanaAccountInfo(
  val lamports: Long,
  val owner: String,
  val dataBase64: String,
  val executable: Boolean = false,
)

@Serializable
data class SimulatedAccountState(
  val pubkey: String,
  val lamports: Long,
  val owner: String,
  val dataBase64: String? = null,
)

@Serializable
data class SimulationResult(
  val err: JsonElement? = null,
  val logs: List<String> = emptyList(),
  val unitsConsumed: Long? = null,
  val accounts: List<SimulatedAccountState> = emptyList(),
) {
  val succeeded: Boolean
    get() = err == null || err is JsonNull
}

@Serializable
data class SignatureStatus(
  val slot: Long,
  val confirmations: Long? = null,
  val confirmationStatus: String? = null,
  val err: JsonElement? = null,
) {
  val isFinalizedOrConfirmed: Boolean
    get() = confirmationStatus == "confirmed" || confirmationStatus == "finalized"
}

sealed interface ConfirmationOutcome {
  data class Confirmed(val signature: String, val slot: Long, val status: String) :
    ConfirmationOutcome

  data class Failed(val signature: String, val reason: String) : ConfirmationOutcome

  data class TimedOut(val signature: String) : ConfirmationOutcome
}

/**
 * Solana JSON-RPC 2.0 client with primary endpoint preference and per-endpoint cooldown failover:
 * - Idempotent read calls rotate across healthy [endpoints] with per-endpoint cooldown on HTTP
 *   429/5xx or transport errors.
 * - `sendTransaction` executes as a single non-retried dispatch on the top healthy endpoint so a
 *   slow node timeout never double-broadcasts a signed transaction.
 */
class SolanaRpcClient(
  private val httpClient: HttpClient,
  endpoints: List<String>,
  private val json: Json = DefaultSolanaJson,
  private val cooldownDuration: Duration = 30.seconds,
) {
  private val endpoints: List<String> =
    endpoints
      .map { it.trimEnd('/') }
      .also {
        require(it.isNotEmpty()) { "SolanaRpcClient requires at least one RPC endpoint" }
      }

  private val cooldownMutex = Mutex()
  private val cooldownUntil = mutableMapOf<Int, ComparableTimeMark>()
  private var requestCounter: Long = 1L

  suspend fun getBalance(address: SolanaAddress, commitment: String = "confirmed"): Long {
    val result =
      callRead(
        method = "getBalance",
        params =
          buildJsonArray {
            add(JsonPrimitive(address.base58))
            add(buildJsonObject { put("commitment", commitment) })
          },
      )
    return result.jsonObject["value"]?.jsonPrimitive?.longOrNull
      ?: throw SolanaRpcException(-1, "Malformed getBalance response", retryable = false)
  }

  suspend fun getAccountInfo(
    address: SolanaAddress,
    commitment: String = "confirmed",
  ): SolanaAccountInfo? {
    val result =
      callRead(
        method = "getAccountInfo",
        params =
          buildJsonArray {
            add(JsonPrimitive(address.base58))
            add(
              buildJsonObject {
                put("encoding", "base64")
                put("commitment", commitment)
              },
            )
          },
      )
    val value = result.jsonObject["value"] ?: return null
    if (value is JsonNull) return null
    val obj = value.jsonObject
    val lamports = obj["lamports"]?.jsonPrimitive?.longOrNull ?: 0L
    val owner = obj["owner"]?.jsonPrimitive?.contentOrNull ?: ""
    val dataBase64 =
      obj["data"]?.let { d ->
        when (d) {
          is JsonArray -> d.firstOrNull()?.jsonPrimitive?.contentOrNull
          is JsonPrimitive -> d.contentOrNull
          else -> null
        }
      } ?: ""
    val executable =
      obj["executable"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
    return SolanaAccountInfo(
      lamports = lamports,
      owner = owner,
      dataBase64 = dataBase64,
      executable = executable,
    )
  }

  suspend fun getLatestBlockhash(commitment: String = "confirmed"): SolanaBlockhash {
    val result =
      callRead(
        method = "getLatestBlockhash",
        params = buildJsonArray { add(buildJsonObject { put("commitment", commitment) }) },
      )
    val value =
      result.jsonObject["value"]?.jsonObject
        ?: throw SolanaRpcException(-1, "Malformed getLatestBlockhash response", retryable = false)
    val blockhash =
      value["blockhash"]?.jsonPrimitive?.contentOrNull
        ?: throw SolanaRpcException(-1, "Missing blockhash in RPC response", retryable = false)
    val lastValidBlockHeight =
      value["lastValidBlockHeight"]?.jsonPrimitive?.longOrNull
        ?: throw SolanaRpcException(
          -1,
          "Missing lastValidBlockHeight in RPC response",
          retryable = false,
        )
    return SolanaBlockhash(blockhash = blockhash, lastValidBlockHeight = lastValidBlockHeight)
  }

  suspend fun getFeeForMessage(
    messageBase64: String,
    commitment: String = "confirmed",
  ): Long? {
    val result =
      callRead(
        method = "getFeeForMessage",
        params =
          buildJsonArray {
            add(JsonPrimitive(messageBase64))
            add(buildJsonObject { put("commitment", commitment) })
          },
      )
    val value = result.jsonObject["value"]
    return if (value == null || value is JsonNull) null else value.jsonPrimitive.longOrNull
  }

  suspend fun getTokenAccountsByOwner(
    owner: SolanaAddress,
    programId: String = TOKEN_PROGRAM_ID,
    commitment: String = "confirmed",
  ): List<SplTokenAccount> {
    val result =
      callRead(
        method = "getTokenAccountsByOwner",
        params =
          buildJsonArray {
            add(JsonPrimitive(owner.base58))
            add(buildJsonObject { put("programId", programId) })
            add(
              buildJsonObject {
                put("encoding", "jsonParsed")
                put("commitment", commitment)
              },
            )
          },
      )
    val entries = result.jsonObject["value"]?.jsonArray ?: return emptyList()
    return entries.mapNotNull { entry ->
      val obj = entry.jsonObject
      val pubkey = obj["pubkey"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
      val accountObj = obj["account"]?.jsonObject ?: return@mapNotNull null
      val dataObj = accountObj["data"]?.jsonObject ?: return@mapNotNull null
      val info = dataObj["parsed"]?.jsonObject?.get("info")?.jsonObject ?: return@mapNotNull null
      val mint = info["mint"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
      val tokenOwner = info["owner"]?.jsonPrimitive?.contentOrNull ?: owner.base58
      val tokenAmount = info["tokenAmount"]?.jsonObject ?: return@mapNotNull null
      val amountRaw = tokenAmount["amount"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
      val decimals = tokenAmount["decimals"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
      val uiAmountString = tokenAmount["uiAmountString"]?.jsonPrimitive?.contentOrNull ?: "0"
      val accountProgram = accountObj["owner"]?.jsonPrimitive?.contentOrNull ?: programId
      SplTokenAccount(
        pubkey = pubkey,
        mint = mint,
        owner = tokenOwner,
        amountRaw = amountRaw,
        decimals = decimals,
        uiAmountString = uiAmountString,
        programId = accountProgram,
      )
    }
  }

  suspend fun getAllSplTokenAccounts(
    owner: SolanaAddress,
    commitment: String = "confirmed",
  ): List<SplTokenAccount> {
    val spl = getTokenAccountsByOwner(owner, TOKEN_PROGRAM_ID, commitment)
    val token2022 = getTokenAccountsByOwner(owner, TOKEN_2022_PROGRAM_ID, commitment)
    return spl + token2022
  }

  suspend fun simulateTransaction(
    txBase64: String,
    sigVerify: Boolean = false,
    replaceRecentBlockhash: Boolean = true,
    commitment: String = "processed",
    accountsToInspect: List<String> = emptyList(),
  ): SimulationResult {
    val configObj = buildJsonObject {
      put("encoding", "base64")
      put("sigVerify", sigVerify)
      put("replaceRecentBlockhash", replaceRecentBlockhash)
      put("commitment", commitment)
      if (accountsToInspect.isNotEmpty()) {
        put(
          "accounts",
          buildJsonObject {
            put("encoding", "base64")
            put(
              "addresses",
              buildJsonArray { accountsToInspect.forEach { add(JsonPrimitive(it)) } },
            )
          },
        )
      }
    }
    val result =
      callRead(
        method = "simulateTransaction",
        params =
          buildJsonArray {
            add(JsonPrimitive(txBase64))
            add(configObj)
          },
      )
    val value =
      result.jsonObject["value"]?.jsonObject
        ?: throw SolanaRpcException(-1, "Malformed simulateTransaction response", retryable = false)
    val err = value["err"]?.takeUnless { it is JsonNull }
    val logs =
      value["logs"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
    val unitsConsumed = value["unitsConsumed"]?.jsonPrimitive?.longOrNull
    val accounts =
      value["accounts"]?.jsonArray?.mapIndexedNotNull { idx, elem ->
        if (elem is JsonNull) return@mapIndexedNotNull null
        val obj = elem.jsonObject
        val addr = accountsToInspect.getOrNull(idx) ?: return@mapIndexedNotNull null
        val lamports = obj["lamports"]?.jsonPrimitive?.longOrNull ?: 0L
        val owner = obj["owner"]?.jsonPrimitive?.contentOrNull ?: ""
        val dataBase64 =
          obj["data"]?.let { d ->
            when (d) {
              is JsonArray -> d.firstOrNull()?.jsonPrimitive?.contentOrNull
              is JsonPrimitive -> d.contentOrNull
              else -> null
            }
          }
        SimulatedAccountState(
          pubkey = addr,
          lamports = lamports,
          owner = owner,
          dataBase64 = dataBase64,
        )
      } ?: emptyList()
    return SimulationResult(
      err = err,
      logs = logs,
      unitsConsumed = unitsConsumed,
      accounts = accounts,
    )
  }

  /**
   * Dispatches a signed transaction once against the highest-priority healthy RPC node. Never
   * auto-retries across endpoints so ambiguous network timeouts cannot cause duplicate submission.
   */
  suspend fun sendTransaction(
    txBase64: String,
    skipPreflight: Boolean = false,
    preflightCommitment: String = "confirmed",
    maxRetries: Int = 0,
  ): String {
    val ordered = orderedEndpointIndices()
    val endpointIndex = ordered.first()
    val configObj = buildJsonObject {
      put("encoding", "base64")
      put("skipPreflight", skipPreflight)
      put("preflightCommitment", preflightCommitment)
      put("maxRetries", maxRetries)
    }
    val result =
      executeOnce(
        endpointIndex = endpointIndex,
        method = "sendTransaction",
        params =
          buildJsonArray {
            add(JsonPrimitive(txBase64))
            add(configObj)
          },
      )
    return result.jsonPrimitive.contentOrNull
      ?: throw SolanaRpcException(
        -1,
        "Missing transaction signature in sendTransaction response",
        retryable = false,
      )
  }

  suspend fun getSignatureStatuses(
    signatures: List<String>,
    searchTransactionHistory: Boolean = false,
  ): List<SignatureStatus?> {
    if (signatures.isEmpty()) return emptyList()
    val result =
      callRead(
        method = "getSignatureStatuses",
        params =
          buildJsonArray {
            add(buildJsonArray { signatures.forEach { add(JsonPrimitive(it)) } })
            add(buildJsonObject { put("searchTransactionHistory", searchTransactionHistory) })
          },
      )
    val valueArray = result.jsonObject["value"]?.jsonArray ?: return emptyList()
    return valueArray.map { elem ->
      if (elem is JsonNull) null else json.decodeFromJsonElement<SignatureStatus>(elem)
    }
  }

  suspend fun awaitConfirmation(
    signature: String,
    timeoutMs: Long = 30_000L,
    pollIntervalMs: Long = 1_000L,
  ): ConfirmationOutcome {
    val deadline = TimeSource.Monotonic.markNow() + timeoutMs.milliseconds
    while (!deadline.hasPassedNow()) {
      val status = runCatching { getSignatureStatuses(listOf(signature)).firstOrNull() }.getOrNull()
      if (status != null) {
        if (status.err != null && status.err !is JsonNull) {
          return ConfirmationOutcome.Failed(
            signature = signature,
            reason = translateTransactionError(status.err),
          )
        }
        if (status.isFinalizedOrConfirmed) {
          return ConfirmationOutcome.Confirmed(
            signature = signature,
            slot = status.slot,
            status = status.confirmationStatus ?: "confirmed",
          )
        }
      }
      delay(pollIntervalMs)
    }
    return ConfirmationOutcome.TimedOut(signature)
  }

  private suspend fun callRead(method: String, params: JsonArray): JsonElement {
    val ordered = orderedEndpointIndices()
    var lastError: SolanaRpcException? = null
    for (index in ordered) {
      try {
        return executeOnce(endpointIndex = index, method = method, params = params)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (rpcError: SolanaRpcException) {
        lastError = rpcError
        if (!rpcError.retryable) throw rpcError
        markCooldown(index)
      }
    }
    throw lastError
      ?: SolanaRpcException(-1, "All Solana RPC endpoints failed for $method", retryable = true)
  }

  private suspend fun executeOnce(
    endpointIndex: Int,
    method: String,
    params: JsonArray,
  ): JsonElement {
    val url = endpoints[endpointIndex]
    val requestId = cooldownMutex.withLock { requestCounter++ }
    val payload = buildJsonObject {
      put("jsonrpc", "2.0")
      put("id", requestId)
      put("method", method)
      put("params", params)
    }

    val response =
      try {
        httpClient.post(url) {
          contentType(ContentType.Application.Json)
          setBody(json.encodeToString(JsonObject.serializer(), payload))
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (t: Throwable) {
        throw SolanaRpcException(
          code = 0,
          message = t.message ?: "Solana RPC transport failed ($method)",
          retryable = true,
          userMessage = "Solana network unreachable. Check your connection and retry.",
          endpointIndex = endpointIndex,
        )
      }

    val bodyText = response.bodyAsText()
    val status = response.status.value
    if (status == 429 || status >= 500) {
      throw SolanaRpcException(
        code = status,
        message = "Solana RPC HTTP $status on $method",
        retryable = true,
        userMessage =
          if (status == 429) "Solana RPC rate limited. Retrying backup node…"
          else "Solana RPC temporarily unavailable (HTTP $status).",
        endpointIndex = endpointIndex,
      )
    }
    if (status !in 200..299) {
      throw SolanaRpcException(
        code = status,
        message = "Solana RPC HTTP $status on $method",
        retryable = false,
        userMessage = "Solana RPC rejected request (HTTP $status).",
        endpointIndex = endpointIndex,
      )
    }

    val root = runCatching {
      json.parseToJsonElement(bodyText).jsonObject
    }
      .getOrElse {
        throw SolanaRpcException(
          code = -32700,
          message = "Invalid JSON from Solana RPC on $method",
          retryable = false,
          userMessage = "Solana RPC returned an invalid response.",
          endpointIndex = endpointIndex,
        )
      }

    val rpcError = root["error"]?.takeUnless { it is JsonNull }?.jsonObject
    if (rpcError != null) {
      val code = rpcError["code"]?.jsonPrimitive?.intOrNull ?: -32000
      val rawMessage = rpcError["message"]?.jsonPrimitive?.contentOrNull ?: "Solana RPC error $code"
      val retryable = code == -32005 || code == 429 || code <= -32097
      throw SolanaRpcException(
        code = code,
        message = rawMessage,
        retryable = retryable,
        userMessage = translateRpcErrorMessage(code, rawMessage, rpcError["data"]),
        endpointIndex = endpointIndex,
      )
    }

    return root["result"]
      ?: throw SolanaRpcException(
        code = -32603,
        message = "Missing result in Solana RPC response for $method",
        retryable = false,
        endpointIndex = endpointIndex,
      )
  }

  private suspend fun orderedEndpointIndices(): List<Int> = cooldownMutex.withLock {
    val active = mutableListOf<Int>()
    val cooling = mutableListOf<Pair<Int, ComparableTimeMark>>()
    for (i in endpoints.indices) {
      val mark = cooldownUntil[i]
      if (mark == null || mark.hasPassedNow()) {
        cooldownUntil.remove(i)
        active += i
      } else {
        cooling += i to mark
      }
    }
    cooling.sortBy { it.second }
    active + cooling.map { it.first }
  }

  private suspend fun markCooldown(endpointIndex: Int) {
    cooldownMutex.withLock {
      cooldownUntil[endpointIndex] = TimeSource.Monotonic.markNow() + cooldownDuration
    }
  }

  companion object {
    const val TOKEN_PROGRAM_ID: String = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
    const val TOKEN_2022_PROGRAM_ID: String = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"

    val DefaultSolanaJson: Json = Json {
      ignoreUnknownKeys = true
      isLenient = true
    }

    internal fun translateRpcErrorMessage(
      code: Int,
      rawMessage: String,
      data: JsonElement?,
    ): String {
      val lower = rawMessage.lowercase()
      return when {
        "blockhash not found" in lower -> "Transaction expired before confirmation. Please retry."
        "insufficient funds for fee" in lower ||
          "attempt to debit an account but found no record of a prior credit" in lower ->
          "Not enough SOL to cover Solana network fees."
        "insufficient funds" in lower || "0x1" in lower ->
          "Insufficient token or SOL balance for this order."
        "0x1771" in lower || "slippage" in lower -> "Price moved beyond your slippage tolerance."
        code == -32002 && data != null -> translateTransactionError(data)
        else -> rawMessage
      }
    }

    internal fun translateTransactionError(errElement: JsonElement): String {
      val text = errElement.toString()
      val lower = text.lowercase()
      return when {
        "insufficientfundsforfee" in lower -> "Not enough SOL to cover Solana network fees."
        "insufficientfunds" in lower -> "Insufficient token or SOL balance for this transaction."
        "custom\":6001" in lower || "0x1771" in lower ->
          "Price moved beyond your slippage tolerance."
        "custom\":1" in lower -> "Insufficient balance in token account."
        "blockhashnotfound" in lower -> "Transaction blockhash expired. Please retry."
        else -> "Transaction failed on-chain ($text)."
      }
    }
  }
}
