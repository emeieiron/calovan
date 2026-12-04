package xyz.mcxross.flare.venue.jupiter

import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.PredictionAccountSnapshot
import xyz.mcxross.flare.data.PredictionCatalogSnapshot
import xyz.mcxross.flare.data.PredictionsRepository
import xyz.mcxross.flare.jupiter.JupiterClient
import xyz.mcxross.flare.jupiter.JupiterProgramIds
import xyz.mcxross.flare.jupiter.model.PredictionClosePositionRequest
import xyz.mcxross.flare.jupiter.model.PredictionCreateOrderRequest
import xyz.mcxross.flare.jupiter.model.PredictionEventDto
import xyz.mcxross.flare.jupiter.model.PredictionEventsResponse
import xyz.mcxross.flare.jupiter.model.PredictionHistoryEventDto
import xyz.mcxross.flare.jupiter.model.PredictionMarketDto
import xyz.mcxross.flare.jupiter.model.PredictionOrderbookDto
import xyz.mcxross.flare.jupiter.model.PredictionPositionDto
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.solana.SolanaAddress
import xyz.mcxross.flare.solana.SolanaProgramIds
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.PredictionFeedDao
import xyz.mcxross.flare.store.PredictionFeedEntity
import xyz.mcxross.flare.venue.model.PredictionActivityItem
import xyz.mcxross.flare.venue.model.PredictionActivityKind
import xyz.mcxross.flare.venue.model.PredictionCategory
import xyz.mcxross.flare.venue.model.PredictionEvent
import xyz.mcxross.flare.venue.model.PredictionMarketOption
import xyz.mcxross.flare.venue.model.PredictionMarketStatus
import xyz.mcxross.flare.venue.model.PredictionOrderReceipt
import xyz.mcxross.flare.venue.model.PredictionOrderRequest
import xyz.mcxross.flare.venue.model.PredictionOrderbook
import xyz.mcxross.flare.venue.model.PredictionOrderbookLevel
import xyz.mcxross.flare.venue.model.PredictionOutcomeSide
import xyz.mcxross.flare.venue.model.PredictionPosition

/**
 * [PredictionsRepository] implementation backed by Jupiter Prediction API (`/prediction/v1`).
 *
 * All order/close/claim transactions returned by the API are locally validated, pre-simulated via
 * Solana RPC (with strict SOL drop bounds), and signed with [JupiterWalletRepository] before
 * single-shot submission.
 */
internal class JupiterPredictionsRepository(
  private val client: JupiterClient,
  private val executor: JupiterSolanaExecutor,
  private val preferences: AppPreferences,
  private val feedCache: PredictionFeedDao? = null,
  private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : PredictionsRepository {
  private val mutableCatalog = MutableStateFlow(PredictionCatalogSnapshot())
  private val mutableAccount = MutableStateFlow(PredictionAccountSnapshot())

  override val catalog: StateFlow<PredictionCatalogSnapshot> = mutableCatalog.asStateFlow()
  override val account: StateFlow<PredictionAccountSnapshot> = mutableAccount.asStateFlow()

  override suspend fun refreshEvents(category: PredictionCategory, query: String) {
    val cacheKey = feedKey(category, query)
    if (cacheKey != null && mutableCatalog.value.events.isEmpty()) restoreFeed(cacheKey, category)
    mutableCatalog.update {
      it.copy(loading = true, error = null, category = category, query = query)
    }
    runSuspendCatching {
      val response =
        if (query.isNotBlank()) client.prediction.searchEvents(query.trim())
        else client.prediction.events(category = category.wireTag)
      if (cacheKey != null) saveFeed(cacheKey, response)
      response.data.map { it.toDomain() }
    }
      .onSuccess { events ->
        mutableCatalog.value =
          PredictionCatalogSnapshot(
            events = events,
            category = category,
            query = query,
            loading = false,
            error = null,
            stale = false,
          )
      }
      .onFailure { err ->
        mutableCatalog.update {
          it.copy(
            loading = false,
            stale = true,
            error = err.message ?: "Unable to load prediction markets",
          )
        }
      }
  }

  /** Only the unfiltered feed is kept; searches and categories are fetched fresh. */
  private fun feedKey(category: PredictionCategory, query: String): String? =
    if (feedCache != null && query.isBlank() && category == PredictionCategory.ALL) "all" else null

  /** Shows the last feed at once, marked stale, while a fresh one loads. */
  private suspend fun restoreFeed(key: String, category: PredictionCategory) {
    val saved = runSuspendCatching { feedCache?.feed(key) }.getOrNull() ?: return
    if (nowMs() - saved.updatedAtMs > FEED_MAX_AGE_MS) return
    val events =
      runCatching {
        JupiterClient.DefaultJson.decodeFromString(
            PredictionEventsResponse.serializer(),
            saved.payloadJson,
          )
          .data
          .map { it.toDomain() }
      }
        .getOrNull() ?: return
    mutableCatalog.update {
      if (it.events.isNotEmpty()) it
      else it.copy(events = events, category = category, query = "", stale = true)
    }
  }

  private suspend fun saveFeed(key: String, response: PredictionEventsResponse) {
    val json =
      JupiterClient.DefaultJson.encodeToString(PredictionEventsResponse.serializer(), response)
    runSuspendCatching { feedCache?.upsert(PredictionFeedEntity(key, json, nowMs())) }
  }

  override suspend fun loadEventDetail(eventId: String): PredictionEvent =
    client.prediction.event(eventId).toDomain()

  override suspend fun loadOrderbook(marketId: String): PredictionOrderbook =
    client.prediction.orderbook(marketId).toDomain(marketId)

  override suspend fun refreshPositions() {
    val owner = preferences.values.first().ownerAddress ?: return
    mutableAccount.update { it.copy(loading = true, error = null) }
    runSuspendCatching { client.prediction.positions(owner).data.map { it.toDomain() } }
      .onSuccess { positions ->
        mutableAccount.update {
          it.copy(positions = positions, loading = false, error = null, stale = false)
        }
      }
      .onFailure { err ->
        mutableAccount.update {
          it.copy(
            loading = false,
            stale = true,
            error = err.message ?: "Unable to refresh prediction positions",
          )
        }
      }
  }

  override suspend fun refreshHistory() {
    val owner = preferences.values.first().ownerAddress ?: return
    runSuspendCatching { client.prediction.history(owner).data.map { it.toDomain() } }
      .onSuccess { history -> mutableAccount.update { it.copy(history = history, error = null) } }
      .onFailure { err ->
        mutableAccount.update { it.copy(error = err.message ?: "Prediction history unavailable") }
      }
  }

  override suspend fun placeOrder(
    request: PredictionOrderRequest,
    prompt: VaultPrompt,
  ): PredictionOrderReceipt {
    val owner =
      preferences.values.first().ownerAddress?.let(SolanaAddress::parse)
        ?: throw IllegalStateException("Connect a Solana wallet first.")
    val stakeUsd = request.stakeUsd ?: 0.0
    if (request.isBuy) {
      require(stakeUsd >= MIN_BUY_STAKE_USD) { "Minimum prediction buy order is $5.00." }
    }
    val depositNative = (stakeUsd * MICROS_PER_USD).roundToLong().coerceAtLeast(1L).toString()
    val priceMicros =
      request.limitPriceUsd?.let {
        (it.coerceIn(0.01, 0.99) * MICROS_PER_USD).roundToLong().toString()
      }

    val response =
      client.prediction.createOrder(
        PredictionCreateOrderRequest(
          ownerPubkey = owner.base58,
          depositAmount = depositNative,
          depositMint = SolanaProgramIds.USDC_MINT,
          marketId = request.marketId,
          isYes = request.side == PredictionOutcomeSide.YES,
          isBuy = request.isBuy,
          maxBuyPriceUsd = if (request.isBuy) priceMicros else null,
          minSellPriceUsd = if (!request.isBuy) priceMicros else null,
          contracts = request.contracts?.roundToLong()?.takeIf { it > 0L }?.toString(),
          positionPubkey = request.positionId,
        ),
      )

    val unsignedTx =
      response.transaction?.takeIf { it.isNotBlank() }
        ?: throw IllegalStateException(
          "Jupiter Prediction API did not return a signable transaction",
        )

    val executed =
      executor.inspectSimulateSignAndSend(
        txBase64 = unsignedTx,
        expectedSigner = owner,
        allowedProgramIds = JupiterProgramIds.JUPITER_SPOT_PROGRAMS,
        prompt = prompt,
        allowUnknownJupiterPrograms = true,
        maxSolLamportsDrop = MAX_PREDICTION_SOL_OUTFLOW_LAMPORTS,
      )

    val estimate = response.order
    return PredictionOrderReceipt(
      orderId = estimate?.orderPubkey ?: response.externalOrderId ?: executed.signature,
      marketId = request.marketId,
      side = request.side,
      isBuy = request.isBuy,
      estimatedContracts = estimate?.contracts?.toDoubleOrNull() ?: request.contracts ?: 0.0,
      orderCostUsd = microStringToUsd(estimate?.orderCostUsd) ?: stakeUsd,
      estimatedFeeUsd = microStringToUsd(estimate?.estimatedTotalFeeUsd) ?: 0.0,
      txSignature = executed.signature,
      status = if (executed.confirmed) "confirmed" else "submitted",
    )
  }

  override suspend fun closePosition(
    positionId: String,
    minSellPriceUsd: Double?,
    prompt: VaultPrompt,
  ): PredictionOrderReceipt {
    val owner =
      preferences.values.first().ownerAddress?.let(SolanaAddress::parse)
        ?: throw IllegalStateException("Connect a Solana wallet first.")
    val existing = mutableAccount.value.positions.firstOrNull { it.positionId == positionId }
    val minPriceMicros = minSellPriceUsd?.let {
      (it.coerceIn(0.01, 0.99) * MICROS_PER_USD).roundToLong().toString()
    }

    val response =
      client.prediction.closePosition(
        positionPubkey = positionId,
        request =
          PredictionClosePositionRequest(
            ownerPubkey = owner.base58,
            minSellPriceUsd = minPriceMicros,
          ),
      )

    val unsignedTx =
      response.transaction?.takeIf { it.isNotBlank() }
        ?: throw IllegalStateException("Unable to close prediction position: missing transaction")

    val executed =
      executor.inspectSimulateSignAndSend(
        txBase64 = unsignedTx,
        expectedSigner = owner,
        allowedProgramIds = JupiterProgramIds.JUPITER_SPOT_PROGRAMS,
        prompt = prompt,
        allowUnknownJupiterPrograms = true,
        maxSolLamportsDrop = MAX_PREDICTION_SOL_OUTFLOW_LAMPORTS,
      )

    val estimate = response.order
    return PredictionOrderReceipt(
      orderId = estimate?.orderPubkey ?: positionId,
      marketId = existing?.marketId ?: estimate?.marketId.orEmpty(),
      side = existing?.side ?: PredictionOutcomeSide.YES,
      isBuy = false,
      estimatedContracts = estimate?.contracts?.toDoubleOrNull() ?: existing?.contracts ?: 0.0,
      orderCostUsd = microStringToUsd(estimate?.orderCostUsd) ?: existing?.valueUsd ?: 0.0,
      estimatedFeeUsd = microStringToUsd(estimate?.estimatedTotalFeeUsd) ?: 0.0,
      txSignature = executed.signature,
      status = if (executed.confirmed) "sold" else "submitted",
    )
  }

  override suspend fun claimPosition(
    positionId: String,
    prompt: VaultPrompt,
  ): PredictionOrderReceipt {
    val owner =
      preferences.values.first().ownerAddress?.let(SolanaAddress::parse)
        ?: throw IllegalStateException("Connect a Solana wallet first.")
    val existing = mutableAccount.value.positions.firstOrNull { it.positionId == positionId }
    val response = client.prediction.claimPosition(positionId)

    val executed =
      executor.inspectSimulateSignAndSend(
        txBase64 = response.transaction,
        expectedSigner = owner,
        allowedProgramIds = JupiterProgramIds.JUPITER_SPOT_PROGRAMS,
        prompt = prompt,
        allowUnknownJupiterPrograms = true,
        maxSolLamportsDrop = MAX_PREDICTION_SOL_OUTFLOW_LAMPORTS,
      )

    return PredictionOrderReceipt(
      orderId = positionId,
      marketId = existing?.marketId.orEmpty(),
      side = existing?.side ?: PredictionOutcomeSide.YES,
      isBuy = false,
      estimatedContracts = existing?.contracts ?: 0.0,
      orderCostUsd = microStringToUsd(response.payoutUsd) ?: existing?.payoutUsd ?: 0.0,
      estimatedFeeUsd = 0.0,
      txSignature = executed.signature,
      status = if (executed.confirmed) "claimed" else "submitted",
    )
  }

  private fun PredictionEventDto.toDomain(): PredictionEvent =
    PredictionEvent(
      eventId = eventId,
      title = metadata.title,
      subtitle = metadata.subtitle,
      category = PredictionCategory.fromTag(category),
      imageUrl = metadata.imageUrl,
      isLive = isLive || metadata.isLive,
      volumeUsd = microStringToUsd(volumeUsd) ?: 0.0,
      tvlUsd = tvlDollars?.toDoubleOrNull() ?: 0.0,
      beginAt = beginAt,
      markets = markets.map { it.toDomain() },
    )

  private fun PredictionMarketDto.toDomain(): PredictionMarketOption {
    val yesBuy = microToUsd(pricing?.buyYesPriceUsd) ?: 0.5
    val noBuy = microToUsd(pricing?.buyNoPriceUsd) ?: (1.0 - yesBuy).coerceIn(0.0, 1.0)
    val yesSell = microToUsd(pricing?.sellYesPriceUsd) ?: yesBuy
    val noSell = microToUsd(pricing?.sellNoPriceUsd) ?: noBuy
    val resolvedStatus =
      when (status.lowercase()) {
        "open",
        "active" -> PredictionMarketStatus.OPEN
        "closed" ->
          when (result?.lowercase()) {
            "yes" -> PredictionMarketStatus.RESOLVED_YES
            "no" -> PredictionMarketStatus.RESOLVED_NO
            else -> PredictionMarketStatus.CLOSED
          }
        "cancelled",
        "canceled" -> PredictionMarketStatus.CANCELLED
        else -> PredictionMarketStatus.OPEN
      }
    return PredictionMarketOption(
      marketId = marketId,
      title = title?.takeIf { it.isNotBlank() } ?: metadata?.title ?: marketId,
      subtitle = metadata?.subtitle,
      outcomeLabel = metadata?.outcomeLabel,
      status = resolvedStatus,
      yesPriceUsd = yesBuy,
      noPriceUsd = noBuy,
      sellYesPriceUsd = yesSell,
      sellNoPriceUsd = noSell,
      volumeUsd = pricing?.volume ?: 0.0,
      liquidityUsd = pricing?.liquidityDollars ?: 0.0,
      closeTimeMs = (closeTime ?: metadata?.closeTime)?.let { it * 1_000L },
      rulesPrimary = rulesPrimary?.takeIf { it.isNotBlank() } ?: metadata?.rulesPrimary,
      rulesSecondary = rulesSecondary?.takeIf { it.isNotBlank() } ?: metadata?.rulesSecondary,
      imageUrl = imageUrl?.takeIf { it.isNotBlank() },
    )
  }

  private fun PredictionOrderbookDto.toDomain(marketId: String): PredictionOrderbook =
    PredictionOrderbook(
      marketId = marketId,
      yesLevels = yes.toOrderbookLevels(),
      noLevels = no.toOrderbookLevels(),
    )

  private fun List<List<Double>>.toOrderbookLevels(): List<PredictionOrderbookLevel> {
    val totalsByPrice = linkedMapOf<Double, Long>()
    for (entry in this) {
      val rawPrice = entry.getOrNull(0) ?: continue
      val rawSize = entry.getOrNull(1) ?: continue
      val priceUsd = normalizeOrderbookPrice(rawPrice.roundToLong())
      val contracts = rawSize.roundToLong()
      if (priceUsd <= 0.0 || contracts <= 0L) continue
      totalsByPrice[priceUsd] = (totalsByPrice[priceUsd] ?: 0L) + contracts
    }
    return totalsByPrice.entries
      .sortedByDescending { it.key }
      .map { (priceUsd, contracts) ->
        PredictionOrderbookLevel(priceUsd = priceUsd, contracts = contracts)
      }
  }

  private fun PredictionPositionDto.toDomain(): PredictionPosition {
    val contractsDouble = contracts.toDoubleOrNull() ?: 0.0
    val cost = microStringToUsd(costBasisUsd) ?: 0.0
    val value =
      microStringToUsd(valueUsd) ?: (contractsDouble * (microStringToUsd(markPriceUsd) ?: 0.0))
    val pnl = microStringToUsd(pnlUsd) ?: (value - cost)
    return PredictionPosition(
      positionId = pubkey,
      marketId = marketId,
      eventId = eventId,
      eventTitle = eventMetadata?.title ?: marketMetadata?.title ?: marketId,
      marketTitle = marketMetadata?.title ?: marketId,
      side = if (isYes) PredictionOutcomeSide.YES else PredictionOutcomeSide.NO,
      contracts = contractsDouble,
      avgPriceUsd = microStringToUsd(avgPriceUsd) ?: 0.0,
      markPriceUsd = microStringToUsd(markPriceUsd) ?: microStringToUsd(sellPriceUsd) ?: 0.0,
      costBasisUsd = cost,
      valueUsd = value,
      pnlUsd = pnl,
      pnlPercent = pnlUsdPercent ?: 0.0,
      feesPaidUsd = microStringToUsd(feesPaidUsd) ?: 0.0,
      claimable = claimable,
      claimed = claimed,
      payoutUsd = microStringToUsd(payoutUsd) ?: 0.0,
      isResolved = claimable || claimed || marketMetadata?.status?.lowercase() == "closed",
    )
  }

  private fun PredictionHistoryEventDto.toDomain(): PredictionActivityItem {
    val kind =
      when (eventType.lowercase()) {
        "order_filled",
        "buy",
        "open" -> PredictionActivityKind.BUY
        "sell",
        "position_closed",
        "close" -> PredictionActivityKind.SELL
        "claim",
        "payout_claimed" -> PredictionActivityKind.CLAIM
        else -> PredictionActivityKind.PAYOUT
      }
    return PredictionActivityItem(
      id = id,
      kind = kind,
      timestampMs = if (timestamp in 1..9_999_999_999L) timestamp * 1_000L else timestamp,
      marketId = marketId,
      eventTitle = eventTitle ?: marketTitle ?: marketId,
      marketTitle = marketTitle ?: marketId,
      side = if (isYes) PredictionOutcomeSide.YES else PredictionOutcomeSide.NO,
      contracts = contracts.toDoubleOrNull() ?: 0.0,
      priceUsd = microStringToUsd(priceUsd) ?: 0.0,
      amountUsd = microStringToUsd(amountUsd) ?: 0.0,
      feeUsd = microStringToUsd(feeUsd) ?: 0.0,
      realizedPnlUsd = realizedPnlUsd?.let(::microStringToUsd),
      txSignature = signature,
    )
  }

  private companion object {
    const val MICROS_PER_USD: Double = 1_000_000.0
    const val MIN_BUY_STAKE_USD: Double = 5.0
    // Cap SOL balance drop per Prediction tx (covers priority fees + ATA rent) while blocking
    // drains.
    const val MAX_PREDICTION_SOL_OUTFLOW_LAMPORTS: Long = 50_000_000L

    fun microToUsd(micro: Long?): Double? = micro?.let {
      (it.toDouble() / MICROS_PER_USD).coerceIn(0.0, 1.0)
    }

    fun microStringToUsd(raw: String?): Double? = raw?.toDoubleOrNull()?.let { it / MICROS_PER_USD }

    fun normalizeDollarsOrMicros(value: Double): Double =
      if (value > 1_000_000_000.0) value / MICROS_PER_USD else value

    fun normalizeOrderbookPrice(rawPrice: Long): Double =
      if (rawPrice <= 100L) (rawPrice.toDouble() / 100.0).coerceIn(0.0, 1.0)
      else (rawPrice.toDouble() / MICROS_PER_USD).coerceIn(0.0, 1.0)
  }
}

/** A saved feed older than this is skipped: its events may well have closed. */
private const val FEED_MAX_AGE_MS = 24 * 60 * 60 * 1_000L
