package xyz.mcxross.flare.venue.decibel

import kotlin.time.Clock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mcxross.flare.data.SessionRole
import xyz.mcxross.flare.data.SessionStatus
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.venue.model.ActionState

internal class DecibelReadSession(
  private val sessions: AptosSessionRepository,
  private val wallets: AptosSigningWallet,
  private val preferences: AppPreferences,
) {
  private val readSessionMutex = Mutex()

  suspend fun ensureReadSession(account: String): SessionStatus = readSessionMutex.withLock {
    val saved = preferences.values.first()
    val current = sessions.status.value
    // Reading an owned account must not depend on a device trading key's delegation.
    val expectedRole = if (saved.ownerAddress != null) SessionRole.OWNER else SessionRole.API
    val expected = saved.ownerAddress ?: saved.apiWalletAddress
    if (
      expected != null &&
        current?.role == expectedRole &&
        current.walletAddress?.sameAptosAddress(expected) == true &&
        current.subaccount?.sameAptosAddress(account) == true &&
        current.expiresAt > Clock.System.now().toEpochMilliseconds() + SESSION_RENEWAL_MARGIN_MS
    )
      return@withLock current
    wallets.requireAuthorization(wallets.authorizationGeneration)
    val prompt = VaultPrompt("Open Flare", "Confirm your identity")
    if (saved.ownerAddress != null) sessions.ensureOwner(account, prompt)
    else sessions.ensureTrading(account, prompt)
  }

  suspend fun <T> readAccount(account: String, request: suspend () -> T): T {
    val session = ensureReadSession(account)
    return sessions.bind(session, flow { emit(request()) }).first()
  }

  /**
   * Runs a read the venue scopes by `owner`: points, the streak and the tier are the wallet's, not
   * a subaccount's, and need the wallet's own session to pass the proxy's scope check.
   */
  suspend fun <T> readOwner(block: suspend (owner: String) -> T): T? {
    val owner =
      wallets.profile.first().ownerAddress ?: preferences.values.first().ownerAddress ?: return null
    val account = preferences.values.first().selectedSubaccount
    val current = sessions.status.value
    val session =
      if (
        current?.role == SessionRole.OWNER &&
          current.walletAddress?.sameAptosAddress(owner) == true &&
          current.subaccount == account &&
          current.expiresAt > Clock.System.now().toEpochMilliseconds() + SESSION_RENEWAL_MARGIN_MS
      )
        current
      else
        sessions.ensureOwner(
          account,
          VaultPrompt("Open Flare", "Confirm your identity", requireFreshAuthorization = false),
        )
    return sessions.bind(session, flow { emit(block(owner)) }).first()
  }

  suspend fun ownerTransactionStatus(
    subaccount: String,
    reference: String,
    prompt: VaultPrompt,
    trading: DecibelTrading,
  ): ActionState {
    val current = sessions.status.value
    val owner = wallets.profile.first().ownerAddress
    val status =
      if (
        current?.role == SessionRole.OWNER &&
          current.walletAddress?.sameAptosAddress(owner ?: "0x0") == true &&
          current.subaccount?.sameAptosAddress(subaccount) == true &&
          current.expiresAt > Clock.System.now().toEpochMilliseconds() + SESSION_RENEWAL_MARGIN_MS
      )
        current
      else sessions.ensureOwner(subaccount, prompt.copy(requireFreshAuthorization = false))
    return sessions.bind(status, flow { emit(trading.transactionStatus(reference)) }).first()
  }
}
