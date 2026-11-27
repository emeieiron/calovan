package xyz.mcxross.flare.venue.jupiter

import kotlinx.coroutines.flow.MutableStateFlow
import xyz.mcxross.flare.jupiter.model.GumPerpsMarketDto
import xyz.mcxross.flare.jupiter.solana.SolanaProgramIds
import xyz.mcxross.flare.venue.model.ChartTimeframe
import xyz.mcxross.flare.venue.model.Market
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.OrderBook
import xyz.mcxross.flare.venue.model.OrderCheck
import xyz.mcxross.flare.venue.model.OrderRequest
import xyz.mcxross.flare.venue.model.OrderRules
import xyz.mcxross.flare.venue.model.OrderType

internal enum class JupiterExecutionBackend {
  JLP_PERPS,
  GUM_PERPS,
  JUPITER_SPOT,
}

internal data class JupiterMarketSpec(
  val id: String,
  val symbol: String,
  val displayName: String,
  val kind: MarketKind,
  val backend: JupiterExecutionBackend,
  val baseMint: String,
  val quoteMint: String,
  val baseDecimals: Int,
  val quoteDecimals: Int,
  val priceDecimals: Int,
  val sizeDecimals: Int,
  val maxLeverage: Int,
  val category: String = "crypto",
  val chartQueryKey: String = baseMint,
  val stepSize: Double? = null,
  val tickSize: Double? = null,
) {
  fun toMarket(): Market =
    Market(
      id = id,
      symbol = symbol,
      displayName = displayName,
      kind = kind,
      category = category,
      priceDecimals = priceDecimals,
      sizeDecimals = sizeDecimals,
      maxLeverage = maxLeverage,
      isolatedOnly = backend == JupiterExecutionBackend.JLP_PERPS,
      rules = JupiterOrderRules(this),
    )
}

internal object JupiterMarketRegistry {
  const val WSOL_MINT: String = SolanaProgramIds.SOL_MINT
  const val USDC_MINT: String = SolanaProgramIds.USDC_MINT
  const val WETH_MINT: String = "7vfCXTUXx5WJV5JADk17DUJ4ksgau7utNKj4b963voxs"
  const val WBTC_MINT: String = "3NZ9JMVBmGAqocybic2c7LQCJScmgsAZ6vQqTDzcqmJh"
  const val JUP_MINT: String = "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN"
  const val JTO_MINT: String = "jtojtomepa8beP8AuQc6eXt5FriJwfFMwQx2v2f9mCL"
  const val PYTH_MINT: String = "HZ1JovNiVvGrGNiiYvEozEVgZ58xaU3RKwX8eACQBCt3"
  const val BONK_MINT: String = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
  const val WIF_MINT: String = "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm"

  val JLP_SYMBOLS: Set<String> = setOf("SOL", "BTC", "ETH")
  private val EQUITIES: Set<String> = setOf("SKHYNIX", "SNDK", "ANT", "SPCX")

  val PERPS: List<JupiterMarketSpec> =
    listOf(
      JupiterMarketSpec(
        id = "SOL-PERP",
        symbol = "SOL",
        displayName = "SOL/USD",
        kind = MarketKind.PERP,
        backend = JupiterExecutionBackend.JLP_PERPS,
        baseMint = WSOL_MINT,
        quoteMint = USDC_MINT,
        baseDecimals = 9,
        quoteDecimals = 6,
        priceDecimals = 2,
        sizeDecimals = 3,
        maxLeverage = 250,
      ),
      JupiterMarketSpec(
        id = "ETH-PERP",
        symbol = "ETH",
        displayName = "ETH/USD",
        kind = MarketKind.PERP,
        backend = JupiterExecutionBackend.JLP_PERPS,
        baseMint = WETH_MINT,
        quoteMint = USDC_MINT,
        baseDecimals = 8,
        quoteDecimals = 6,
        priceDecimals = 2,
        sizeDecimals = 4,
        maxLeverage = 250,
      ),
      JupiterMarketSpec(
        id = "BTC-PERP",
        symbol = "BTC",
        displayName = "BTC/USD",
        kind = MarketKind.PERP,
        backend = JupiterExecutionBackend.JLP_PERPS,
        baseMint = WBTC_MINT,
        quoteMint = USDC_MINT,
        baseDecimals = 8,
        quoteDecimals = 6,
        priceDecimals = 1,
        sizeDecimals = 5,
        maxLeverage = 250,
      ),
    )

  val GUM_PERPS_DEFAULTS: List<JupiterMarketSpec> =
    listOf(
      gumSpec(
        symbol = "ZEC",
        pubkey = "9pWk9ibcH33PWj9wg7qC1hqVkJnMtSwMwcA3SXfvzEav",
        maxLeverage = 50,
        tickSize = "0.01",
        stepSize = "0.001",
        category = "crypto",
      ),
      gumSpec(
        symbol = "HYPE",
        pubkey = "3f4iReP7hpp7jCgcCVxTritLLTqvNJm9y4FSLXsaaXpk",
        maxLeverage = 25,
        tickSize = "0.001",
        stepSize = "0.01",
        category = "crypto",
      ),
      gumSpec(
        symbol = "JUP",
        pubkey = "85AmsZmsou6iW88qDgvpSxi3xbxjZTWuG9CFKF2yMxVH",
        maxLeverage = 20,
        tickSize = "0.00001",
        stepSize = "0.1",
        category = "crypto",
      ),
      gumSpec(
        symbol = "SKHYNIX",
        pubkey = "BoLrFCftBY1BjtKKs7x8v1XBdRL9tNDfZ6Y6ybAJWitJ",
        maxLeverage = 20,
        tickSize = "0.01",
        stepSize = "0.01",
        category = "equity",
      ),
      gumSpec(
        symbol = "SNDK",
        pubkey = "FfYhvEvZnrrBjdUR364myneT28Cyc8gCC6CFM1sWrGG3",
        maxLeverage = 20,
        tickSize = "0.01",
        stepSize = "0.01",
        category = "equity",
      ),
      gumSpec(
        symbol = "ANT",
        pubkey = "bVNiUqUux4JvdXqwSsJrcf6ynitpa2aJgG4G796zwCV",
        maxLeverage = 20,
        tickSize = "0.01",
        stepSize = "0.01",
        category = "equity",
      ),
      gumSpec(
        symbol = "NEAR",
        pubkey = "BWPFGu67UPxh3vtD753iwerEzQsTb1mY9R5949SkwibW",
        maxLeverage = 50,
        tickSize = "0.001",
        stepSize = "0.1",
        category = "crypto",
      ),
      gumSpec(
        symbol = "SPCX",
        pubkey = "6YMTk5fL9UtGaKRBbUY2mwGUm9ntzkFPy6FpLUBiYeyQ",
        maxLeverage = 20,
        tickSize = "0.01",
        stepSize = "0.01",
        category = "equity",
      ),
      gumSpec(
        symbol = "BNB",
        pubkey = "5e6CPzSSc7xHY8vSonZtBSEoxG3sjKEzYoKnzWqDWgHC",
        maxLeverage = 50,
        tickSize = "0.01",
        stepSize = "0.01",
        category = "crypto",
      ),
    )

  private val dynamicGumPerps = MutableStateFlow(GUM_PERPS_DEFAULTS)

  val SPOT: List<JupiterMarketSpec> =
    listOf(
      JupiterMarketSpec(
        id = "SOL/USDC",
        symbol = "SOL",
        displayName = "SOL/USDC",
        kind = MarketKind.SPOT,
        backend = JupiterExecutionBackend.JUPITER_SPOT,
        baseMint = WSOL_MINT,
        quoteMint = USDC_MINT,
        baseDecimals = 9,
        quoteDecimals = 6,
        priceDecimals = 3,
        sizeDecimals = 4,
        maxLeverage = 1,
      ),
      JupiterMarketSpec(
        id = "JUP/USDC",
        symbol = "JUP",
        displayName = "JUP/USDC",
        kind = MarketKind.SPOT,
        backend = JupiterExecutionBackend.JUPITER_SPOT,
        baseMint = JUP_MINT,
        quoteMint = USDC_MINT,
        baseDecimals = 6,
        quoteDecimals = 6,
        priceDecimals = 4,
        sizeDecimals = 2,
        maxLeverage = 1,
      ),
      JupiterMarketSpec(
        id = "JTO/USDC",
        symbol = "JTO",
        displayName = "JTO/USDC",
        kind = MarketKind.SPOT,
        backend = JupiterExecutionBackend.JUPITER_SPOT,
        baseMint = JTO_MINT,
        quoteMint = USDC_MINT,
        baseDecimals = 9,
        quoteDecimals = 6,
        priceDecimals = 4,
        sizeDecimals = 2,
        maxLeverage = 1,
      ),
      JupiterMarketSpec(
        id = "PYTH/USDC",
        symbol = "PYTH",
        displayName = "PYTH/USDC",
        kind = MarketKind.SPOT,
        backend = JupiterExecutionBackend.JUPITER_SPOT,
        baseMint = PYTH_MINT,
        quoteMint = USDC_MINT,
        baseDecimals = 6,
        quoteDecimals = 6,
        priceDecimals = 4,
        sizeDecimals = 1,
        maxLeverage = 1,
      ),
      JupiterMarketSpec(
        id = "WIF/USDC",
        symbol = "WIF",
        displayName = "WIF/USDC",
        kind = MarketKind.SPOT,
        backend = JupiterExecutionBackend.JUPITER_SPOT,
        baseMint = WIF_MINT,
        quoteMint = USDC_MINT,
        baseDecimals = 6,
        quoteDecimals = 6,
        priceDecimals = 4,
        sizeDecimals = 2,
        maxLeverage = 1,
      ),
      JupiterMarketSpec(
        id = "BONK/USDC",
        symbol = "BONK",
        displayName = "BONK/USDC",
        kind = MarketKind.SPOT,
        backend = JupiterExecutionBackend.JUPITER_SPOT,
        baseMint = BONK_MINT,
        quoteMint = USDC_MINT,
        baseDecimals = 5,
        quoteDecimals = 6,
        priceDecimals = 7,
        sizeDecimals = 0,
        maxLeverage = 1,
      ),
      JupiterMarketSpec(
        id = "ETH/USDC",
        symbol = "ETH",
        displayName = "ETH/USDC",
        kind = MarketKind.SPOT,
        backend = JupiterExecutionBackend.JUPITER_SPOT,
        baseMint = WETH_MINT,
        quoteMint = USDC_MINT,
        baseDecimals = 8,
        quoteDecimals = 6,
        priceDecimals = 2,
        sizeDecimals = 4,
        maxLeverage = 1,
      ),
      JupiterMarketSpec(
        id = "BTC/USDC",
        symbol = "BTC",
        displayName = "BTC/USDC",
        kind = MarketKind.SPOT,
        backend = JupiterExecutionBackend.JUPITER_SPOT,
        baseMint = WBTC_MINT,
        quoteMint = USDC_MINT,
        baseDecimals = 8,
        quoteDecimals = 6,
        priceDecimals = 1,
        sizeDecimals = 5,
        maxLeverage = 1,
      ),
    )

  fun gumPerps(): List<JupiterMarketSpec> = dynamicGumPerps.value

  val ALL: List<JupiterMarketSpec>
    get() = PERPS + dynamicGumPerps.value + SPOT

  fun updateGumMarkets(markets: List<GumPerpsMarketDto>) {
    val existingBySym = GUM_PERPS_DEFAULTS.associateBy { it.symbol.uppercase() }
    val updated =
      markets
        .filter { dto -> !JLP_SYMBOLS.contains(dto.symbol.uppercase()) }
        .map { dto ->
          val sym = dto.symbol.uppercase()
          val seed = existingBySym[sym]
          val cat = seed?.category ?: if (sym in EQUITIES) "equity" else "crypto"
          val lev =
            dto.maxLeverage
              ?: dto.riskTiers.maxOfOrNull { it.maxLeverage }
              ?: (seed?.maxLeverage ?: 20)
          gumSpec(
            symbol = sym,
            pubkey = dto.pubkey.ifBlank { seed?.baseMint ?: sym },
            maxLeverage = lev.coerceAtLeast(1),
            tickSize = dto.tickSize,
            stepSize = dto.stepSize,
            category = cat,
          )
        }
    if (updated.isNotEmpty()) {
      dynamicGumPerps.value = updated
    }
  }

  fun findSpotByMint(mint: String): JupiterMarketSpec? = SPOT.firstOrNull { it.baseMint == mint }

  fun findByIdOrMint(marketIdOrMint: String): JupiterMarketSpec? {
    val all = ALL
    return all.firstOrNull { it.id.equals(marketIdOrMint, ignoreCase = true) }
      ?: all.firstOrNull { it.symbol.equals(marketIdOrMint, ignoreCase = true) }
      ?: all.firstOrNull { it.baseMint == marketIdOrMint }
  }

  fun symbolForMint(mint: String, perp: Boolean = false): String =
    when {
      perp ->
        (PERPS + dynamicGumPerps.value)
          .firstOrNull { it.baseMint == mint || it.symbol.equals(mint, ignoreCase = true) }
          ?.id ?: mint.take(6)
      mint == USDC_MINT -> "USDC"
      else -> SPOT.firstOrNull { it.baseMint == mint }?.symbol ?: mint.take(6)
    }

  private fun gumSpec(
    symbol: String,
    pubkey: String,
    maxLeverage: Int,
    tickSize: String,
    stepSize: String,
    category: String,
  ): JupiterMarketSpec =
    JupiterMarketSpec(
      id = "${symbol.uppercase()}-PERP",
      symbol = symbol.uppercase(),
      displayName = "${symbol.uppercase()}/USD",
      kind = MarketKind.PERP,
      backend = JupiterExecutionBackend.GUM_PERPS,
      baseMint = pubkey,
      quoteMint = USDC_MINT,
      baseDecimals = 9,
      quoteDecimals = 6,
      priceDecimals = decimalsFromStep(tickSize, fallback = 2),
      sizeDecimals = decimalsFromStep(stepSize, fallback = 2),
      maxLeverage = maxLeverage,
      category = category,
      chartQueryKey = symbol.uppercase(),
      stepSize = stepSize.toDoubleOrNull(),
      tickSize = tickSize.toDoubleOrNull(),
    )

  private fun decimalsFromStep(step: String, fallback: Int): Int {
    val trimmed = step.trim()
    val dot = trimmed.indexOf('.')
    if (dot < 0) return 0
    val frac = trimmed.substring(dot + 1).trimEnd('0')
    return frac.length.takeIf { trimmed.toDoubleOrNull() != null } ?: fallback
  }
}

internal data class JupiterOrderRules(private val spec: JupiterMarketSpec) : OrderRules {
  override val minimumSize: String? = spec.stepSize?.toString()

  override fun check(order: OrderRequest, orderBook: OrderBook?): OrderCheck {
    val errors = mutableListOf<String>()
    val sizeVal = order.size.toDoubleOrNull()
    if (sizeVal == null || !sizeVal.isFinite() || sizeVal <= 0.0) {
      errors += "Enter a valid order size"
    } else {
      val minStep = spec.stepSize
      if (minStep != null && minStep > 0.0 && sizeVal < minStep) {
        errors += "Minimum order size is $minStep"
      }
    }
    if (order.type == OrderType.TWAP) {
      errors += "TWAP orders are not supported on Jupiter"
    }
    if (order.type == OrderType.LIMIT && spec.kind == MarketKind.PERP) {
      val price = order.price?.toDoubleOrNull()
      if (price == null || !price.isFinite() || price <= 0.0) {
        errors += "Enter a valid trigger or limit price"
      }
    }
    if (order.type == OrderType.LIMIT && spec.kind == MarketKind.SPOT) {
      val price = order.price?.toDoubleOrNull()
      if (price == null || !price.isFinite() || price <= 0.0) {
        errors += "Enter a valid limit price"
      }
    }
    val refPrice =
      order.price?.toDoubleOrNull() ?: orderBook?.bids?.firstOrNull()?.price?.toDoubleOrNull()
    if (sizeVal != null && refPrice != null && sizeVal * refPrice < 5.0 && !order.reduceOnly) {
      errors += "Minimum order value is $5"
    }
    return if (errors.isEmpty()) OrderCheck.Valid(order) else OrderCheck.Invalid(errors)
  }

  override fun checkExitPrices(takeProfit: String?, stopLoss: String?): String? {
    val tp = takeProfit?.trim()?.takeIf { it.isNotEmpty() }
    val sl = stopLoss?.trim()?.takeIf { it.isNotEmpty() }
    if (tp != null && (tp.toDoubleOrNull()?.let { it.isFinite() && it > 0.0 } != true)) {
      return "Take profit: enter a valid price"
    }
    if (sl != null && (sl.toDoubleOrNull()?.let { it.isFinite() && it > 0.0 } != true)) {
      return "Stop loss: enter a valid price"
    }
    return null
  }
}

internal fun ChartTimeframe.toJupiterInterval(): String =
  when (this) {
    ChartTimeframe.ONE_MINUTE -> "1m"
    ChartTimeframe.FIVE_MINUTES -> "5m"
    ChartTimeframe.FIFTEEN_MINUTES -> "15m"
    ChartTimeframe.THIRTY_MINUTES -> "30m"
    ChartTimeframe.ONE_HOUR -> "1h"
    ChartTimeframe.TWO_HOURS -> "2h"
    ChartTimeframe.FOUR_HOURS -> "4h"
    ChartTimeframe.EIGHT_HOURS -> "8h"
    ChartTimeframe.TWELVE_HOURS -> "12h"
    ChartTimeframe.ONE_DAY -> "1d"
    ChartTimeframe.ONE_WEEK -> "1w"
    ChartTimeframe.ONE_MONTH -> "1M"
  }
