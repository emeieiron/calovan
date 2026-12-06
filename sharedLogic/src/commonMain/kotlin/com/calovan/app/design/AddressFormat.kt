package com.calovan.app.design

/** Addresses and hashes read the same everywhere they appear. */
fun shortAddress(address: String): String =
  if (address.length <= 18) address else address.take(10) + "…" + address.takeLast(6)
