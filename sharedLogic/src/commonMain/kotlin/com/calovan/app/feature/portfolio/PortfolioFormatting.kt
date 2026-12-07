package com.calovan.app.feature.portfolio

import com.calovan.app.core.decimalUnits
import com.calovan.app.core.toDecimalString

fun parseDecimalUnitsOrNull(raw: String, label: String, decimals: Int): ULong? =
  decimalUnits(raw, label, decimals).getOrNull()

fun formatDecimalUnits(units: ULong, decimals: Int): String = units.toDecimalString(decimals)

fun formatDecimalStringUnits(raw: String, decimals: Int): String =
  raw.toULongOrNull()?.toDecimalString(decimals).orEmpty()
