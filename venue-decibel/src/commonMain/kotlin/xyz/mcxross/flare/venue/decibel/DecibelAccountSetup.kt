package xyz.mcxross.flare.venue.decibel

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.data.SetupTransactionException
import xyz.mcxross.flare.decibel.DecibelClient
import xyz.mcxross.flare.decibel.api.DecibelCommand
import xyz.mcxross.flare.decibel.model.Subaccount
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.TradingAccount
import xyz.mcxross.flare.venue.model.TradingAccountStatus
import xyz.mcxross.flare.venue.model.TradingKey
import xyz.mcxross.kaptos.model.AptosResult

/**
 * Marks the setup steps a person confirmed as one action; see
 * [xyz.mcxross.flare.data.AccountRepository.confirmedSetup].
 */
private class ConfirmedSetup : AbstractCoroutineContextElement(ConfirmedSetup) {
  companion object Key : CoroutineContext.Key<ConfirmedSetup>
}

internal class DecibelAccountSetup(
  private val client: DecibelClient,
  private val sessions: AptosSessionRepository,
  private val trading: DecibelTrading,
  private val wallets: AptosSigningWallet,
  private val preferences: AppPreferences,
  private val readSession: DecibelReadSession,
  private val scope: CoroutineScope,
  private val onRestoreTrading: suspend (VaultPrompt) -> Unit,
  private val onTradingKeyVerified: () -> Unit,
) {
  private val resolvedBuilders = MutableStateFlow<Map<String, String>>(emptyMap())

  // Scoped to the reviewed create-and-enable operation, never a general owner unlock.
  private var setupApproval: Triple<String, Long, Long>? = null
  private val tradingWalletSetup = TradingWalletSetup()

  suspend fun delegations(): List<TradingKey> {
    val account = preferences.values.first().selectedSubaccount ?: error("Select a trading account")
    val onChain = runSuspendCatching { client.subaccounts.delegations(account) }.getOrNull()
    if (onChain is AptosResult.Success) return onChain.value.toTradingKeys()
    return readSession.readAccount(account) { client.accounts.delegations(account).toTradingKeys() }
  }

  suspend fun revokeDelegation(address: String, prompt: VaultPrompt): ActionState {
    val account = preferences.values.first().selectedSubaccount ?: error("Select a trading account")
    var result: ActionState = ActionState.Failed("Revocation failed")
    trading
      .executeCommand(
        DecibelCommand.RevokeDelegation(account, address),
        prompt.copy(requireFreshAuthorization = true),
      )
      .collect { result = it }
    return result
  }

  suspend fun importTradingKey(key: String, subaccount: String, prompt: VaultPrompt) {
    require(subaccount.isNotBlank()) { "Enter a trading-account address" }
    wallets.importAptosApiWallet(key, prompt) { account ->
      sessions.verifyApiCredential(account, subaccount)
    }
    selectTradingAccount(subaccount, prompt)
  }

  suspend fun discoverOwnerSubaccounts(prompt: VaultPrompt): List<TradingAccount> {
    val owner =
      wallets.profile.first().ownerAddress
        ?: error("An owner wallet is required to discover subaccounts")
    val session = sessions.ensureOwner(subaccount = null, prompt = prompt)
    return sessions.bind(session, flow { emit(subaccounts(owner)) }).first()
  }

  // Decibel lists the newest first. Oldest first keeps each account's number when another opens.
  suspend fun subaccounts(owner: String): List<TradingAccount> =
    client.accounts.subaccounts(owner).filter(Subaccount::isActive).asReversed().map {
      it.toTradingAccount()
    }

  suspend fun tradingAccountStatus(address: String): TradingAccountStatus? = runSuspendCatching {
    (client.subaccounts.status(address) as? AptosResult.Success)?.value
  }
    .getOrNull()
    ?.toTradingAccountStatus()

  suspend fun selectTradingAccount(subaccount: String, prompt: VaultPrompt) {
    require(subaccount.isNotBlank()) { "Select a trading account" }
    preferences.setSelectedSubaccount(subaccount)
    trading.reconcilePending()
    // What follows needs the account's session, not its overview and history, which load behind it.
    // An account opened moments ago can take a few seconds to be recognized as the wallet's.
    var attempt = 0
    while (true) {
      try {
        readSession.ensureReadSession(subaccount)
        break
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        if (++attempt == SELECTION_ATTEMPTS) throw error
        delay(1_000L shl (attempt - 1))
      }
    }
    scope.launch { runSuspendCatching { onRestoreTrading(prompt) } }
  }

  /**
   * Confirms the device trading key can act for [subaccount] before setup reports success. The
   * account reads that follow don't prove anything about the key, so setup doesn't wait for them.
   */
  private suspend fun verifyTradingKey(subaccount: String, prompt: VaultPrompt) {
    sessions.authenticateApi(subaccount = subaccount, prompt = prompt)
    onTradingKeyVerified()
  }

  suspend fun createSubaccount(prompt: VaultPrompt, feePayment: FeePayment): ActionState {
    val saved = preferences.values.first()
    saved.ownerAddress ?: error("An owner key is required")
    sessions.ensureOwner(null, prompt.copy(requireFreshAuthorization = false))
    val reference = saved.profiles.first { it.id == saved.activeProfileId }.creationReference
    if (reference != null) {
      // An earlier attempt may have gone through after its journal entry settled, so the chain has
      // the last word before anything is created again.
      val resolved = trading.transactionStatus(reference)
      val isPending =
        trading.pendingTransactions.first().any { it.operation == "CREATE_SUBACCOUNT" }
      when {
        resolved is ActionState.Committed -> {
          preferences.setTradingAccountOpened(saved.activeProfileId)
          preferences.setCreationReference(saved.activeProfileId, null)
          return resolved
        }
        resolved is ActionState.Failed && resolved.committed ->
          preferences.setCreationReference(saved.activeProfileId, null)
        isPending -> return resolved
        else -> preferences.setCreationReference(saved.activeProfileId, null)
      }
    }
    trading.reconcilePending()
    check(trading.pendingTransactions.first().none { it.operation == "CREATE_SUBACCOUNT" }) {
      "Account creation is pending. Try again after confirmation."
    }
    val approvalStartedAt = Clock.System.now().toEpochMilliseconds()
    var terminal: ActionState = ActionState.Failed("Subaccount transaction did not start")
    trading
      .executeCommand(
        DecibelCommand.CreateSubaccount,
        prompt.copy(requireFreshAuthorization = !insideConfirmedSetup()),
        feePayment = feePayment,
        onPrepared = { preferences.setCreationReference(saved.activeProfileId, it) },
      )
      .collect { state ->
        terminal = state
        if (state is ActionState.Failed && (state.definitelyNotSubmitted || state.committed)) {
          preferences.setCreationReference(saved.activeProfileId, null)
        }
        if (state is ActionState.Committed) {
          preferences.setTradingAccountOpened(saved.activeProfileId)
          preferences.setCreationReference(saved.activeProfileId, null)
          setupApproval =
            Triple(saved.activeProfileId, wallets.authorizationGeneration, approvalStartedAt)
        }
      }
    return terminal
  }

  suspend fun <T> confirmedSetup(prompt: VaultPrompt, block: suspend () -> T): T {
    if (!insideConfirmedSetup()) wallets.confirmIdentity(prompt)
    return withContext(ConfirmedSetup()) { block() }
  }

  private suspend fun insideConfirmedSetup(): Boolean =
    currentCoroutineContext()[ConfirmedSetup] != null

  suspend fun openTradingAccount(prompt: VaultPrompt): String {
    val saved = preferences.values.first()
    saved.selectedSubaccount?.let {
      return it
    }
    val owner = saved.ownerAddress ?: error("An owner key is required")
    val profile = saved.profiles.first { it.id == saved.activeProfileId }
    // A wallet Flare made can't have an account it didn't open, so an account on chain is the one
    // an earlier attempt opened. A first attempt has nothing to look for.
    if (profile.tradingAccountOpened || profile.creationReference != null) {
      subaccounts(owner).firstOrNull()?.let {
        return it.address
      }
    }
    if (!profile.tradingAccountOpened) {
      val result = createSubaccount(prompt, FeePayment.SPONSORED)
      if (result !is ActionState.Committed) throw SetupTransactionException(result)
      createdSubaccount(result)?.let {
        return it
      }
    }
    return awaitSubaccount(owner)
  }

  suspend fun createdSubaccount(created: ActionState.Committed): String? =
    (runSuspendCatching { client.subaccounts.createdSubaccount(created.reference) }.getOrNull()
        as? AptosResult.Success)
      ?.value

  /**
   * Decibel lists a new account a moment after it's opened; this waits, patiently, for it to
   * appear.
   */
  private suspend fun awaitSubaccount(owner: String): String {
    var wait = 1_000L
    repeat(OPENED_ACCOUNT_CHECKS) {
      runSuspendCatching { subaccounts(owner).firstOrNull()?.address }
        .getOrNull()
        ?.let {
          return it
        }
      delay(wait)
      wait = (wait * 2).coerceAtMost(8_000L)
    }
    error("Your trading account is open but isn’t showing yet. Try again in a moment.")
  }

  suspend fun delegateApiWallet(prompt: VaultPrompt, feePayment: FeePayment): ActionState {
    val saved = preferences.values.first()
    val subaccount =
      saved.selectedSubaccount ?: error("Select a trading account before enabling trading")
    val apiAddress = saved.apiWalletAddress ?: error("Generate a device trading key first")
    val approval = setupApproval
    setupApproval = null
    val reviewedSetup =
      approval != null &&
        approval.first == saved.activeProfileId &&
        approval.second == wallets.authorizationGeneration &&
        Clock.System.now().toEpochMilliseconds() - approval.third < SETUP_APPROVAL_WINDOW_MS
    var terminal: ActionState = ActionState.Failed("Delegation transaction did not start")
    trading
      .executeCommand(
        command = DecibelCommand.DelegateTrading(subaccount, apiAddress),
        prompt = prompt.copy(requireFreshAuthorization = !reviewedSetup && !insideConfirmedSetup()),
        feePayment = feePayment,
      )
      .collect { state -> terminal = state }
    return terminal
  }

  suspend fun prepareTradingWallet(prompt: VaultPrompt, feePayment: FeePayment) {
    val subaccount =
      preferences.values.first().selectedSubaccount
        ?: error("Select a trading account before enabling trading")
    tradingWalletSetup.prepare(
      object : TradingWalletSetupActions {
        override suspend fun existingWallet() = wallets.profile.first().apiWalletAddress

        override suspend fun createWallet() = wallets.createApiWallet(prompt)

        override suspend fun isDelegated(address: String): Boolean {
          // The indexed listing can lag a new account; the chain can't.
          val onChain = runSuspendCatching {
            client.subaccounts.delegations(subaccount)
          }
            .getOrNull()
          val delegations =
            (onChain as? AptosResult.Success)?.value
              ?: readSession.readAccount(subaccount) { client.accounts.delegations(subaccount) }
          val now = Clock.System.now().epochSeconds
          return delegations.any {
            it.delegate.sameAptosAddress(address) &&
              (it.canTradeAllPerpMarkets || it.canTradeAllSpotMarkets) &&
              (it.expirationTimeSeconds?.let { expiry -> expiry == 0L || expiry > now } ?: true)
          }
        }

        override suspend fun requireNoPendingTransactions() {
          trading.reconcilePending()
          check(trading.pendingTransactions.first().isEmpty()) {
            "Resolve pending transactions before submitting another delegation"
          }
        }

        override suspend fun delegate() = delegateApiWallet(prompt, feePayment)

        override suspend fun verifyTradingKey() =
          this@DecibelAccountSetup.verifyTradingKey(subaccount, prompt)
      },
    )
  }

  private suspend fun resolveBuilderAddress(builderAddress: String): String {
    val trimmed = builderAddress.trim()
    if (trimmed.isBlank()) return trimmed
    resolvedBuilders.value[trimmed]?.let {
      return it
    }
    return runSuspendCatching {
      val subaccounts = client.accounts.subaccounts(trimmed)
      subaccounts.firstOrNull { it.isPrimary && it.isActive }?.address
        ?: subaccounts.firstOrNull { it.isActive }?.address
        ?: subaccounts.firstOrNull()?.address
        ?: trimmed
    }
      .getOrNull()
      ?.also { resolved -> resolvedBuilders.update { it + (trimmed to resolved) } } ?: trimmed
  }

  /**
   * Reads what the selected account approves for each product the wallet has builder support on
   * for, so the fee only goes on orders the account will accept.
   */
  suspend fun refreshBuilderApprovals() {
    val saved = preferences.values.first()
    val account = saved.selectedSubaccount ?: return
    val builder = saved.builderAddress?.let { resolveBuilderAddress(it) } ?: return
    val products = listOf(false to saved.builderOptedIn, true to saved.spotBuilderOptedIn)
    for ((spot, optedIn) in products) {
      if (!optedIn) continue
      val read =
        runSuspendCatching { client.subaccounts.approvedBuilderFee(account, builder, spot) }
          .getOrNull() as? AptosResult.Success ?: continue
      preferences.setBuilderApproval(account, read.value ?: 0L, spot)
    }
  }

  suspend fun approveBuilderFee(
    builderAddress: String,
    feeBps: UInt,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    product: MarketKind,
  ): ActionState {
    require(feeBps in 1u..10u) { "Builder fee must be between 1 and 10 bps (up to 0.10%)" }
    val saved = preferences.values.first()
    val subaccount = saved.selectedSubaccount ?: error("Select a trading account")
    val resolvedBuilder = resolveBuilderAddress(builderAddress)
    val units = feeBps.toULong() * 100uL
    val command =
      when (product) {
        MarketKind.PERP -> DecibelCommand.ApproveMaxBuilderFee(subaccount, resolvedBuilder, units)
        MarketKind.SPOT ->
          DecibelCommand.ApproveMaxSpotBuilderFee(subaccount, resolvedBuilder, units)
      }
    var terminal: ActionState = ActionState.Failed("Approval transaction did not start")
    trading
      .executeCommand(
        command = command,
        prompt = prompt.copy(requireFreshAuthorization = !insideConfirmedSetup()),
        feePayment = feePayment,
      )
      .collect { state -> terminal = state }
    if (terminal is ActionState.Committed) {
      preferences.setBuilderApproval(subaccount, units.toLong(), spot = product == MarketKind.SPOT)
      when (product) {
        MarketKind.PERP ->
          preferences.setBuilderSupport(
            builderAddress = resolvedBuilder,
            builderFeeBps = feeBps.toInt(),
            builderApproved = true,
          )
        MarketKind.SPOT -> preferences.setSpotBuilderApproved(true, resolvedBuilder)
      }
    }
    return terminal
  }

  suspend fun revokeBuilderFee(
    builderAddress: String,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    product: MarketKind,
  ): ActionState {
    val saved = preferences.values.first()
    val subaccount = saved.selectedSubaccount ?: error("Select a trading account")
    val resolvedBuilder = resolveBuilderAddress(builderAddress)
    val command =
      when (product) {
        MarketKind.PERP -> DecibelCommand.RevokeMaxBuilderFee(subaccount, resolvedBuilder)
        MarketKind.SPOT -> DecibelCommand.RevokeMaxSpotBuilderFee(subaccount, resolvedBuilder)
      }
    var terminal: ActionState = ActionState.Failed("Revocation transaction did not start")
    trading
      .executeCommand(
        command = command,
        prompt = prompt.copy(requireFreshAuthorization = true),
        feePayment = feePayment,
      )
      .collect { state -> terminal = state }
    // The rate stays: it still applies to the other product, and returns if this one is approved
    // again.
    if (terminal is ActionState.Committed) {
      preferences.setBuilderApproval(subaccount, 0L, spot = product == MarketKind.SPOT)
      when (product) {
        MarketKind.PERP -> preferences.setBuilderApproved(false)
        MarketKind.SPOT -> preferences.setSpotBuilderApproved(false, resolvedBuilder)
      }
    }
    return terminal
  }

  private companion object {
    /** One reviewed "create account and enable trading" may span its two transactions. */
    const val SETUP_APPROVAL_WINDOW_MS = 60_000L
    const val OPENED_ACCOUNT_CHECKS = 8
    const val SELECTION_ATTEMPTS = 4
  }
}
