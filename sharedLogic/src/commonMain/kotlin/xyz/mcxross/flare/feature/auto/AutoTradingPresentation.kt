package xyz.mcxross.flare.feature.auto

import kotlin.math.abs
import kotlin.math.floor
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.strategies.AutoRisk
import xyz.mcxross.flare.strategies.AutoRunConfig

/** Pure-KMP helpers for native UI auto-trading validation and formatting. */
fun validateAutoRunConfig(config: AutoRunConfig): String? = AutoRisk.validate(config)

fun createAutoRunConfig(
  strategy: xyz.mcxross.flare.strategies.StrategyKind,
  mode: xyz.mcxross.flare.strategies.AutoRunMode,
  orderSize: String,
  maxPositionSize: String,
  maxTotalNotional: String,
  maxOrders: Int,
  durationMinutes: Int,
  cooldownSeconds: Int,
  slippageBps: Int,
  leverage: Int,
  minConfidence: Double = 0.6,
): AutoRunConfig =
  AutoRunConfig(
    strategy = strategy,
    mode = mode,
    orderSize = orderSize,
    maxPositionSize = maxPositionSize,
    maxTotalNotional = maxTotalNotional,
    maxOrders = maxOrders,
    durationMinutes = durationMinutes,
    cooldownSeconds = cooldownSeconds,
    slippageBps = slippageBps,
    leverage = leverage,
    minConfidence = minConfidence,
  )

fun totalAutoPnl(realized: String?, unrealized: String?): Double? {
  val r = realized?.toDoubleOrNull()?.takeIf(Double::isFinite)
  val u = unrealized?.toDoubleOrNull()?.takeIf(Double::isFinite)
  return if (r == null && u == null) null else (r ?: 0.0) + (u ?: 0.0)
}

fun signedAutoMoney(value: Double, quote: String): String {
  val sign =
    when {
      value > 0 -> "+"
      value < 0 -> "-"
      else -> ""
    }
  val body = formatQuantity(abs(value), 2)
  return if (quote.isBlank() || quote == "USDC") "$sign$$body" else "$sign$body $quote"
}

fun formatAutoAmount(value: String): String =
  value.toDoubleOrNull()?.let { formatQuantity(it, 2) } ?: value

fun formatLocalClock(unixMs: Long, includeSeconds: Boolean = true): String {
  val local = Instant.fromEpochMilliseconds(unixMs).toLocalDateTime(TimeZone.currentSystemDefault())
  val hh = local.hour.toString().padStart(2, '0')
  val mm = local.minute.toString().padStart(2, '0')
  if (!includeSeconds) return "$hh:$mm"
  val ss = local.second.toString().padStart(2, '0')
  return "$hh:$mm:$ss"
}

fun maxUsdcInput(balance: Double): String {
  val micros = floor(balance * 1_000_000).toLong().coerceAtLeast(0)
  val fraction = (micros % 1_000_000).toString().padStart(6, '0').trimEnd('0')
  return (micros / 1_000_000).toString() + if (fraction.isEmpty()) "" else ".$fraction"
}
