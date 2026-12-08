package com.calovan.app.venue.decibel

import com.calovan.app.core.CalovanRuntimeConfig
import com.calovan.app.data.SessionRole
import com.calovan.app.data.SessionStatus
import com.calovan.app.security.VaultPrompt
import com.calovan.app.store.AppPreferences
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import xyz.mcxross.kaptos.account.Account
import xyz.mcxross.kaptos.core.crypto.AnyPublicKey
import xyz.mcxross.kaptos.core.crypto.AnySignature
import xyz.mcxross.kaptos.model.HexInput

/**
 * Worker bearer tokens deliberately remain memory-only. Authentication challenges are signed with
 * Kaptos account primitives after the platform vault performs user-presence authorization.
 */
class WorkerSessionRepository(
  private val client: HttpClient,
  private val runtime: CalovanRuntimeConfig,
  private val decibelConfig: DecibelRuntimeConfig,
  private val preferences: AppPreferences,
  private val wallets: AptosSigningWallet,
) : AptosSessionRepository {
  private val mutex = Mutex()
  private var session: WorkerSession? = null
  private var authenticatedGeneration: Long? = null
  private var authenticatedProfileId: String? = null
  private val authenticatedSessions =
    MutableStateFlow<Map<SessionStatus, WorkerSession>>(emptyMap())
  private val mutableStatus = MutableStateFlow<SessionStatus?>(null)
  override val status: StateFlow<SessionStatus?> = mutableStatus.asStateFlow()

  override fun <T> bind(status: SessionStatus, operation: Flow<T>): Flow<T> {
    val current = session
    val bound =
      authenticatedSessions.value[status]
        ?: current?.takeIf {
          it.role.toSessionRole() == SessionRole.ANONYMOUS &&
            it.expiresAt > Clock.System.now().toEpochMilliseconds() &&
            it.toStatus() == status
        }
        ?: error("Session renewal is required")
    return operation.flowOn(SessionBearer(bound.token, bound.expiresAt))
  }

  override suspend fun accessToken(): String {
    currentCoroutineContext()[SessionBearer]?.let {
      check(it.expiresAt > Clock.System.now().toEpochMilliseconds()) {
        "Session expired; try again"
      }
      return it.token
    }
    return mutex.withLock {
      val now = Clock.System.now().toEpochMilliseconds()
      session
        ?.takeIf {
          if (it.role.toSessionRole() == SessionRole.ANONYMOUS) {
            it.expiresAt - SESSION_RENEWAL_MARGIN_MS > now
          } else {
            it.expiresAt > now
          }
        }
        ?.token
        ?.let {
          return it
        }
      val previous = session
      if (previous != null && previous.role.toSessionRole() != SessionRole.ANONYMOUS) {
        val saved = preferences.values.first()
        val profile = wallets.profile.first()
        val address =
          if (previous.role.toSessionRole() == SessionRole.API) profile.apiWalletAddress
          else profile.ownerAddress
        if (address != null && previous.walletAddress?.sameAptosAddress(address) == true) {
          try {
            wallets.requireAuthorization(wallets.authorizationGeneration)
            val prompt = VaultPrompt("Open Calovan", "Confirm your identity")
            if (
              previous.role.toSessionRole() == SessionRole.API && saved.selectedSubaccount != null
            ) {
              wallets.withApiAccount(prompt) {
                authenticate(it, saved.selectedSubaccount, SessionRole.API)
              }
            } else {
              wallets.withOwnerAccount(prompt) {
                authenticate(it, previous.subaccount, SessionRole.OWNER)
              }
            }
            return@withLock session!!.token
          } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            /* A locked visit may continue using anonymous market data. */
          }
        }
      }
      createAnonymousSession(now).token
    }
  }

  override suspend fun authenticateOwner(subaccount: String?, prompt: VaultPrompt): SessionStatus =
    mutex.withLock {
      wallets.withOwnerAccount(prompt) { account ->
        authenticate(account, subaccount, SessionRole.OWNER)
      }
    }

  override suspend fun ensureOwner(subaccount: String?, prompt: VaultPrompt): SessionStatus =
    mutex.withLock {
      val generation = wallets.authorizationGeneration
      wallets.requireAuthorization(generation)
      val selected = preferences.values.first()
      val owner =
        wallets.profile.first().ownerAddress ?: error("Use a device that holds the owner key")
      val cached =
        if (
          prompt.requireFreshAuthorization ||
            authenticatedGeneration != generation ||
            authenticatedProfileId != selected.activeProfileId
        )
          null
        else useCached(SessionRole.OWNER, owner, subaccount)
      val result =
        cached
          ?: wallets.withOwnerAccount(prompt) { account ->
            authenticate(account, subaccount, SessionRole.OWNER)
          }
      wallets.requireAuthorization(generation)
      check(result.walletAddress?.sameAptosAddress(owner) == true) { "The selected wallet changed" }
      check(preferences.values.first().activeProfileId == selected.activeProfileId) {
        "The selected wallet changed"
      }
      result
    }

  override suspend fun authenticateApi(subaccount: String, prompt: VaultPrompt): SessionStatus =
    mutex.withLock {
      signInTradingKey(subaccount, prompt)
    }

  private suspend fun signInTradingKey(subaccount: String, prompt: VaultPrompt): SessionStatus {
    require(subaccount.isNotBlank()) { "A trading session must be bound to a trading account" }
    return wallets.withApiAccount(prompt) { account ->
      authenticate(account, subaccount, SessionRole.API)
    }
  }

  override suspend fun verifyApiCredential(
    account: Account,
    subaccount: String,
  ): SessionStatus = mutex.withLock { authenticate(account, subaccount, SessionRole.API) }

  // Checked and signed under one lock, so a caller arriving while the trading key signs in reuses
  // that session instead of signing in again.
  override suspend fun ensureTrading(subaccount: String, prompt: VaultPrompt): SessionStatus =
    mutex.withLock {
      val address = wallets.profile.first().apiWalletAddress ?: error("Complete trading setup")
      useCached(SessionRole.API, address, subaccount) ?: signInTradingKey(subaccount, prompt)
    }

  /**
   * Switches back to a session this visit already holds, so moving between the owner and the
   * trading key doesn't sign in again.
   */
  private fun useCached(role: SessionRole, address: String, subaccount: String?): SessionStatus? {
    val (status, value) =
      authenticatedSessions.value.entries.lastOrNull { (status, _) ->
        status.role == role &&
          status.walletAddress?.sameAptosAddress(address) == true &&
          (if (subaccount == null) status.subaccount == null
          else status.subaccount?.sameAptosAddress(subaccount) == true) &&
          status.expiresAt > Clock.System.now().toEpochMilliseconds() + SESSION_RENEWAL_MARGIN_MS
      } ?: return null
    session = value
    mutableStatus.value = status
    return status
  }

  internal suspend fun useAnonymous(): SessionStatus = mutex.withLock {
    createAnonymousSession(Clock.System.now().toEpochMilliseconds()).toStatus()
  }

  override suspend fun invalidate() {
    mutex.withLock {
      try {
        session?.let { active ->
          client.post("${decibelConfig.workerBaseUrl.trimEnd('/')}/v1/session/revoke") {
            bearerAuth(active.token)
            header(io.ktor.http.HttpHeaders.Origin, runtime.appOrigin)
          }
        }
      } finally {
        session = null
        authenticatedSessions.value = emptyMap()
        authenticatedGeneration = null
        authenticatedProfileId = null
        mutableStatus.value = null
      }
    }
  }

  private suspend fun authenticate(
    account: Account,
    subaccount: String?,
    expectedRole: SessionRole,
  ): SessionStatus {
    val generation = wallets.authorizationGeneration
    val profileId = preferences.values.first().activeProfileId
    val address = account.accountAddress.toString()
    val challenge =
      client
        .post("${decibelConfig.workerBaseUrl.trimEnd('/')}/v1/auth/challenge") {
          contentType(ContentType.Application.Json)
          setBody(
            ChallengeRequest(
              network = runtime.network.name.lowercase(),
              origin = runtime.appOrigin,
              walletAddress = address,
              subaccount = subaccount,
            ),
          )
        }
        .body<ChallengeResponse>()
    val now = Clock.System.now().toEpochMilliseconds()
    validateAuthChallenge(
      raw = challenge.challenge,
      expectedExpiresAt = challenge.expiresAt,
      expectedNetwork = runtime.network.name.lowercase(),
      expectedOrigin = runtime.appOrigin,
      expectedWalletAddress = address,
      expectedSubaccount = subaccount,
      nowMs = now,
    )

    val challengeBytes = challenge.challenge.encodeToByteArray()
    // The Worker takes the bare key and signature, not their SingleKey wrappers.
    val publicKey = account.publicKey.let { (it as? AnyPublicKey)?.publicKey ?: it }.toByteArray()
    val signature =
      try {
        wallets.requireAuthorization(generation)
        account
          .sign(HexInput.fromByteArray(challengeBytes))
          .let { (it as? AnySignature)?.signature ?: it }
          .toByteArray()
      } finally {
        challengeBytes.fill(0)
      }
    val response =
      try {
        val result =
          client.post("${decibelConfig.workerBaseUrl.trimEnd('/')}/v1/auth/session") {
            contentType(ContentType.Application.Json)
            setBody(
              AuthenticatedSessionRequest(
                challenge = challenge.challenge,
                publicKey = publicKey.toLowerHex(),
                signature = signature.toLowerHex(),
              ),
            )
          }
        check(result.status.value in 200..299) {
          when (result.status.value) {
            403 -> "This wallet is not authorized for the selected trading account."
            401 -> "Wallet authentication expired. Unlock the wallet and try again."
            else -> "Wallet authentication failed (HTTP ${result.status.value})."
          }
        }
        result.body<WorkerSession>()
      } finally {
        publicKey.fill(0)
        signature.fill(0)
      }
    val actualRole = response.role.toSessionRole()
    require(response.token.isNotBlank() && response.expiresAt > now) {
      "The Calovan Worker returned an invalid authenticated session"
    }
    require(actualRole == expectedRole) {
      "The wallet is not authorized for the requested session role"
    }
    require(response.walletAddress?.sameAptosAddress(address) == true) {
      "The Calovan Worker session is bound to a different wallet"
    }
    require(
      when (subaccount) {
        null -> response.subaccount == null
        else -> response.subaccount?.sameAptosAddress(subaccount) == true
      },
    ) {
      "The Calovan Worker session is bound to a different subaccount"
    }
    wallets.requireAuthorization(generation)
    check(preferences.values.first().activeProfileId == profileId) { "The selected wallet changed" }
    if (authenticatedGeneration != generation || authenticatedProfileId != profileId)
      authenticatedSessions.value = emptyMap()
    authenticatedGeneration = generation
    authenticatedProfileId = profileId
    session = response
    val status = response.toStatus()
    authenticatedSessions.value =
      authenticatedSessions.value.entries.toList().takeLast(31).associate { it.toPair() } +
        (status to response)
    mutableStatus.value = status
    return status
  }

  private suspend fun createAnonymousSession(now: Long): WorkerSession {
    val refreshed =
      client
        .post("${decibelConfig.workerBaseUrl.trimEnd('/')}/v1/session/anonymous") {
          contentType(ContentType.Application.Json)
          setBody(AnonymousSessionRequest(preferences.installationId()))
        }
        .body<WorkerSession>()
    require(
      refreshed.token.isNotBlank() &&
        refreshed.expiresAt > now &&
        refreshed.role.toSessionRole() == SessionRole.ANONYMOUS,
    ) {
      "The Calovan Worker returned an invalid anonymous session"
    }
    session = refreshed
    mutableStatus.value = refreshed.toStatus()
    return refreshed
  }

  private fun WorkerSession.toStatus(): SessionStatus =
    SessionStatus(
      role = role.toSessionRole(),
      walletAddress = walletAddress,
      subaccount = subaccount,
      expiresAt = expiresAt,
    )
}

@Serializable private data class AnonymousSessionRequest(val installationId: String)

@Serializable
private data class ChallengeRequest(
  val network: String,
  val origin: String,
  val walletAddress: String,
  val subaccount: String? = null,
)

@Serializable private data class ChallengeResponse(val challenge: String, val expiresAt: Long)

@Serializable
private data class AuthenticatedSessionRequest(
  val challenge: String,
  val publicKey: String,
  val signature: String,
)

@Serializable
private data class WorkerSession(
  val token: String,
  val expiresAt: Long,
  val role: String,
  val walletAddress: String? = null,
  val subaccount: String? = null,
)

private fun String.toSessionRole(): SessionRole =
  when (this) {
    "anonymous" -> SessionRole.ANONYMOUS
    "owner" -> SessionRole.OWNER
    "api" -> SessionRole.API
    else -> error("The Calovan Worker returned an unknown session role")
  }

private fun ByteArray.toLowerHex(): String =
  joinToString(separator = "") { byte -> byte.toUByte().toString(16).padStart(2, '0') }

private class SessionBearer(val token: String, val expiresAt: Long) :
  AbstractCoroutineContextElement(Key) {
  companion object Key : CoroutineContext.Key<SessionBearer>
}

private const val AUTH_CHALLENGE_HEADER = "FLARE_AUTH_V1"
private const val MAX_CHALLENGE_LENGTH = 2_048
private const val MAX_CHALLENGE_LIFETIME_MS = 15 * 60_000L
private const val MAX_CHALLENGE_CLOCK_SKEW_MS = 10 * 60_000L
private const val INVALID_CHALLENGE_MESSAGE =
  "The Calovan Worker returned an invalid authentication challenge"

private val EXPECTED_CHALLENGE_KEYS =
  setOf("network", "origin", "wallet_address", "subaccount", "nonce", "issued_at", "expires_at")

internal fun validateAuthChallenge(
  raw: String,
  expectedExpiresAt: Long,
  expectedNetwork: String,
  expectedOrigin: String,
  expectedWalletAddress: String,
  expectedSubaccount: String?,
  nowMs: Long,
) {
  require(raw.length <= MAX_CHALLENGE_LENGTH) { INVALID_CHALLENGE_MESSAGE }
  val lines = raw.split('\n')
  require(lines.size == 8 && lines[0] == AUTH_CHALLENGE_HEADER) { INVALID_CHALLENGE_MESSAGE }
  val fields = LinkedHashMap<String, String>(7)
  for (line in lines.subList(1, lines.size)) {
    val sep = line.indexOf('=')
    require(sep > 0) { INVALID_CHALLENGE_MESSAGE }
    val key = line.substring(0, sep)
    require(fields.put(key, line.substring(sep + 1)) == null) { INVALID_CHALLENGE_MESSAGE }
  }
  require(fields.keys == EXPECTED_CHALLENGE_KEYS) { INVALID_CHALLENGE_MESSAGE }
  require(fields["network"] == expectedNetwork) { INVALID_CHALLENGE_MESSAGE }
  require(fields["origin"] == expectedOrigin) { INVALID_CHALLENGE_MESSAGE }
  require(sameAptosAddressSafe(fields.getValue("wallet_address"), expectedWalletAddress)) {
    INVALID_CHALLENGE_MESSAGE
  }
  val actualSubaccount = fields.getValue("subaccount")
  val subaccountMatches =
    if (expectedSubaccount == null) {
      actualSubaccount.isEmpty()
    } else {
      actualSubaccount.isNotEmpty() && sameAptosAddressSafe(actualSubaccount, expectedSubaccount)
    }
  require(subaccountMatches) { INVALID_CHALLENGE_MESSAGE }
  val nonce = fields.getValue("nonce")
  require(nonce.length in 16..256 && nonce.all { it in '!'..'~' }) { INVALID_CHALLENGE_MESSAGE }
  val issuedAt = fields.getValue("issued_at").toLongOrNull()
  val expiresAt = fields.getValue("expires_at").toLongOrNull()
  require(
    issuedAt != null &&
      expiresAt != null &&
      issuedAt > 0L &&
      expiresAt == expectedExpiresAt &&
      expiresAt > issuedAt &&
      expiresAt - issuedAt <= MAX_CHALLENGE_LIFETIME_MS &&
      expiresAt > nowMs &&
      issuedAt <= nowMs + MAX_CHALLENGE_CLOCK_SKEW_MS &&
      issuedAt >= nowMs - MAX_CHALLENGE_CLOCK_SKEW_MS,
  ) {
    INVALID_CHALLENGE_MESSAGE
  }
}

private fun sameAptosAddressSafe(a: String, b: String): Boolean = runCatching {
  a.sameAptosAddress(b)
}
  .getOrDefault(false)
