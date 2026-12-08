package com.calovan.app.feature.trade

import com.calovan.app.core.CalovanRuntimeConfig

data class RoomInvite(
  val roomId: String,
  val marketId: String? = null,
  val venueId: String? = null,
)

private val ROOM_CODE_REGEX = Regex("^[A-Za-z0-9_-]{4,64}$")
private val SHORT_CODE_REGEX = Regex("^[A-Za-z0-9]{6}$")
private val APP_SCHEME_REGEX = Regex("^(calovan|flare)(-[a-z0-9]+)?$")
private val VENUE_ID_REGEX = Regex("^[a-z0-9-]{2,32}$")

fun formatRoomInviteUrl(
  roomId: String,
  baseUrl: String = CalovanRuntimeConfig.DEFAULT_ROOM_BASE_URL,
  venueId: String? = null,
): String {
  val normalizedId = normalizeRoomCode(roomId) ?: roomId.trim()
  val cleanBase = baseUrl.trimEnd('/')
  val cleanVenue = venueId?.trim()?.lowercase()?.takeIf { VENUE_ID_REGEX.matches(it) }
  return if (cleanVenue != null) "$cleanBase/r/$normalizedId?venue=$cleanVenue"
  else "$cleanBase/r/$normalizedId"
}

fun parseRoomInvite(raw: String): RoomInvite? {
  val trimmed = raw.trim()
  if (trimmed.isEmpty()) return null

  if (!trimmed.contains("://")) {
    val normalized = normalizeRoomCode(trimmed) ?: return null
    return RoomInvite(roomId = normalized, marketId = null)
  }

  val schemeSeparator = trimmed.indexOf("://")
  val scheme = trimmed.substring(0, schemeSeparator).lowercase()
  val isAppScheme = APP_SCHEME_REGEX.matches(scheme)
  val isHttpScheme = scheme == "https" || scheme == "http"
  if (!isAppScheme && !isHttpScheme) return null

  val remainder = trimmed.substring(schemeSeparator + 3)
  val fragmentless = remainder.substringBefore('#')
  val queryIndex = fragmentless.indexOf('?')
  val authorityAndPath =
    if (queryIndex >= 0) fragmentless.substring(0, queryIndex) else fragmentless
  val query = if (queryIndex >= 0) fragmentless.substring(queryIndex + 1) else ""

  val slashIndex = authorityAndPath.indexOf('/')
  val authority =
    if (slashIndex >= 0) authorityAndPath.substring(0, slashIndex) else authorityAndPath
  val pathSegments =
    if (slashIndex >= 0)
      authorityAndPath.substring(slashIndex + 1).split('/').filter { it.isNotEmpty() }
    else emptyList()

  val rawRoomId =
    when {
      isAppScheme && authority.equals("room", ignoreCase = true) -> {
        if (pathSegments.size != 1) return null
        pathSegments[0]
      }
      isHttpScheme &&
        pathSegments.size == 2 &&
        (pathSegments[0].equals("r", ignoreCase = true) ||
          pathSegments[0].equals("room", ignoreCase = true)) -> pathSegments[1]
      else -> return null
    }

  val roomId = normalizeRoomCode(rawRoomId) ?: return null
  var marketId: String? = null
  var queryVenue: String? = null
  for (param in query.split('&')) {
    val eq = param.indexOf('=')
    if (eq <= 0) continue
    val key = param.substring(0, eq)
    val value = percentDecode(param.substring(eq + 1)).trim()
    when {
      key.equals("market", ignoreCase = true) && value.isNotEmpty() && value.length <= 128 ->
        if (marketId == null) marketId = value
      key.equals("venue", ignoreCase = true) && VENUE_ID_REGEX.matches(value.lowercase()) ->
        if (queryVenue == null) queryVenue = value.lowercase()
    }
  }
  val schemeVenue =
    when {
      !isAppScheme -> null
      scheme.startsWith("calovan-") ->
        scheme.removePrefix("calovan-").takeIf { VENUE_ID_REGEX.matches(it) }
      scheme.startsWith("flare-") ->
        scheme.removePrefix("flare-").takeIf { VENUE_ID_REGEX.matches(it) }
      else -> null
    }

  return RoomInvite(roomId = roomId, marketId = marketId, venueId = queryVenue ?: schemeVenue)
}

internal fun normalizeRoomCode(raw: String): String? {
  val trimmed = raw.trim()
  if (!ROOM_CODE_REGEX.matches(trimmed)) return null
  if (trimmed == "." || trimmed == "..") return null
  return if (SHORT_CODE_REGEX.matches(trimmed)) trimmed.uppercase() else trimmed
}

private fun percentDecode(value: String): String {
  val plusDecoded = value.replace('+', ' ')
  val bytes = ArrayList<Byte>(plusDecoded.length)
  var i = 0
  while (i < plusDecoded.length) {
    val c = plusDecoded[i]
    if (c == '%' && i + 2 < plusDecoded.length) {
      val hi = plusDecoded[i + 1].digitToIntOrNull(16)
      val lo = plusDecoded[i + 2].digitToIntOrNull(16)
      if (hi != null && lo != null) {
        bytes.add(((hi shl 4) or lo).toByte())
        i += 3
        continue
      }
    }
    for (b in c.toString().encodeToByteArray()) bytes.add(b)
    i++
  }
  return bytes.toByteArray().decodeToString()
}
