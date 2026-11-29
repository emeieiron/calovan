package xyz.mcxross.flare.feature.portfolio

import kotlin.math.abs
import kotlin.time.Clock
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import xyz.mcxross.flare.core.decimalUnits
import xyz.mcxross.flare.core.toDecimalString
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.venue.model.VaultPosition

data class StreakDayStatus(
  val dayInitial: String,
  val traded: Boolean,
)

fun parseDecimalUnitsOrNull(raw: String, label: String, decimals: Int): ULong? =
  decimalUnits(raw, label, decimals).getOrNull()

fun formatDecimalUnits(units: ULong, decimals: Int): String = units.toDecimalString(decimals)

fun formatDecimalStringUnits(raw: String, decimals: Int): String =
  raw.toULongOrNull()?.toDecimalString(decimals).orEmpty()

/** A fee rate as a percentage of notional, with a rebate shown as negative. */
fun formatFeeRatePercent(rate: Double): String =
  (if (rate < 0) "−" else "") + formatQuantity(abs(rate) * 100, 4) + "%"

/** A lockup in whole days where it is one, otherwise in hours. */
fun formatLockupDuration(seconds: Long): String =
  if (seconds % 86_400 == 0L) "${seconds / 86_400} day${if (seconds == 86_400L) "" else "s"}"
  else "${formatQuantity(seconds / 3600.0, 1)} hours"

/** Until when the stake can't be redeemed; null once it can. */
fun VaultPosition.activeLockedUntilMs(): Long? = lockedUntilMs?.takeIf {
  it > Clock.System.now().toEpochMilliseconds()
}

/** The last seven UTC days, oldest first (today is rightmost). */
fun streakLastSevenDays(qualifyingDates: Set<LocalDate>): List<StreakDayStatus> {
  val today = Clock.System.now().toLocalDateTime(TimeZone.UTC).date
  return (6 downTo 0).map { offset ->
    val day = today.minus(DatePeriod(days = offset))
    StreakDayStatus(dayInitial = day.dayOfWeek.name.take(1), traded = day in qualifyingDates)
  }
}

fun currentEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()
