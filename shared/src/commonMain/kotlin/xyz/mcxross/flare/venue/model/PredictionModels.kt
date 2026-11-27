package xyz.mcxross.flare.venue.model

import androidx.compose.runtime.Immutable
import kotlin.math.roundToInt

enum class PredictionCategory(val wireTag: String, val label: String) {
  ALL("all", "All"),
  CRYPTO("crypto", "Crypto"),
  POLITICS("politics", "Politics"),
  SPORTS("sports", "Sports"),
  ECONOMICS("economics", "Economics"),
  TECH("tech", "Tech"),
  CULTURE("culture", "Culture"),
  OTHER("other", "Other");

  companion object {
    val Browsable: List<PredictionCategory> =
      listOf(ALL, CRYPTO, POLITICS, SPORTS, ECONOMICS, TECH, CULTURE)

    fun fromTag(raw: String?): PredictionCategory {
      val clean = raw?.trim()?.lowercase().orEmpty()
      if (clean.isEmpty()) return ALL
      return entries.firstOrNull { it.wireTag == clean } ?: OTHER
    }
  }
}

enum class PredictionOutcomeSide(val label: String) {
  YES("YES"),
  NO("NO"),
}

enum class PredictionMarketStatus {
  OPEN,
  CLOSED,
  RESOLVED_YES,
  RESOLVED_NO,
  CANCELLED,
}

enum class PredictionActivityKind(val label: String) {
  BUY("Bought"),
  SELL("Sold"),
  CLAIM("Claimed"),
  PAYOUT("Settled"),
}

@Immutable
data class PredictionMarketOption(
  val marketId: String,
  val title: String,
  val subtitle: String? = null,
  val outcomeLabel: String? = null,
  val status: PredictionMarketStatus = PredictionMarketStatus.OPEN,
  /** Probability/share price in USD on `[0.0, 1.0]` for buying Yes (`$0.62` = 62¢). */
  val yesPriceUsd: Double = 0.5,
  /** Probability/share price in USD on `[0.0, 1.0]` for buying No (`$0.38` = 38¢). */
  val noPriceUsd: Double = 0.5,
  val sellYesPriceUsd: Double = yesPriceUsd,
  val sellNoPriceUsd: Double = noPriceUsd,
  val volumeUsd: Double = 0.0,
  val liquidityUsd: Double = 0.0,
  val closeTimeMs: Long? = null,
  val rulesPrimary: String? = null,
  val rulesSecondary: String? = null,
) {
  val yesPercent: Int
    get() = (yesPriceUsd.coerceIn(0.0, 1.0) * 100.0).roundToInt()

  val noPercent: Int
    get() = (noPriceUsd.coerceIn(0.0, 1.0) * 100.0).roundToInt()
}

@Immutable
data class PredictionEvent(
  val eventId: String,
  val title: String,
  val subtitle: String? = null,
  val category: PredictionCategory = PredictionCategory.OTHER,
  val imageUrl: String? = null,
  val isLive: Boolean = false,
  val volumeUsd: Double = 0.0,
  val tvlUsd: Double = 0.0,
  val beginAt: String? = null,
  val markets: List<PredictionMarketOption> = emptyList(),
) {
  val primaryMarket: PredictionMarketOption?
    get() = markets.firstOrNull()
}

@Immutable
data class PredictionOrderbookLevel(
  val priceUsd: Double,
  val contracts: Long,
)

@Immutable
data class PredictionOrderbook(
  val marketId: String,
  val yesLevels: List<PredictionOrderbookLevel> = emptyList(),
  val noLevels: List<PredictionOrderbookLevel> = emptyList(),
)

@Immutable
data class PredictionOrderRequest(
  val marketId: String,
  val eventId: String,
  val side: PredictionOutcomeSide,
  val isBuy: Boolean,
  val stakeUsd: Double? = null,
  val contracts: Double? = null,
  val limitPriceUsd: Double? = null,
  val positionId: String? = null,
)

@Immutable
data class PredictionOrderReceipt(
  val orderId: String,
  val marketId: String,
  val side: PredictionOutcomeSide,
  val isBuy: Boolean,
  val estimatedContracts: Double,
  val orderCostUsd: Double,
  val estimatedFeeUsd: Double,
  val txSignature: String? = null,
  val status: String = "submitted",
)

@Immutable
data class PredictionPosition(
  val positionId: String,
  val marketId: String,
  val eventId: String? = null,
  val eventTitle: String,
  val marketTitle: String,
  val side: PredictionOutcomeSide,
  val contracts: Double,
  val avgPriceUsd: Double,
  val markPriceUsd: Double,
  val costBasisUsd: Double,
  val valueUsd: Double,
  val pnlUsd: Double,
  val pnlPercent: Double,
  val feesPaidUsd: Double = 0.0,
  val claimable: Boolean = false,
  val claimed: Boolean = false,
  val payoutUsd: Double = 0.0,
  val isResolved: Boolean = false,
)

@Immutable
data class PredictionActivityItem(
  val id: String,
  val kind: PredictionActivityKind,
  val timestampMs: Long,
  val marketId: String,
  val eventTitle: String,
  val marketTitle: String,
  val side: PredictionOutcomeSide,
  val contracts: Double,
  val priceUsd: Double,
  val amountUsd: Double,
  val feeUsd: Double = 0.0,
  val realizedPnlUsd: Double? = null,
  val txSignature: String? = null,
)

fun formatPredictionCents(priceUsd: Double): String {
  val cents = (priceUsd.coerceIn(0.0, 1.0) * 100.0).roundToInt()
  return "${cents}¢"
}

fun formatCompactUsd(amount: Double): String =
  when {
    amount >= 1_000_000_000.0 -> {
      val v = ((amount / 1_000_000_000.0) * 10.0).roundToInt() / 10.0
      "$${v}B"
    }
    amount >= 1_000_000.0 -> {
      val v = ((amount / 1_000_000.0) * 10.0).roundToInt() / 10.0
      "$${v}M"
    }
    amount >= 1_000.0 -> {
      val v = ((amount / 1_000.0) * 10.0).roundToInt() / 10.0
      "$${v}K"
    }
    else -> "$${amount.roundToInt()}"
  }
