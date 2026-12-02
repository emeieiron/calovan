package xyz.mcxross.flare.feature.predictions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.AccountSetupGate
import xyz.mcxross.flare.data.PredictionsRepository
import xyz.mcxross.flare.data.gatedBy
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.isAuthorizationCancelled
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.model.PredictionOrderRequest

class PredictionDetailViewModel(
  private val eventId: String,
  initialMarketId: String? = null,
  private val predictions: PredictionsRepository,
  private val accounts: AccountRepository,
  venue: VenueDescriptor,
  setupGate: AccountSetupGate? = null,
) : ViewModel() {
  private val baseCapabilities = venue.capabilities
  private val _uiState =
    MutableStateFlow(
      PredictionDetailUiState(
        eventId = eventId,
        selectedMarketId = initialMarketId,
        capabilities = baseCapabilities,
      ),
    )
  val uiState: StateFlow<PredictionDetailUiState> = _uiState.asStateFlow()

  private var orderbookJob: Job? = null

  init {
    setupGate?.let { gate ->
      viewModelScope.launch {
        gate.need.collect { need ->
          _uiState.update {
            it.copy(setupNeed = need, capabilities = baseCapabilities.gatedBy(need))
          }
        }
      }
    }
    viewModelScope.launch {
      predictions.account.collect { snapshot ->
        _uiState.update { it.copy(positions = snapshot.positions) }
      }
    }
    viewModelScope.launch {
      accounts.snapshot.collect { snapshot ->
        val withdrawable = snapshot.overview?.withdrawable ?: 0.0
        _uiState.update {
          it.copy(
            hasWallet = snapshot.account != null,
            availableUsd = withdrawable,
            balanceKnown = snapshot.overview != null,
          )
        }
      }
    }
    loadEvent()
  }

  fun onIntent(intent: PredictionDetailIntent) {
    when (intent) {
      PredictionDetailIntent.Retry -> loadEvent()
      is PredictionDetailIntent.SelectMarket -> {
        _uiState.update { it.copy(selectedMarketId = intent.marketId, tradeError = null) }
        loadOrderbook(intent.marketId)
      }
      is PredictionDetailIntent.SelectSide ->
        _uiState.update { it.copy(selectedSide = intent.side) }
      is PredictionDetailIntent.OpenTradeSheet ->
        _uiState.update {
          it.copy(
            selectedSide = intent.side,
            isBuy = intent.isBuy,
            sheetOpen = true,
            tradeError = null,
            receipt = null,
          )
        }
      PredictionDetailIntent.CloseTradeSheet ->
        _uiState.update { it.copy(sheetOpen = false, submitting = false, tradeError = null) }
      is PredictionDetailIntent.ChangeStake ->
        _uiState.update {
          it.copy(stakeInput = sanitizeDecimalInput(intent.value), tradeError = null)
        }
      is PredictionDetailIntent.PresetStake -> {
        val formatted =
          if (intent.amountUsd % 1.0 == 0.0) intent.amountUsd.toInt().toString()
          else intent.amountUsd.toString()
        _uiState.update { it.copy(stakeInput = formatted, tradeError = null) }
      }
      PredictionDetailIntent.SubmitOrder -> submitOrder()
      PredictionDetailIntent.DismissReceipt ->
        _uiState.update { it.copy(receipt = null, sheetOpen = false, stakeInput = "") }
    }
  }

  private fun loadEvent() {
    viewModelScope.launch {
      _uiState.update { it.copy(loading = true, error = null) }
      val cached = predictions.catalog.value.events.firstOrNull { it.eventId == eventId }
      if (cached != null) {
        val chosenMarket = _uiState.value.selectedMarketId ?: cached.primaryMarket?.marketId
        _uiState.update {
          it.copy(event = cached, selectedMarketId = chosenMarket, loading = false)
        }
        chosenMarket?.let(::loadOrderbook)
      }
      val result = runSuspendCatching { predictions.loadEventDetail(eventId) }
      result
        .onSuccess { detail ->
          val chosenMarket =
            _uiState.value.selectedMarketId?.takeIf { id ->
              detail.markets.any { it.marketId == id }
            } ?: detail.primaryMarket?.marketId
          _uiState.update {
            it.copy(event = detail, selectedMarketId = chosenMarket, loading = false, error = null)
          }
          chosenMarket?.let(::loadOrderbook)
        }
        .onFailure { err ->
          if (_uiState.value.event == null) {
            _uiState.update {
              it.copy(loading = false, error = err.message ?: "Unable to load prediction market")
            }
          }
        }
    }
  }

  private fun loadOrderbook(marketId: String) {
    orderbookJob?.cancel()
    orderbookJob = viewModelScope.launch {
      runSuspendCatching { predictions.loadOrderbook(marketId) }
        .onSuccess { book ->
          _uiState.update { current ->
            if (current.selectedMarketId == marketId) current.copy(orderbook = book) else current
          }
        }
    }
  }

  private fun submitOrder() {
    val state = _uiState.value
    val market = state.selectedMarket ?: return
    if (!state.canSubmit) return
    viewModelScope.launch {
      _uiState.update { it.copy(submitting = true, tradeError = null) }
      val prompt =
        VaultPrompt(
          title = "${if (state.isBuy) "Buy" else "Sell"} ${state.selectedSide.label}",
          subtitle = market.title,
        )
      val request =
        PredictionOrderRequest(
          marketId = market.marketId,
          eventId = state.eventId,
          side = state.selectedSide,
          isBuy = state.isBuy,
          stakeUsd = state.parsedStakeUsd,
          contracts = if (!state.isBuy) state.estimatedContracts else null,
          limitPriceUsd = state.sharePriceUsd,
          positionId = if (!state.isBuy) state.activePosition?.positionId else null,
        )
      runSuspendCatching { predictions.placeOrder(request, prompt) }
        .onSuccess { receipt ->
          _uiState.update { it.copy(submitting = false, receipt = receipt, tradeError = null) }
          runSuspendCatching { predictions.refreshPositions() }
        }
        .onFailure { err ->
          if (err.isAuthorizationCancelled()) {
            _uiState.update { it.copy(submitting = false) }
          } else {
            _uiState.update {
              it.copy(
                submitting = false,
                tradeError = err.message ?: "Prediction order could not be placed",
              )
            }
          }
        }
    }
  }

  private fun sanitizeDecimalInput(raw: String): String {
    val filtered = buildString {
      var seenDot = false
      for (ch in raw) {
        when {
          ch in '0'..'9' -> append(ch)
          ch == '.' && !seenDot -> {
            seenDot = true
            append(ch)
          }
        }
      }
    }
    return filtered.take(10)
  }
}
