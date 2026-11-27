package xyz.mcxross.flare.venue.decibel

import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.AccountHistoryKind
import xyz.mcxross.flare.data.AccountHistorySnapshot
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.AccountSnapshot
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.data.RewardsRepository
import xyz.mcxross.flare.data.SessionRole
import xyz.mcxross.flare.data.VaultsRepository
import xyz.mcxross.flare.decibel.DecibelClient
import xyz.mcxross.flare.decibel.api.AccountOpenOrders
import xyz.mcxross.flare.decibel.api.AccountOverviewTopic
import xyz.mcxross.flare.decibel.api.AccountPositions
import xyz.mcxross.flare.decibel.api.DecibelStreamData
import xyz.mcxross.flare.decibel.api.DecibelStreamTopic
import xyz.mcxross.flare.decibel.api.OrderUpdates
import xyz.mcxross.flare.decibel.api.StreamEvent
import xyz.mcxross.flare.decibel.api.UserTrades
import xyz.mcxross.flare.decibel.model.Position
import xyz.mcxross.flare.feature.referrals.ReferralRepository
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.NetworkFee
import xyz.mcxross.flare.venue.model.PortfolioChartRange
import xyz.mcxross.flare.venue.model.PortfolioMetric
import xyz.mcxross.flare.venue.model.Rewards
import xyz.mcxross.flare.venue.model.SeriesPoint
import xyz.mcxross.flare.venue.model.TradingAccount
import xyz.mcxross.flare.venue.model.TradingAccountStatus
import xyz.mcxross.flare.venue.model.TradingFees
import xyz.mcxross.flare.venue.model.TradingKey
import xyz.mcxross.flare.venue.model.TwapOrder
import xyz.mcxross.flare.venue.model.VaultCollateral
import xyz.mcxross.flare.venue.model.VaultPosition
import xyz.mcxross.flare.venue.model.VaultSummary

/**
 * Decibel's account, read through the Flare Worker: REST snapshots refreshed by the account stream,
 * mapped to the neutral models. Setup, funding, history, rewards, and vault actions delegate to
 * focused collaborators while this coordinator owns live streaming and the overview snapshot.
 */
class DefaultAccountRepository(
  private val client: DecibelClient,
  private val sessions: AptosSessionRepository,
  trading: DecibelTrading,
  wallets: AptosSigningWallet,
  private val preferences: AppPreferences,
  referrals: ReferralRepository? = null,
) : AccountRepository, VaultsRepository, RewardsRepository {
  private val mutableSnapshot = MutableStateFlow(AccountSnapshot())
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val accountRefresh = RefreshCoordinator<String>()
  private val foreground = MutableStateFlow(true)
  private val historyVisible = MutableStateFlow(false)
  private var streamJob: Job? = null
  // Positions as Decibel last sent them, so exits read from open orders can be joined to them
  // again.
  private var venuePositions: List<Position> = emptyList()
  private var streamingAccount: String? = null

  private val readSession = DecibelReadSession(sessions, wallets, preferences)
  private val historyHandler = DecibelAccountHistory(client, sessions, preferences, readSession)
  private val setupHandler =
    DecibelAccountSetup(
      client = client,
      sessions = sessions,
      trading = trading,
      wallets = wallets,
      preferences = preferences,
      readSession = readSession,
      scope = scope,
      onRestoreTrading = ::restoreTrading,
      onTradingKeyVerified = {
        scope.launch {
          refresh()
          refreshHistory()
        }
        startLive()
      },
    )
  private val fundingHandler =
    DecibelFundingOperations(
      client = client,
      trading = trading,
      wallets = wallets,
      preferences = preferences,
      readSession = readSession,
      onInvalidateFundingBalances = { profileId, subaccount ->
        val selected = preferences.values.first()
        if (selected.activeProfileId == profileId && selected.selectedSubaccount == subaccount) {
          mutableSnapshot.update { if (it.account == subaccount) it.copy(stale = true) else it }
          historyHandler.markStale(subaccount)
        }
      },
    )
  private val rewardsReader = DecibelRewardsReader(client, preferences, referrals, readSession)

  override val snapshot: StateFlow<AccountSnapshot> = mutableSnapshot.asStateFlow()
  override val history: StateFlow<AccountHistorySnapshot> = historyHandler.history

  private val vaultsHandler =
    DecibelVaultsHandler(
      client = client,
      trading = trading,
      preferences = preferences,
      readSession = readSession,
      snapshot = snapshot,
      onRestoreTrading = { restoreTrading() },
    )

  override suspend fun delegations(): List<TradingKey> = setupHandler.delegations()

  override suspend fun revokeDelegation(address: String, prompt: VaultPrompt): ActionState =
    setupHandler.revokeDelegation(address, prompt)

  override suspend fun restoreTrading() =
    restoreTrading(VaultPrompt("Open Flare", "Confirm your identity"))

  private suspend fun restoreTrading(prompt: VaultPrompt) {
    val saved = preferences.values.first()
    val subaccount = saved.selectedSubaccount
    if (subaccount == null) {
      streamJob?.cancel()
      streamingAccount = null
      venuePositions = emptyList()
      mutableSnapshot.value = AccountSnapshot()
      historyHandler.reset()
      return
    }
    if (mutableSnapshot.value.account != subaccount) {
      streamJob?.cancel()
      streamingAccount = null
      venuePositions = emptyList()
      mutableSnapshot.value = AccountSnapshot(account = subaccount)
      historyHandler.reset(account = subaccount)
    }
    try {
      readSession.ensureReadSession(subaccount)
      refresh()
      refreshHistory()
      startLive()
      runSuspendCatching { refreshBuilderApprovals() }
    } catch (error: Exception) {
      if (error is CancellationException) throw error
      val message =
        "Account access could not be restored. Check the selected wallet and trading account."
      mutableSnapshot.update {
        it.copy(account = subaccount, loading = false, stale = true, error = message)
      }
      historyHandler.markError(subaccount, message)
      throw error
    }
  }

  override suspend fun importTradingKey(key: String, subaccount: String, prompt: VaultPrompt) =
    setupHandler.importTradingKey(key, subaccount, prompt)

  override suspend fun discoverOwnerSubaccounts(prompt: VaultPrompt): List<TradingAccount> =
    setupHandler.discoverOwnerSubaccounts(prompt)

  override suspend fun subaccounts(owner: String): List<TradingAccount> =
    setupHandler.subaccounts(owner)

  override suspend fun tradingAccountStatus(address: String): TradingAccountStatus? =
    setupHandler.tradingAccountStatus(address)

  override suspend fun selectTradingAccount(subaccount: String, prompt: VaultPrompt) =
    setupHandler.selectTradingAccount(subaccount, prompt)

  override suspend fun createSubaccount(
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): ActionState = setupHandler.createSubaccount(prompt, feePayment)

  override suspend fun <T> confirmedSetup(prompt: VaultPrompt, block: suspend () -> T): T =
    setupHandler.confirmedSetup(prompt, block)

  override suspend fun openTradingAccount(prompt: VaultPrompt): String =
    setupHandler.openTradingAccount(prompt)

  override suspend fun createdSubaccount(created: ActionState.Committed): String? =
    setupHandler.createdSubaccount(created)

  override suspend fun delegateApiWallet(
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): ActionState = setupHandler.delegateApiWallet(prompt, feePayment)

  override suspend fun prepareTradingWallet(prompt: VaultPrompt, feePayment: FeePayment) =
    setupHandler.prepareTradingWallet(prompt, feePayment)

  override suspend fun refreshBuilderApprovals() = setupHandler.refreshBuilderApprovals()

  override suspend fun approveBuilderFee(
    builderAddress: String,
    feeBps: UInt,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    product: MarketKind,
  ): ActionState =
    setupHandler.approveBuilderFee(builderAddress, feeBps, prompt, feePayment, product)

  override suspend fun revokeBuilderFee(
    builderAddress: String,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    product: MarketKind,
  ): ActionState = setupHandler.revokeBuilderFee(builderAddress, prompt, feePayment, product)

  override suspend fun warmFundingFees() = fundingHandler.warmFundingFees()

  override suspend fun estimateFundingFee(amount: String, withdrawing: Boolean): NetworkFee? =
    fundingHandler.estimateFundingFee(amount, withdrawing)

  override fun depositUsdc(
    amount: String,
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): Flow<ActionState> = fundingHandler.depositUsdc(amount, prompt, feePayment)

  override fun withdrawUsdc(
    amount: String,
    destination: String?,
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): Flow<ActionState> = fundingHandler.withdrawUsdc(amount, destination, prompt, feePayment)

  override suspend fun refresh() {
    refreshAccount(shareInFlight = false)
  }

  private suspend fun refreshAccount(maxAgeMs: Long = 0L, shareInFlight: Boolean = true) {
    val account = preferences.values.first().selectedSubaccount
    if (account == null) {
      mutableSnapshot.value = AccountSnapshot(error = "No trading account is selected")
      return
    }
    accountRefresh.run(account, maxAgeMs, shareInFlight) {
      val activeSession = runSuspendCatching { readSession.ensureReadSession(account) }.getOrNull()
      if (activeSession == null) {
        mutableSnapshot.update {
          (if (it.account == account) it else AccountSnapshot(account = account)).copy(
            loading = false,
            stale = true,
            error = "Account access is unavailable. Check the selected wallet and trading account.",
          )
        }
        return@run false
      }
      mutableSnapshot.update {
        val current = if (it.account == account) it else AccountSnapshot(account = account)
        current.copy(loading = current.overview == null, error = null)
      }
      val result = runSuspendCatching {
        sessions
          .bind(
            activeSession,
            flow {
              emit(
                coroutineScope {
                  val overview = async { client.accounts.overview(account) }
                  val positions = async { client.accounts.positions(account) }
                  val orders = async { client.accounts.openOrders(account) }
                  Triple(overview.await(), positions.await(), orders.await())
                },
              )
            },
          )
          .first()
      }
        .onSuccess { (overview, positions, orders) ->
          if (preferences.values.first().selectedSubaccount != account) return@onSuccess
          venuePositions = positions.filterNot(Position::isDeleted)
          val openOrders =
            orders.items.map { it.toOpenOrder() }.withWholePositionExits(venuePositions)
          mutableSnapshot.value =
            AccountSnapshot(
              account = account,
              overview = overview.toAccountOverview(),
              positions = venuePositions.map { it.toPosition(openOrders) },
              openOrders = openOrders,
              stale = false,
            )
        }
        .onFailure { error ->
          mutableSnapshot.update {
            it.copy(
              loading = false,
              stale = true,
              error = error.message ?: "Account data is unavailable",
            )
          }
        }
      result.isSuccess
    }
  }

  override suspend fun refreshHistory() = historyHandler.refreshHistory()

  override suspend fun loadMoreHistory(kind: AccountHistoryKind) =
    historyHandler.loadMoreHistory(kind)

  override fun setForeground(active: Boolean) {
    foreground.value = active
    client.stream.setEnabled(active)
    // Restoring the account authenticates before restarting its private collector.
    if (!active) {
      streamJob?.cancel()
      streamJob = null
      streamingAccount = null
    }
  }

  override fun setHistoryVisible(visible: Boolean) {
    historyVisible.value = visible
  }

  override fun startLive() {
    if (!foreground.value) return
    val account = mutableSnapshot.value.account ?: return
    if (
      sessions.status.value?.role == null || sessions.status.value?.role == SessionRole.ANONYMOUS
    ) {
      return
    }
    if (streamJob?.isActive == true && streamingAccount == account) return
    streamJob?.cancel()
    streamingAccount = account
    streamJob = scope.launch { collectAccountStream(account) }
  }

  private suspend fun collectAccountStream(account: String) = coroutineScope {
    var lastBackfillAtMs = 0L
    var lastHistoryBackfillAtMs = 0L
    var lastConnectionBackfillAtMs = 0L
    val streamConnected = MutableStateFlow(false)
    launch {
      while (true) {
        delay(REST_FALLBACK_INTERVAL_MS)
        if (!streamConnected.value) refreshAccount()
        // Funding and transfers have no stream topic; keep visible history current too.
        if (historyVisible.value) historyHandler.refreshHistory(AccountHistoryKind.entries.toSet())
      }
    }
    val userTrades = UserTrades(account)
    val topics: Set<DecibelStreamTopic> =
      setOf(
        AccountOverviewTopic(account),
        AccountPositions(account),
        AccountOpenOrders(account),
        OrderUpdates(account),
        userTrades,
      )
    val activeSession = readSession.ensureReadSession(account)
    sessions.bind(activeSession, client.stream.subscribe(topics)).collect { event ->
      when (event) {
        is StreamEvent.Connected -> {
          streamConnected.value = true
          val now = Clock.System.now().toEpochMilliseconds()
          if (now - lastConnectionBackfillAtMs >= REST_FALLBACK_INTERVAL_MS) {
            refreshAccount(maxAgeMs = BACKFILL_INTERVAL_MS)
            if (historyVisible.value || historyHandler.history.value.stale) {
              historyHandler.refreshHistory(
                AccountHistoryKind.entries.toSet(),
                maxAgeMs = BACKFILL_INTERVAL_MS,
              )
            }
            lastBackfillAtMs = Clock.System.now().toEpochMilliseconds()
            lastHistoryBackfillAtMs = lastBackfillAtMs
            lastConnectionBackfillAtMs = lastBackfillAtMs
          }
        }
        is StreamEvent.Message -> {
          val now = Clock.System.now().toEpochMilliseconds()
          when (val data = event.data) {
            is DecibelStreamData.AccountOverviewValue ->
              mutableSnapshot.update {
                it.copy(overview = data.value.toAccountOverview(), stale = false, error = null)
              }
            is DecibelStreamData.AccountPositionsValue -> {
              venuePositions = data.values.filterNot(Position::isDeleted)
              mutableSnapshot.update { snapshot ->
                val openOrders = snapshot.openOrders.withWholePositionExits(venuePositions)
                snapshot.copy(
                  positions = venuePositions.map { it.toPosition(openOrders) },
                  openOrders = openOrders,
                  stale = false,
                  error = null,
                )
              }
            }
            is DecibelStreamData.AccountOpenOrdersValue -> {
              val openOrders =
                data.values.map { it.toOpenOrder() }.withWholePositionExits(venuePositions)
              mutableSnapshot.update {
                it.copy(
                  positions = venuePositions.map { position -> position.toPosition(openOrders) },
                  openOrders = openOrders,
                  stale = false,
                  error = null,
                )
              }
            }
            is DecibelStreamData.MarketTrades ->
              if (event.topic == userTrades) {
                historyHandler.recordStreamTrades(data.values)
              }
            else -> Unit
          }
          if (
            (event.topic is OrderUpdates || event.data is DecibelStreamData.Malformed) &&
              now - lastBackfillAtMs >= BACKFILL_INTERVAL_MS
          ) {
            refreshAccount()
            lastBackfillAtMs = now
          }
          if (
            event.topic is OrderUpdates && now - lastHistoryBackfillAtMs >= BACKFILL_INTERVAL_MS
          ) {
            historyHandler.refreshHistory(setOf(AccountHistoryKind.ORDERS))
            lastHistoryBackfillAtMs = now
          }
        }
        is StreamEvent.SequenceGap -> {
          refreshAccount()
          historyHandler.refreshHistory(AccountHistoryKind.entries.toSet())
          lastBackfillAtMs = Clock.System.now().toEpochMilliseconds()
          lastHistoryBackfillAtMs = lastBackfillAtMs
        }
        is StreamEvent.Rejected -> {
          streamConnected.value = false
          mutableSnapshot.update { it.afterStreamFailure(event.reason) }
          historyHandler.afterStreamFailure(event.reason)
        }
        is StreamEvent.Disconnected ->
          (event.reason ?: "Account stream disconnected").let { reason ->
            streamConnected.value = false
            mutableSnapshot.update { it.afterStreamFailure(reason) }
            historyHandler.afterStreamFailure(reason)
          }
      }
    }
  }

  override suspend fun portfolioChart(
    range: PortfolioChartRange,
    metric: PortfolioMetric,
  ): List<SeriesPoint> {
    val account = preferences.values.first().selectedSubaccount ?: return emptyList()
    return readSession
      .readAccount(account) {
        client.accounts.portfolioChart(account, range.decibelWireValue, metric.decibelWireValue)
      }
      .map { it.toPortfolioPoint(metric) }
  }

  override suspend fun fees(): TradingFees? = rewardsReader.fees()

  override suspend fun rewards(): Rewards = rewardsReader.rewards()

  override suspend fun pointsHistory(): List<SeriesPoint> = rewardsReader.pointsHistory()

  override suspend fun redeemReferralCode(code: String): Boolean =
    rewardsReader.redeemReferralCode(code)

  override suspend fun activeTwaps(): List<TwapOrder> {
    val account = preferences.values.first().selectedSubaccount ?: return emptyList()
    return readSession
      .readAccount(account) { client.accounts.activeTwaps(account) }
      .map { it.toTwapOrder() }
  }

  override suspend fun twapHistory(limit: Int): List<TwapOrder> {
    val account = preferences.values.first().selectedSubaccount ?: return emptyList()
    return readSession
      .readAccount(account) { client.accounts.twapHistory(account, limit) }
      .map { it.toTwapOrder() }
  }

  override suspend fun vaults(limit: Int): List<VaultSummary> = vaultsHandler.vaults(limit)

  override suspend fun vaultPositions(): List<VaultPosition> = vaultsHandler.vaultPositions()

  override fun contribute(
    vaultAddress: String,
    amount: String,
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): Flow<ActionState> = vaultsHandler.contribute(vaultAddress, amount, prompt, feePayment)

  override fun redeem(
    vaultAddress: String,
    shares: String,
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): Flow<ActionState> = vaultsHandler.redeem(vaultAddress, shares, prompt, feePayment)

  override suspend fun collateral(vaultAddress: String): VaultCollateral? =
    vaultsHandler.collateral(vaultAddress)

  override fun setCollateral(
    vaultAddress: String,
    shares: String,
    pledge: Boolean,
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): Flow<ActionState> =
    vaultsHandler.setCollateral(vaultAddress, shares, pledge, prompt, feePayment)

  fun close() {
    streamJob?.cancel()
    scope.cancel()
  }

  private companion object {
    const val BACKFILL_INTERVAL_MS = 2_000L
    const val REST_FALLBACK_INTERVAL_MS = 15_000L
  }
}
