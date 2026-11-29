package xyz.mcxross.flare.core

import xyz.mcxross.flare.decimals.decimalUnits as sharedDecimalUnits
import xyz.mcxross.flare.decimals.toDecimalString as sharedToDecimalString

/**
 * [value] as a whole number of 10^-[decimals] units, exactly. [field] names the input in errors, as
 * in "Take profit supports at most 2 decimal places".
 */
fun decimalUnits(value: String, field: String, decimals: Int): Result<ULong> =
  sharedDecimalUnits(value, field, decimals)

/** Whole units of 10^-[decimals] as decimal text: 1050 at 2 decimals reads "10.5". */
fun ULong.toDecimalString(decimals: Int): String = sharedToDecimalString(decimals)
