package com.calovan.app.feature.portfolio

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.AccountRepository
import com.calovan.app.data.AccountSnapshot
import com.calovan.app.data.UnifiedMarketCatalog
import com.calovan.app.di.FlareAppHost
import com.calovan.app.di.VenueSetupStatus
import com.calovan.app.di.VenueSummary
import com.calovan.app.security.VaultPrompt
import com.calovan.app.store.AppPreferences
import com.calovan.app.store.setupPending
import com.calovan.app.venue.VenueDescriptor
import com.calovan.app.venue.model.Position
import com.calovan.app.venue.model.SpotBalance
import com.calovan.app.venue.model.totalValue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class PortfolioWalletStage {
  /** No wallet exists on any venue yet. */
  NO_WALLET,

  /** A wallet was generated locally, but its recovery phrase hasn't been verified yet. */
  BACKUP_PENDING,

  /** At least one confirmed wallet exists and Portfolio can show balances & venue readiness. */
  READY,
}

data class VenuePortfolioCard(
  val descriptor: VenueDescriptor,
  val setupStatus: VenueSetupStatus,
  val hasWallet: Boolean,
  val ownerAddress: String?,
  val selectedSubaccount: String?,
  val equityUsd: Double?,
  val availableToTradeUsd: Double?,
  val openPositionCount: Int,
  val actionHint: String?,
  val activeProfileId: String? = null,
  val tradingAccountOpened: Boolean = false,
  val awaitsFirstDeposit: Boolean? = null,
  val readyToEnableTrading: Boolean = false,
  val statusSummary: String = "",
  val backupPending: Boolean = false,
) {
  val venueId: String
    get() = descriptor.id

  val displayName: String
    get() = descriptor.displayName

  /** The card's action continues this venue's setup in place, where Phoenix takes its code. */
  val continuesSetup: Boolean
    get() =
      setupStatus == VenueSetupStatus.NEEDS_SETUP ||
        readyToEnableTrading ||
        (setupStatus == VenueSetupStatus.AWAITING_FUNDS && venueId == "phoenix")

  /** Badge for an account that still waits to be funded or activated. */
  val awaitingFundsBadge: String
    get() = if (venueId == "phoenix") "Needs activation" else "Needs deposit"

  /** What an account that still waits to be funded or activated needs next. */
  val awaitingFundsDetail: String
    get() =
      if (venueId == "phoenix") "Activate with an access code or deposit USDC on Solana."
      else "Deposit USDC on ${descriptor.chainSubtitle} first, then enable trading."
}

data class MultiVenuePositionItem(
  val venueId: String,
  val venueDisplayName: String,
  val canonicalId: String?,
  val symbol: String,
  val position: Position,
  val markPrice: Double,
  val unrealizedPnlUsd: Double,
) {
  val stableKey: String
    get() = "$venueId:${position.marketId}"
}

data class MultiVenueSpotItem(
  val venueId: String,
  val venueDisplayName: String,
  val balance: SpotBalance,
) {
  val stableKey: String
    get() = "$venueId:${balance.assetId}"
}

data class UnifiedPortfolioUiState(
  val loading: Boolean = true,
  val walletStage: PortfolioWalletStage = PortfolioWalletStage.NO_WALLET,
  val anyConfiguredVenue: Boolean = false,
  val pendingBackupVenueId: String? = null,
  val pendingBackupProfileId: String? = null,
  val readyVenueCount: Int = 0,
  val totalVenueCount: Int = 0,
  val hasMissingSiblingVenues: Boolean = false,
  val workingAction: Boolean = false,
  val actionError: String? = null,
  val totalEquityUsd: Double? = null,
  val totalUnrealizedPnlUsd: Double = 0.0,
  val totalAvailableToTradeUsd: Double = 0.0,
  val venueCards: List<VenuePortfolioCard> = emptyList(),
  val positions: List<MultiVenuePositionItem> = emptyList(),
  val spotBalances: List<MultiVenueSpotItem> = emptyList(),
) {
  companion object {
    val Empty = UnifiedPortfolioUiState()
  }
}

/**
 * Multi-venue portfolio aggregator combining equity, per-venue status cards (preserving Decibel
 * smart-account top-up & Hyperliquid deposit-gate cues), open positions, and spot balances across
 * all configured venues without eagerly initializing unconfigured venues.
 */
class UnifiedPortfolioViewModel(
  private val host: FlareAppHost,
) : ViewModel() {
  private val refreshing = MutableStateFlow(false)
  private val depositChecks = MutableStateFlow<Map<String, Boolean>>(emptyMap())
  private val actionState = MutableStateFlow<Pair<Boolean, String?>>(false to null)

  val uiState: StateFlow<UnifiedPortfolioUiState> =
    combine(
        host.observeVenueSummaries(),
        host.observeVenueAccountSnapshots(),
        host.unifiedMarketsRepository.catalog,
        refreshing,
        depositChecks,
        actionState,
      ) { values ->
        @Suppress("UNCHECKED_CAST") val summaries = values[0] as List<VenueSummary>
        @Suppress("UNCHECKED_CAST") val snapshots = values[1] as Map<String, AccountSnapshot>
        val catalog = values[2] as UnifiedMarketCatalog
        val isRefreshing = values[3] as Boolean
        @Suppress("UNCHECKED_CAST") val deposits = values[4] as Map<String, Boolean>
        @Suppress("UNCHECKED_CAST") val action = values[5] as Pair<Boolean, String?>
        buildState(
          summaries = summaries,
          snapshots = snapshots,
          catalog = catalog,
          isRefreshing = isRefreshing,
          deposits = deposits,
          workingAction = action.first,
          actionError = action.second,
        )
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = UnifiedPortfolioUiState(),
      )

  init {
    refresh()
  }

  fun refresh() {
    viewModelScope.launch {
      refreshing.value = true
      try {
        host.warmConfiguredVenues()
        val updatedDeposits = mutableMapOf<String, Boolean>()
        coroutineScope {
          host.registry
            .cachedContainers()
            .map { container ->
              async {
                val repo = container.koinApplication.koin.getOrNull<AccountRepository>()
                val prefs = container.koinApplication.koin.getOrNull<AppPreferences>()
                runSuspendCatching { repo?.refresh() }
                val venueId = container.venue.descriptor.id
                val awaiting = runSuspendCatching {
                  val saved = prefs?.values?.first()
                  val active =
                    saved?.profiles?.firstOrNull { it.id == saved.activeProfileId }
                      ?: saved?.profiles?.firstOrNull()
                  active?.setupPending == true
                }
                  .getOrDefault(false)
                if (awaiting && repo != null) {
                  val stillAwaiting = runSuspendCatching { repo.awaitsFirstDeposit() }.getOrNull()
                  if (stillAwaiting != null) {
                    venueId to stillAwaiting
                  } else {
                    null
                  }
                } else {
                  null
                }
              }
            }
            .awaitAll()
            .filterNotNull()
            .forEach { (venueId, stillAwaiting) -> updatedDeposits[venueId] = stillAwaiting }
        }
        if (updatedDeposits.isNotEmpty()) {
          depositChecks.value = depositChecks.value + updatedDeposits
        }
      } finally {
        refreshing.value = false
      }
    }
  }

  /** Discards an unverified locally generated wallet so the user can cleanly start over. */
  fun discardPendingBackup() {
    if (actionState.value.first) return
    viewModelScope.launch {
      val venueId =
        uiState.value.pendingBackupVenueId
          ?: runSuspendCatching {
            host.observeVenueSummaries().first().firstOrNull { it.backupPending }?.venueId
          }
            .getOrNull()
          ?: return@launch
      actionState.value = true to null
      try {
        host.discardUnconfirmedWallet(venueId)
        actionState.value = false to null
      } catch (error: Throwable) {
        actionState.value = false to (error.message ?: "Couldn’t reset wallet setup.")
      }
    }
  }

  /** Retries deriving keys for any unconfigured sibling venues from the confirmed master phrase. */
  fun retryMissingVenues() {
    if (actionState.value.first) return
    viewModelScope.launch {
      actionState.value = true to null
      try {
        val failed =
          host.retryMissingSiblingWallets(
            VaultPrompt(title = "Sync venues", subtitle = "Confirm your identity"),
          )
        actionState.value =
          if (failed.isEmpty()) {
            false to null
          } else {
            false to "Couldn’t derive keys for ${failed.joinToString(", ")}. Try again."
          }
      } catch (error: Throwable) {
        actionState.value = false to (error.message ?: "Couldn’t sync remaining venues.")
      }
    }
  }

  fun clearActionError() {
    actionState.value = actionState.value.first to null
  }

  private fun buildState(
    summaries: List<VenueSummary>,
    snapshots: Map<String, AccountSnapshot>,
    catalog: UnifiedMarketCatalog,
    isRefreshing: Boolean,
    deposits: Map<String, Boolean>,
    workingAction: Boolean,
    actionError: String?,
  ): UnifiedPortfolioUiState {
    val unconfirmed = summaries.firstOrNull { it.backupPending }
    val hasConfirmed = summaries.any { it.hasWallet && !it.backupPending }
    val walletStage =
      when {
        hasConfirmed -> PortfolioWalletStage.READY
        unconfirmed != null -> PortfolioWalletStage.BACKUP_PENDING
        else -> PortfolioWalletStage.NO_WALLET
      }
    val hasConfirmedRecoveryPhrase = summaries.any {
      it.hasOwnerWallet && !it.backupPending && it.ownerIsRecoveryPhrase != false
    }
    val hasMissingSiblings =
      hasConfirmed && hasConfirmedRecoveryPhrase && summaries.any { !it.hasWallet }

    val cards =
      summaries
        .map { summary ->
          val snap = snapshots[summary.venueId]
          val overview = snap?.overview
          val equity = overview?.totalValue() ?: summary.accountValueUsd
          val available = overview?.availableToTrade
          val awaitsDeposit = deposits[summary.venueId]
          // Phoenix activates with an access code or a deposit, so no deposit check applies.
          val readyToEnable =
            summary.setupStatus == VenueSetupStatus.AWAITING_FUNDS &&
              awaitsDeposit == false &&
              summary.venueId != "phoenix"
          val setup = summary.descriptor.setup
          val statusSummary =
            when {
              !summary.hasWallet ->
                when {
                  setup.openTradingAccount -> "Free 1-step setup"
                  summary.venueId == "phoenix" -> "Activate code or deposit USDC"
                  setup.enableTrading -> "Deposit USDC to activate"
                  else -> "Ready right away"
                }
              summary.backupPending -> "Finish wallet backup"
              summary.setupStatus == VenueSetupStatus.READY -> "Ready to trade"
              readyToEnable -> "Deposit received · Ready to enable"
              summary.setupStatus == VenueSetupStatus.AWAITING_FUNDS ->
                when (summary.venueId) {
                  "hyperliquid" -> "Deposit USDC on HyperCore to unlock trading"
                  "phoenix" -> "Activate code or deposit USDC on Solana"
                  else -> "Deposit funds to unlock trading"
                }
              summary.setupStatus == VenueSetupStatus.NEEDS_SETUP ->
                if (summary.tradingAccountOpened) "Account open · 1 step left"
                else "1-step setup · Free (gas covered)"
              else -> "Not configured"
            }
          val actionHint =
            when {
              !summary.hasWallet ->
                if (hasConfirmed) "Set up ${summary.descriptor.displayName}" else null
              summary.backupPending -> "Resume backup"
              readyToEnable -> "Enable trading"
              summary.setupStatus == VenueSetupStatus.AWAITING_FUNDS ->
                when (summary.venueId) {
                  "hyperliquid" -> "Deposit USDC"
                  "phoenix" -> "Set up Phoenix"
                  else -> "Fund account"
                }
              summary.setupStatus == VenueSetupStatus.NEEDS_SETUP ->
                if (summary.tradingAccountOpened) "Enable trading"
                else "Set up ${summary.descriptor.displayName}"
              summary.descriptor.capabilities.inAppDeposit && (equity ?: 0.0) <= 0.0 ->
                "Top up trading account"
              else -> null
            }
          VenuePortfolioCard(
            descriptor = summary.descriptor,
            setupStatus = summary.setupStatus,
            hasWallet = summary.hasWallet && !summary.backupPending,
            ownerAddress = if (summary.backupPending) null else summary.ownerAddress,
            selectedSubaccount = if (summary.backupPending) null else summary.selectedSubaccount,
            equityUsd = if (summary.backupPending) null else equity,
            availableToTradeUsd = if (summary.backupPending) null else available,
            openPositionCount = if (summary.backupPending) 0 else snap?.positions?.size ?: 0,
            actionHint = actionHint,
            activeProfileId = summary.activeProfileId,
            tradingAccountOpened = summary.tradingAccountOpened,
            awaitsFirstDeposit = awaitsDeposit,
            readyToEnableTrading = readyToEnable,
            statusSummary = statusSummary,
            backupPending = summary.backupPending,
          )
        }
        .sortedBy { portfolioVenuePriority(it.venueId) }

    val loadedEquities = cards.mapNotNull { it.equityUsd }
    val totalEquity = if (loadedEquities.isEmpty()) null else loadedEquities.sum()
    val totalAvailable =
      snapshots.values.sumOf { snap -> (snap.overview?.availableToTrade ?: 0.0).coerceAtLeast(0.0) }

    val allPositions = mutableListOf<MultiVenuePositionItem>()
    val allSpots = mutableListOf<MultiVenueSpotItem>()
    var totalPnl = 0.0

    for (summary in summaries) {
      if (summary.backupPending) continue
      val snap = snapshots[summary.venueId] ?: continue
      for (position in snap.positions) {
        val canonical = catalog.marketForVenueListing(summary.venueId, position.marketId)
        val listing = canonical?.listingFor(summary.venueId)
        val mark = listing?.markPrice ?: canonical?.markPrice ?: position.entryPrice
        val signedSize = position.size.toDoubleOrNull() ?: 0.0
        val pnl = (mark - position.entryPrice) * signedSize + position.unrealizedFunding
        totalPnl += pnl
        val fallbackSymbol =
          position.marketId.substringBefore('/').substringBefore('-').takeIf { it.length <= 12 }
            ?: position.marketId.take(8)
        allPositions +=
          MultiVenuePositionItem(
            venueId = summary.venueId,
            venueDisplayName = summary.descriptor.displayName,
            canonicalId = canonical?.canonicalId,
            symbol = canonical?.symbol ?: fallbackSymbol,
            position = position,
            markPrice = mark,
            unrealizedPnlUsd = pnl,
          )
      }
      val spotAssets = snap.overview?.balances?.spot?.assets.orEmpty()
      for (asset in spotAssets) {
        if (asset.amount > 0.0 || asset.valueUsd > 0.01) {
          allSpots +=
            MultiVenueSpotItem(
              venueId = summary.venueId,
              venueDisplayName = summary.descriptor.displayName,
              balance = asset,
            )
        }
      }
    }

    val sortedPositions = allPositions.sortedByDescending { item ->
      kotlin.math.abs((item.position.size.toDoubleOrNull() ?: 0.0) * item.markPrice)
    }
    val sortedSpots = allSpots.sortedByDescending { it.balance.valueUsd }

    val anyLoading = isRefreshing || snapshots.values.any { it.loading }
    val readyCount = cards.count { it.setupStatus == VenueSetupStatus.READY }
    return UnifiedPortfolioUiState(
      loading = anyLoading && totalEquity == null && hasConfirmed,
      walletStage = walletStage,
      anyConfiguredVenue = hasConfirmed,
      pendingBackupVenueId = unconfirmed?.venueId,
      pendingBackupProfileId = unconfirmed?.activeProfileId,
      readyVenueCount = readyCount,
      totalVenueCount = cards.size,
      hasMissingSiblingVenues = hasMissingSiblings,
      workingAction = workingAction,
      actionError = actionError,
      totalEquityUsd = totalEquity,
      totalUnrealizedPnlUsd = totalPnl,
      totalAvailableToTradeUsd = totalAvailable,
      venueCards = cards,
      positions = sortedPositions,
      spotBalances = sortedSpots,
    )
  }

  private fun portfolioVenuePriority(venueId: String): Int =
    when (venueId.lowercase()) {
      "jupiter" -> 0
      "decibel" -> 1
      "hyperliquid" -> 2
      "phoenix" -> 3
      else -> 4
    }
}
