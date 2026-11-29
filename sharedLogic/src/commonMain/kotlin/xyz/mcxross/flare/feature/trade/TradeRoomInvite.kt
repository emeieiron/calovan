package xyz.mcxross.flare.feature.trade

import xyz.mcxross.flare.core.FlareRuntimeConfig

data class RoomInvite(
  val roomId: String,
  val marketId: String? = null,
)

private val ROOM_CODE_REGEX = Regex("^[A-Za-z0-9_-]{4,64}$")
private val SHORT_CODE_REGEX = Regex("^[A-Za-z0-9]{6}$")
private val FLARE_SCHEME_REGEX = Regex("^flare(-[a-z0-9]+)?$")

fun formatRoomInviteUrl(
  roomId: String,
  baseUrl: String = FlareRuntimeConfig.DEFAULT_ROOM_BASE_URL,
): String {
  val normalizedId = normalizeRoomCode(roomId) ?: roomId.trim()
  val cleanBase = baseUrl.trimEnd('/')
  return "$cleanBase/r/$normalizedId"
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
  val isFlareScheme = FLARE_SCHEME_REGEX.matches(scheme)
  val isHttpScheme = scheme == "https" || scheme == "http"
  if (!isFlareScheme && !isHttpScheme) return null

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
      isFlareScheme && authority.equals("room", ignoreCase = true) -> {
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
  val marketId =
    query.split('&').firstNotNullOfOrNull { param ->
      val eq = param.indexOf('=')
      if (eq <= 0) return@firstNotNullOfOrNull null
      val key = param.substring(0, eq)
      if (!key.equals("market", ignoreCase = true)) return@firstNotNullOfOrNull null
      percentDecode(param.substring(eq + 1)).trim().takeIf { it.isNotEmpty() && it.length <= 128 }
    }

  return RoomInvite(roomId = roomId, marketId = marketId)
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
