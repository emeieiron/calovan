package xyz.mcxross.flare.feature.portfolio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlin.math.abs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.koin.compose.viewmodel.koinViewModel
import xyz.mcxross.flare.data.formatBalance
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.data.formatSignedBalance
import xyz.mcxross.flare.data.formatTokenBalance
import xyz.mcxross.flare.design.ActionNotice
import xyz.mcxross.flare.design.BackBar
import xyz.mcxross.flare.design.CompactActionButton
import xyz.mcxross.flare.design.FlareButton
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareIcons
import xyz.mcxross.flare.design.FlarePageTransition
import xyz.mcxross.flare.design.FlareSearchField
import xyz.mcxross.flare.design.FlareTopBar
import xyz.mcxross.flare.design.InstrumentBadge
import xyz.mcxross.flare.design.LocalVenue
import xyz.mcxross.flare.design.NoticeTone
import xyz.mcxross.flare.design.SwipeAction
import xyz.mcxross.flare.design.shortAddress
import xyz.mcxross.flare.venue.model.ActionKind
import xyz.mcxross.flare.venue.model.PredictionPosition
import xyz.mcxross.flare.venue.model.VaultKind
import xyz.mcxross.flare.venue.model.formatPredictionCents

@Composable
fun PortfolioRoute(
  onOpenSetup: () -> Unit,
  reselections: Flow<Unit> = emptyFlow(),
  onMarketClick: (String) -> Unit = {},
  onPositionClick: (String) -> Unit = {},
  onPredictionClick: (eventId: String, marketId: String?) -> Unit = { _, _ -> },
  openDeposit: Boolean = false,
  onDepositOpened: () -> Unit = {},
  modifier: Modifier = Modifier,
  viewModel: PortfolioViewModel = koinViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val lifecycleOwner = LocalLifecycleOwner.current
  LaunchedEffect(lifecycleOwner, viewModel) {
    lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      viewModel.refreshWhileVisible()
    }
  }
  LaunchedEffect(openDeposit) {
    if (openDeposit) {
      viewModel.onIntent(PortfolioIntent.OpenFunding(FundingMode.DEPOSIT))
      onDepositOpened()
    }
  }
  PortfolioScreen(
    state,
    viewModel::onIntent,
    onOpenSetup,
    onMarketClick,
    onPositionClick,
    onPredictionClick,
    modifier,
    reselections,
  )
}

@Composable
fun PortfolioScreen(
  state: PortfolioUiState,
  onIntent: (PortfolioIntent) -> Unit,
  onOpenSetup: () -> Unit,
  onMarketClick: (String) -> Unit = {},
  onPositionClick: (String) -> Unit = {},
  onPredictionClick: (eventId: String, marketId: String?) -> Unit = { _, _ -> },
  modifier: Modifier = Modifier,
  reselections: Flow<Unit> = emptyFlow(),
) {
  var page by rememberSaveable { mutableStateOf(PortfolioPage.OVERVIEW) }
  val busy by rememberUpdatedState(state.busy)
  LaunchedEffect(reselections) { reselections.collect { if (!busy) page = PortfolioPage.OVERVIEW } }
  // The position a left swipe asked to close.
  var closeTarget by rememberSaveable { mutableStateOf<String?>(null) }
  var showBalance by rememberSaveable { mutableStateOf(false) }
  var vaultAddress by rememberSaveable { mutableStateOf<String?>(null) }
  val savedPages = rememberSaveableStateHolder()
  val inspectedVault =
    state.accountVaults.firstOrNull { it.vault.address == vaultAddress }?.vault
      ?: state.vaults.firstOrNull { it.address == vaultAddress }
  val back: () -> Unit = {
    if (!state.busy) {
      page =
        when (page) {
          PortfolioPage.VAULT_DETAIL -> PortfolioPage.VAULTS
          else -> PortfolioPage.OVERVIEW
        }
    }
  }
  NavigationBackHandler(
    state = rememberNavigationEventState(NavigationEventInfo.None),
    isBackEnabled = page != PortfolioPage.OVERVIEW,
    onBackCompleted = back,
  )
  LaunchedEffect(page) {
    onIntent(PortfolioIntent.SetHistoryVisible(page == PortfolioPage.HISTORY))
    if (page == PortfolioPage.VAULTS) onIntent(PortfolioIntent.RefreshVaults)
  }
  LaunchedEffect(page, vaultAddress) {
    if (page == PortfolioPage.VAULT_DETAIL)
      vaultAddress?.let { onIntent(PortfolioIntent.InspectVaultCollateral(it)) }
  }
  FlarePageTransition(page, { it.depth }, modifier) { displayedPage ->
    Column(Modifier.fillMaxSize()) {
      if (displayedPage != PortfolioPage.OVERVIEW) {
        val title =
          when (displayedPage) {
            PortfolioPage.VAULT_DETAIL -> inspectedVault?.name ?: displayedPage.title
            else -> displayedPage.title
          }
        BackBar(title, back)
      }
      savedPages.SaveableStateProvider(displayedPage) {
        var query by rememberSaveable { mutableStateOf("") }
        val protocolVaultTerms = LocalVenue.current.vaults.protocolVault
        LazyColumn(
          state = rememberLazyListState(),
          modifier = Modifier.fillMaxWidth().weight(1f),
          contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 32.dp),
        ) {
          if (state.profile.ownerAddress == null && state.profile.apiWalletAddress == null) {
            item {
              FlareTopBar("Portfolio")
              Text("Your portfolio starts here", style = MaterialTheme.typography.headlineMedium)
              Text(
                "Connect a wallet to view your assets and positions.",
                Modifier.padding(top = 12.dp),
                color = FlareColors.TextSecondary,
              )
              FlareButton(
                "Create or import wallet",
                onOpenSetup,
                Modifier.fillMaxWidth().padding(top = 24.dp),
              )
            }
            return@LazyColumn
          }
          val positionNotice = state.positionNotice
          if (
            positionNotice != null &&
              (displayedPage == PortfolioPage.OVERVIEW || displayedPage == PortfolioPage.POSITIONS)
          )
            item {
              ActionNotice(
                positionNotice,
                Modifier.padding(bottom = 12.dp),
                NoticeTone.ALERT,
              )
            }
          when (displayedPage) {
            PortfolioPage.OVERVIEW ->
              item {
                PortfolioOverview(state, showBalance, { showBalance = !showBalance }, onIntent) {
                  page = it
                }
              }
            PortfolioPage.POSITIONS -> {
              val positions =
                state.account.positions.sortedByDescending {
                  abs(it.size.toDoubleOrNull() ?: 0.0) * it.entryPrice
                }
              if (positions.size > 8 || query.isNotEmpty())
                item {
                  FlareSearchField(
                    query,
                    { query = it },
                    "Search positions",
                    FlareIcons.Search,
                    Modifier.padding(bottom = 16.dp),
                  )
                }
              val visible = positions.filter {
                (state.marketSymbols[it.marketId] ?: it.marketId).contains(query, true)
              }
              if (positions.isEmpty()) item { PositionsEmptyState(state) }
              else if (visible.isEmpty()) item { QuietPortfolioMessage("No matching positions") }
              items(visible, key = { it.marketId }) { position ->
                val closing = position.marketId in state.closingPositions
                SwipeAction(
                  "Close",
                  { closeTarget = position.marketId },
                  enabled =
                    !state.busy &&
                      !closing &&
                      state.capabilities.unavailableReason(ActionKind.TRADING) == null,
                ) {
                  PositionRow(
                    position,
                    state.marketSymbols[position.marketId] ?: shortAddress(position.marketId),
                    state.markPrices[position.marketId],
                    !state.busy,
                    closing,
                    { onPositionClick(position.marketId) },
                  )
                }
                HorizontalDivider(color = FlareColors.BorderSubtle)
              }
            }
            PortfolioPage.HOLDINGS -> {
              if (state.spotHoldings.size > 8 || query.isNotEmpty())
                item {
                  FlareSearchField(
                    query,
                    { query = it },
                    "Search holdings",
                    FlareIcons.Search,
                    Modifier.padding(bottom = 16.dp),
                  )
                }
              val visible =
                state.spotHoldings.filter {
                  it.symbol.contains(query, true) || it.name.contains(query, true)
                }
              if (state.spotHoldings.isEmpty()) item { HoldingsEmptyState(state) }
              else if (visible.isEmpty()) item { QuietPortfolioMessage("No matching holdings") }
              items(
                visible,
                key = {
                  "${if (it.isCollateral) "margin" else "spot"}:${it.assetId ?: it.marketAddress ?: it.symbol}"
                },
              ) { holding ->
                HoldingRow(
                  holding,
                  holding.marketAddress != null && !state.busy,
                  { holding.marketAddress?.let(onMarketClick) },
                )
                HorizontalDivider(color = FlareColors.BorderSubtle)
              }
            }
            PortfolioPage.HISTORY ->
              item {
                PortfolioPerformanceChart(
                  points = state.chartPoints,
                  range = state.chartRange,
                  metric = state.chartMetric,
                  loading = state.chartLoading || (!state.chartLoaded && state.chartError == null),
                  error = state.chartError,
                  onRangeSelect = { onIntent(PortfolioIntent.SelectChartRange(it)) },
                  onMetricSelect = { onIntent(PortfolioIntent.SelectChartMetric(it)) },
                )
              }
            PortfolioPage.VAULTS -> {
              val owned = state.accountVaults.map { it.vault.address }.toSet()
              val available = state.vaults.filter { it.address !in owned }.distinctBy { it.address }
              val ownedMatches = state.accountVaults.filter { it.vault.name.contains(query, true) }
              val availableMatches = available.filter { it.name.contains(query, true) }
              item {
                Text("Invested in vaults", color = FlareColors.TextSecondary)
                if (!state.vaultsLoaded && state.vaultsError == null)
                  PortfolioShimmer(balance = true)
                else
                  Text(
                    if (state.vaultsLoaded) formatBalance(state.accountVaults.sumOf { it.value })
                    else "—",
                    Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.displaySmall,
                  )
                if (state.vaultsLoaded && state.vaultsError != null) {
                  Text(
                    "Last updated earlier",
                    Modifier.padding(top = 4.dp),
                    color = FlareColors.TextTertiary,
                    style = MaterialTheme.typography.bodySmall,
                  )
                } else if (state.vaultsError != null) QuietPortfolioMessage("Vaults unavailable")
                if (state.vaults.size > 8 || query.isNotEmpty())
                  FlareSearchField(
                    query,
                    { query = it },
                    "Search vaults",
                    FlareIcons.Search,
                    Modifier.padding(top = 20.dp),
                  )
                if (ownedMatches.isNotEmpty()) SectionLabel("Your deposits")
                else if (state.vaultsLoaded && owned.isEmpty() && query.isBlank())
                  QuietPortfolioMessage("No vault deposits yet")
              }
              items(ownedMatches, key = { "owned:${it.vault.address}" }) { position ->
                VaultSummaryRow(
                  position.vault.name,
                  formatBalance(position.value),
                  "${formatTokenBalance(position.shares)} shares",
                ) {
                  vaultAddress = position.vault.address
                  page = PortfolioPage.VAULT_DETAIL
                }
              }
              // The venue's own vault is a different product, so it isn't row one of the list.
              val (protocolMatches, userMatches) =
                availableMatches.partition { it.kind == VaultKind.PROTOCOL }
              items(protocolMatches, key = { "protocol:${it.address}" }) { vault ->
                ProtocolVaultCard(vault, protocolVaultTerms?.summary) {
                  vaultAddress = vault.address
                  page = PortfolioPage.VAULT_DETAIL
                }
              }
              if (userMatches.isNotEmpty()) item { SectionLabel("Discover") }
              items(userMatches, key = { it.address }) { vault ->
                VaultSummaryRow(
                  vault.name,
                  formatBalance(vault.totalValue),
                  "Assets managed · ${managerFeeRate(vault.fee)} fee",
                ) {
                  vaultAddress = vault.address
                  page = PortfolioPage.VAULT_DETAIL
                }
              }
              if (!state.vaultsLoaded && state.vaultsError == null) item { PortfolioShimmer() }
              else if (ownedMatches.isEmpty() && availableMatches.isEmpty())
                item {
                  if (query.isNotBlank()) QuietPortfolioMessage("No matching vaults")
                  else if (state.vaultsLoaded) QuietPortfolioMessage("No vaults available")
                }
            }
            PortfolioPage.VAULT_DETAIL ->
              item {
                if (inspectedVault != null) Column { VaultDetails(state, inspectedVault, onIntent) }
                else QuietPortfolioMessage("This vault is no longer available")
              }
            PortfolioPage.REWARDS ->
              item {
                val rewards = state.rewards
                if (rewards != null && !rewards.isEmpty) {
                  Column { RewardsDetails(state) }
                } else if (!state.rewardsLoaded && !state.rewardsError) PortfolioShimmer()
                else
                  QuietPortfolioMessage(
                    if (state.rewardsError) "Rewards unavailable" else "No rewards yet",
                  )
              }
            PortfolioPage.PREDICTIONS -> {
              state.predictionNotice?.let { notice ->
                item {
                  ActionNotice(
                    notice,
                    Modifier.padding(bottom = 12.dp),
                    NoticeTone.ALERT,
                  )
                }
              }
              if (state.predictionPositions.size > 6 || query.isNotEmpty()) {
                item {
                  FlareSearchField(
                    query,
                    { query = it },
                    "Search predictions",
                    FlareIcons.Search,
                    Modifier.padding(bottom = 16.dp),
                  )
                }
              }
              val visible =
                state.predictionPositions.filter {
                  it.eventTitle.contains(query, true) || it.marketTitle.contains(query, true)
                }
              if (state.predictionPositions.isEmpty()) {
                item { QuietPortfolioMessage("No prediction positions yet") }
              } else if (visible.isEmpty()) {
                item { QuietPortfolioMessage("No matching predictions") }
              }
              items(visible, key = { it.positionId }) { position ->
                PredictionPositionPortfolioRow(
                  position = position,
                  busy =
                    state.busy ||
                      position.positionId in state.closingPredictionIds ||
                      position.positionId in state.claimingPredictionIds,
                  onClick = {
                    val eventId = position.eventId ?: position.marketId
                    onPredictionClick(eventId, position.marketId)
                  },
                  onSell = { onIntent(PortfolioIntent.ClosePrediction(position.positionId)) },
                  onClaim = { onIntent(PortfolioIntent.ClaimPrediction(position.positionId)) },
                )
                HorizontalDivider(color = FlareColors.BorderSubtle)
              }
            }
          }
        }
      }
    }
  }
  closeTarget?.let { market ->
    val position = state.account.positions.firstOrNull { it.marketId == market }
    if (position != null)
      ClosePositionSheet(state, position, onIntent, { closeTarget = null }, { closeTarget = null })
    else LaunchedEffect(market) { closeTarget = null }
  }
  if (state.fundingMode != null) FundingSheet(state, onIntent)
  if (state.vaultAction != null && state.selectedVault != null) VaultActionSheet(state, onIntent)
}

@Composable
private fun PredictionPositionPortfolioRow(
  position: PredictionPosition,
  busy: Boolean,
  onClick: () -> Unit,
  onSell: () -> Unit,
  onClaim: () -> Unit,
) {
  Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          position.side.label,
          style = MaterialTheme.typography.labelLarge,
          color = if (position.side.name == "YES") FlareColors.Positive else FlareColors.Negative,
        )
        InstrumentBadge("PREDICTION")
      }
      Text(
        position.eventTitle,
        style = MaterialTheme.typography.titleSmall,
        color = FlareColors.TextPrimary,
        maxLines = 2,
      )
      Text(
        "${formatQuantity(position.contracts)} shares · Avg ${formatPredictionCents(position.avgPriceUsd)} -> ${formatPredictionCents(position.markPriceUsd)}",
        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
        color = FlareColors.TextSecondary,
      )
    }
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
      if (position.claimable && !position.claimed) {
        CompactActionButton(
          text = "Claim ${formatBalance(position.payoutUsd)}",
          positive = true,
          enabled = !busy,
          onClick = onClaim,
        )
      } else if (position.claimed) {
        Text(
          "Claimed",
          style = MaterialTheme.typography.labelMedium,
          color = FlareColors.Positive,
        )
      } else {
        Text(
          formatBalance(position.valueUsd),
          style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
          color = FlareColors.TextPrimary,
        )
        Text(
          formatSignedBalance(position.pnlUsd),
          style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
          color = if (position.pnlUsd >= 0) FlareColors.Positive else FlareColors.Negative,
        )
        if (!position.isResolved && position.contracts > 0.0) {
          CompactActionButton(
            text = "Sell",
            positive = false,
            enabled = !busy,
            onClick = onSell,
          )
        }
      }
    }
  }
}
