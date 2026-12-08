package com.calovan.app.feature.trade

import com.calovan.app.core.CalovanRuntimeConfig
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class RoomErrorDto(
  val message: String? = null,
)

class TradeRoomClient(
  private val http: HttpClient,
  private val wsHttp: HttpClient,
  baseUrl: String = CalovanRuntimeConfig.DEFAULT_ROOM_BASE_URL,
) {
  constructor(
    http: HttpClient,
    wsHttp: HttpClient,
    runtime: CalovanRuntimeConfig,
  ) : this(http = http, wsHttp = wsHttp, baseUrl = runtime.roomBaseUrl)

  private val baseUrl = baseUrl.trimEnd('/')

  private val wsBaseUrl =
    when {
      this.baseUrl.startsWith("https://", ignoreCase = true) ->
        "wss://" + this.baseUrl.removePrefix("https://")
      this.baseUrl.startsWith("http://", ignoreCase = true) ->
        "ws://" + this.baseUrl.removePrefix("http://")
      else -> this.baseUrl
    }

  suspend fun createRoom(request: CreateRoomRequestDto): RoomJoinResponseDto {
    val response =
      http.post("$baseUrl/rooms/v1") {
        contentType(ContentType.Application.Json)
        setBody(request)
      }
    return response.decodeOrThrow()
  }

  suspend fun peekRoom(roomId: String): RoomMetaDto {
    val cleanId = normalizeRoomCode(roomId) ?: error("Invalid room code")
    val response = http.get("$baseUrl/rooms/v1/$cleanId")
    return response.decodeOrThrow()
  }

  suspend fun joinRoom(
    roomId: String,
    request: JoinRoomRequestDto,
    existingToken: String? = null,
  ): RoomJoinResponseDto {
    val cleanId = normalizeRoomCode(roomId) ?: error("Invalid room code")
    val response =
      http.post("$baseUrl/rooms/v1/$cleanId/join") {
        contentType(ContentType.Application.Json)
        if (!existingToken.isNullOrBlank()) {
          header(HttpHeaders.Authorization, "Bearer $existingToken")
        }
        setBody(request)
      }
    return response.decodeOrThrow()
  }

  suspend fun requestVoiceToken(roomId: String, participantToken: String): RoomVoiceTokenDto {
    val cleanId = normalizeRoomCode(roomId) ?: error("Invalid room code")
    val response =
      http.post("$baseUrl/rooms/v1/$cleanId/voice") {
        header(HttpHeaders.Authorization, "Bearer $participantToken")
      }
    return response.decodeOrThrow()
  }

  suspend fun leaveRoom(roomId: String, participantToken: String) {
    val cleanId = normalizeRoomCode(roomId) ?: return
    val response =
      http.post("$baseUrl/rooms/v1/$cleanId/leave") {
        header(HttpHeaders.Authorization, "Bearer $participantToken")
      }
    if (
      !response.status.isSuccess() && response.status.value != 404 && response.status.value != 410
    ) {
      throw IllegalStateException(extractErrorMessage(response))
    }
  }

  suspend fun endRoom(roomId: String, participantToken: String) {
    val cleanId = normalizeRoomCode(roomId) ?: return
    val response =
      http.post("$baseUrl/rooms/v1/$cleanId/end") {
        header(HttpHeaders.Authorization, "Bearer $participantToken")
      }
    if (
      !response.status.isSuccess() && response.status.value != 404 && response.status.value != 410
    ) {
      throw IllegalStateException(extractErrorMessage(response))
    }
  }

  suspend fun connectSession(
    roomId: String,
    selfId: String,
    participantToken: String,
    outgoing: Flow<RoomSocketCommand>,
    onConnected: () -> Unit,
    onEvent: (RoomSocketEvent) -> Unit,
  ): RoomSessionCloseReason {
    val cleanId = normalizeRoomCode(roomId) ?: return RoomSessionCloseReason.Unauthorized
    val wsUrl = "$wsBaseUrl/rooms/v1/$cleanId/ws?token=$participantToken"
    var terminalReason = RoomSessionCloseReason.Transient
    wsHttp.webSocket(wsUrl) {
      coroutineScope {
        val sender =
          launch(start = CoroutineStart.UNDISPATCHED) {
            outgoing.collect { cmd -> send(Frame.Text(encodeRoomSocketCommand(cmd))) }
          }
        onConnected()
        val heartbeat = launch {
          while (isActive) {
            delay(WS_HEARTBEAT_INTERVAL_MS)
            send(Frame.Text("""{"type":"ping"}"""))
          }
        }
        try {
          for (frame in incoming) {
            if (frame is Frame.Text) {
              decodeRoomSocketEvent(frame.readText(), selfId)?.let(onEvent)
            }
          }
          val reason = closeReason.await()
          terminalReason =
            when (reason?.code?.toInt()) {
              4001 -> RoomSessionCloseReason.RoomEnded
              4003 -> RoomSessionCloseReason.Kicked
              1008 -> RoomSessionCloseReason.Unauthorized
              else -> RoomSessionCloseReason.Transient
            }
        } catch (cancelled: CancellationException) {
          throw cancelled
        } finally {
          sender.cancel()
          heartbeat.cancel()
        }
      }
    }
    return terminalReason
  }

  private suspend inline fun <reified T> HttpResponse.decodeOrThrow(): T {
    if (status.isSuccess()) return body()
    throw IllegalStateException(extractErrorMessage(this))
  }

  private suspend fun extractErrorMessage(response: HttpResponse): String {
    val raw = runCatching { response.bodyAsText() }.getOrNull().orEmpty()
    val parsed = runCatching { RoomJson.decodeFromString<RoomErrorDto>(raw).message }.getOrNull()
    return parsed?.takeIf { it.isNotBlank() } ?: "Room request failed (${response.status.value})"
  }

  private companion object {
    const val WS_HEARTBEAT_INTERVAL_MS = 25_000L
  }
}
