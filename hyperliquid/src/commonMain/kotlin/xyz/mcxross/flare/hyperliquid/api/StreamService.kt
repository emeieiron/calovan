package xyz.mcxross.flare.hyperliquid.api

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import xyz.mcxross.flare.hyperliquid.HyperliquidConfig

sealed interface StreamEvent {
  /** Subscriptions were sent on a new connection; snapshots follow, so state can be rebuilt. */
  data class Connected(val subscriptions: Set<Subscription>) : StreamEvent

  data class Message(val channel: String, val data: StreamData) : StreamEvent

  /** Hyperliquid refused a request on this connection. */
  data class Rejected(val reason: String) : StreamEvent

  data class Disconnected(val reason: String?) : StreamEvent
}

interface StreamService {
  /**
   * Subscribes on the shared connection and reconnects with backoff until collection stops.
   * Hyperliquid has no sequence numbers: after [StreamEvent.Connected], callers re-read state over
   * REST or rely on the snapshot the user streams send first.
   */
  fun subscribe(subscriptions: Set<Subscription>): Flow<StreamEvent>

  fun setEnabled(enabled: Boolean) {}

  fun close() {}
}

internal interface HyperliquidStreamSocket {
  suspend fun send(message: String)

  suspend fun receive(): String?
}

internal fun interface HyperliquidStreamTransport {
  suspend fun connect(block: suspend HyperliquidStreamSocket.() -> Unit)
}

private class KtorHyperliquidStreamTransport(
  private val client: HttpClient,
  private val config: HyperliquidConfig,
) : HyperliquidStreamTransport {
  override suspend fun connect(block: suspend HyperliquidStreamSocket.() -> Unit) {
    val session =
      withTimeout(HANDSHAKE_TIMEOUT_MS) {
        client.webSocketSession(urlString = config.webSocketUrl)
      }
    try {
      block(
        object : HyperliquidStreamSocket {
          override suspend fun send(message: String) = session.send(message)

          override suspend fun receive(): String? {
            for (frame in session.incoming) if (frame is Frame.Text) return frame.readText()
            return null
          }
        },
      )
    } finally {
      withContext(NonCancellable) { runCatching { session.close() } }
    }
  }

  private companion object {
    const val HANDSHAKE_TIMEOUT_MS = 15_000L
  }
}

internal class DefaultStreamService(
  client: HttpClient,
  config: HyperliquidConfig,
  private val json: Json,
  private val pingIntervalMs: Long = PING_INTERVAL_MS,
  private val transport: HyperliquidStreamTransport =
    KtorHyperliquidStreamTransport(client, config),
  parentScope: CoroutineScope? = null,
) : StreamService {
  private val parentContext = parentScope?.coroutineContext ?: client.coroutineContext
  private val serviceJob = SupervisorJob()
  private val scope = CoroutineScope(parentContext + serviceJob)
  private val activeConnection = MutableStateFlow<Job?>(null)

  private class Subscriber(val subscriptions: Set<Subscription>) {
    val events = Channel<StreamEvent>(Channel.UNLIMITED)
    val distinctWires: Set<JsonObject> = subscriptions.mapTo(linkedSetOf()) { it.wire }
    val users: Set<String> = subscriptions.mapNotNullTo(linkedSetOf()) { it.user?.lowercase() }
    val orderUpdatesUser: String? =
      subscriptions
        .filterIsInstance<Subscription.OrderUpdates>()
        .map { it.user.lowercase() }
        .distinct()
        .singleOrNull()
    val userEventsUser: String? =
      subscriptions
        .filterIsInstance<Subscription.UserEvents>()
        .map { it.user.lowercase() }
        .distinct()
        .singleOrNull()
  }

  private sealed interface Command {
    data class Add(val subscriber: Subscriber) : Command

    data class Remove(val subscriber: Subscriber) : Command

    data object StateChanged : Command

    data class Idle(val generation: Long) : Command

    data class Opened(val generation: Long, val outgoing: Channel<String>) : Command

    data class Received(val generation: Long, val text: String) : Command

    data class Closed(val generation: Long, val reason: String) : Command
  }

  private val commands = Channel<Command>(Channel.UNLIMITED)
  private val enabled = MutableStateFlow(true)
  private val actor = scope.launch(start = CoroutineStart.UNDISPATCHED) { manageSubscriptions() }

  init {
    // Keep this service decoupled from parent structured children so HttpClient.close() does not
    // hang waiting on idle loops.
    parentContext[Job]?.invokeOnCompletion { serviceJob.cancel() }
    actor.invokeOnCompletion { serviceJob.cancel() }
  }

  override fun subscribe(subscriptions: Set<Subscription>): Flow<StreamEvent> = channelFlow {
    require(subscriptions.isNotEmpty()) { "At least one Hyperliquid subscription is required" }
    require(subscriptions.size <= MAX_SUBSCRIPTIONS) {
      "Hyperliquid permits at most $MAX_SUBSCRIPTIONS subscriptions"
    }
    require(subscriptions.mapNotNull { it.user?.lowercase() }.toSet().size <= MAX_USERS) {
      "Hyperliquid permits at most $MAX_USERS users across user subscriptions"
    }
    require(
      subscriptions
        .filterIsInstance<Subscription.OrderUpdates>()
        .map { it.user.lowercase() }
        .distinct()
        .size <= 1,
    ) {
      "Hyperliquid orderUpdates permits at most one user per connection"
    }
    require(
      subscriptions
        .filterIsInstance<Subscription.UserEvents>()
        .map { it.user.lowercase() }
        .distinct()
        .size <= 1,
    ) {
      "Hyperliquid userEvents permits at most one user per connection"
    }

    val subscriber = Subscriber(subscriptions.toSet())
    try {
      commands.send(Command.Add(subscriber))
      for (event in subscriber.events) send(event)
    } finally {
      subscriber.events.cancel()
      commands.trySend(Command.Remove(subscriber))
    }
  }

  override fun setEnabled(enabled: Boolean) {
    this.enabled.value = enabled
    if (!enabled) activeConnection.value?.cancel()
    commands.trySend(Command.StateChanged)
  }

  override fun close() {
    scope.cancel()
  }

  private suspend fun manageSubscriptions() {
    val subscribers = linkedSetOf<Subscriber>()
    val wireRefCounts = linkedMapOf<JsonObject, Int>()
    var generation = 0L
    var connection: Job? = null
    var idle: Job? = null
    var outgoing: Channel<String>? = null
    var active = enabled.value

    fun stopConnection() {
      generation++
      connection?.cancel()
      connection = null
      activeConnection.value = null
      outgoing = null
    }

    fun startConnection() {
      if (!active || subscribers.isEmpty() || connection?.isActive == true) return
      val currentGeneration = generation
      connection = scope.launch { connect(currentGeneration) }
      activeConnection.value = connection
      if (!enabled.value) connection?.cancel()
    }

    fun deliver(subscriber: Subscriber, event: StreamEvent) {
      subscriber.events.trySend(event)
    }

    fun broadcastAll(event: StreamEvent) {
      subscribers.forEach { deliver(it, event) }
    }

    fun subscriptionMessage(method: String, wire: JsonObject): String =
      json.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
          put("method", method)
          put("subscription", wire)
        },
      )

    fun activeUsers(excluding: Subscriber? = null): Set<String> =
      subscribers.flatMapTo(linkedSetOf()) { sub ->
        if (sub === excluding) emptySet() else sub.users
      }

    fun conflictingSingleUser(
      newUser: String?,
      existingUsers: (Subscriber) -> String?,
    ): Boolean =
      newUser != null && subscribers.any { existingUsers(it)?.let { u -> u != newUser } == true }

    try {
      for (command in commands) {
        if (active != enabled.value) {
          active = enabled.value
          stopConnection()
          if (active) startConnection()
          else broadcastAll(StreamEvent.Disconnected("Live data paused in background"))
        } else if (active && connection?.isCancelled == true) {
          stopConnection()
          startConnection()
        }

        when (command) {
          is Command.Add -> {
            idle?.cancel()
            val subscriber = command.subscriber
            val combinedWiresCount = (wireRefCounts.keys + subscriber.distinctWires).size
            if (combinedWiresCount > MAX_SUBSCRIPTIONS) {
              subscriber.events.close(
                IllegalArgumentException(
                  "Hyperliquid permits at most $MAX_SUBSCRIPTIONS subscriptions",
                ),
              )
              continue
            }
            val combinedUsers = activeUsers() + subscriber.users
            if (combinedUsers.size > MAX_USERS) {
              subscriber.events.close(
                IllegalArgumentException(
                  "Hyperliquid permits at most $MAX_USERS users across user subscriptions",
                ),
              )
              continue
            }
            if (
              conflictingSingleUser(subscriber.orderUpdatesUser) { it.orderUpdatesUser } ||
                conflictingSingleUser(subscriber.userEventsUser) { it.userEventsUser }
            ) {
              subscriber.events.close(
                IllegalStateException(
                  "Hyperliquid orderUpdates/userEvents cannot multiplex multiple users on one socket",
                ),
              )
              continue
            }

            subscribers += subscriber
            val addedWires = mutableListOf<JsonObject>()
            subscriber.distinctWires.forEach { wire ->
              val count = wireRefCounts[wire] ?: 0
              if (count == 0) addedWires += wire
              wireRefCounts[wire] = count + 1
            }
            if (outgoing != null) {
              addedWires.forEach { wire ->
                outgoing?.trySend(subscriptionMessage("subscribe", wire))
              }
              deliver(subscriber, StreamEvent.Connected(subscriber.subscriptions))
            }
            startConnection()
          }
          is Command.Remove -> {
            val subscriber = command.subscriber
            if (!subscribers.remove(subscriber)) continue
            val removedWires = mutableListOf<JsonObject>()
            subscriber.distinctWires.forEach { wire ->
              val next = (wireRefCounts[wire] ?: 0) - 1
              if (next <= 0) {
                wireRefCounts.remove(wire)
                removedWires += wire
              } else {
                wireRefCounts[wire] = next
              }
            }
            if (outgoing != null) {
              removedWires.forEach { wire ->
                outgoing?.trySend(subscriptionMessage("unsubscribe", wire))
              }
            }
            if (subscribers.isEmpty()) {
              val currentGeneration = generation
              idle?.cancel()
              idle = scope.launch {
                delay(IDLE_CLOSE_DELAY_MS)
                commands.send(Command.Idle(currentGeneration))
              }
            }
          }
          is Command.Idle ->
            if (command.generation == generation && subscribers.isEmpty()) stopConnection()
          is Command.Opened ->
            if (command.generation == generation && active) {
              outgoing = command.outgoing
              wireRefCounts.keys.forEach { wire ->
                command.outgoing.trySend(subscriptionMessage("subscribe", wire))
              }
              subscribers.forEach { deliver(it, StreamEvent.Connected(it.subscriptions)) }
            }
          is Command.Closed ->
            if (command.generation == generation) {
              outgoing = null
              if (subscribers.isEmpty()) {
                stopConnection()
              } else {
                broadcastAll(StreamEvent.Disconnected(command.reason))
              }
            }
          is Command.Received ->
            if (command.generation == generation && active) {
              val payload =
                runCatching { json.parseToJsonElement(command.text) as? JsonObject }.getOrNull()
                  ?: continue
              val channel = (payload["channel"] as? JsonPrimitive)?.contentOrNull ?: continue
              when (channel) {
                PONG_CHANNEL,
                SUBSCRIPTION_RESPONSE_CHANNEL -> Unit
                ERROR_CHANNEL ->
                  broadcastAll(
                    StreamEvent.Rejected(
                      (payload["data"] as? JsonPrimitive)?.contentOrNull
                        ?: "Hyperliquid rejected a request",
                    ),
                  )
                else -> {
                  val data = decodeStreamData(channel, payload["data"], json)
                  if (data is StreamData.Raw) continue
                  val event = StreamEvent.Message(channel, data)
                  subscribers.forEach { subscriber ->
                    if (subscriber.subscriptions.any { matchesMessage(it, channel, data) }) {
                      deliver(subscriber, event)
                    }
                  }
                }
              }
            }
          Command.StateChanged -> Unit
        }
      }
    } finally {
      idle?.cancel()
      stopConnection()
      subscribers.forEach { it.events.close() }
      commands.cancel()
    }
  }

  private suspend fun connect(generation: Long) {
    val backoff = StreamReconnectBackoff()
    while (currentCoroutineContext().isActive) {
      var connectedAt: TimeMark? = null
      try {
        transport.connect socket@{
          connectedAt = TimeSource.Monotonic.markNow()
          coroutineScope {
            val socket = this@socket
            val outgoing = Channel<String>(Channel.UNLIMITED)
            val writer = launch { for (message in outgoing) socket.send(message) }
            val keepAlive = launch {
              // Hyperliquid closes a connection it has not heard from for 60 seconds.
              while (isActive) {
                delay(pingIntervalMs)
                outgoing.trySend(PING_MESSAGE)
              }
            }
            try {
              commands.send(Command.Opened(generation, outgoing))
              while (true) {
                val message = socket.receive() ?: break
                commands.send(Command.Received(generation, message))
              }
            } finally {
              keepAlive.cancel()
              writer.cancel()
              outgoing.close()
            }
          }
        }
        commands.send(Command.Closed(generation, "WebSocket closed"))
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Throwable) {
        commands.send(Command.Closed(generation, error.message ?: "WebSocket closed"))
      }
      delay(backoff.nextDelay(connectedAt?.elapsedNow()?.inWholeMilliseconds ?: 0L).milliseconds)
    }
  }

  private companion object {
    const val PING_INTERVAL_MS = 30_000L
    const val IDLE_CLOSE_DELAY_MS = 2_000L
    const val MAX_SUBSCRIPTIONS = 1000
    const val MAX_USERS = 10
    const val PING_MESSAGE = """{"method":"ping"}"""
    const val PONG_CHANNEL = "pong"
    const val SUBSCRIPTION_RESPONSE_CHANNEL = "subscriptionResponse"
    const val ERROR_CHANNEL = "error"
  }
}

private fun matchesMessage(
  subscription: Subscription,
  channel: String,
  data: StreamData,
): Boolean =
  when (data) {
    is StreamData.Mids -> subscription is Subscription.AllMids
    is StreamData.Book -> subscription is Subscription.L2Book && subscription.coin == data.book.coin
    is StreamData.Trades ->
      data.trades.isNotEmpty() &&
        subscription is Subscription.Trades &&
        subscription.coin == data.trades.first().coin
    is StreamData.CandleUpdate ->
      subscription is Subscription.Candles &&
        subscription.coin == data.candle.coin &&
        subscription.interval.wireValue == data.candle.interval
    is StreamData.PerpContext ->
      subscription is Subscription.ActiveAssetContext && subscription.coin == data.coin
    is StreamData.SpotContext ->
      subscription is Subscription.ActiveAssetContext && subscription.coin == data.coin
    is StreamData.AssetData ->
      subscription is Subscription.ActiveAssetData &&
        subscription.user.equals(data.data.user, ignoreCase = true) &&
        subscription.coin == data.data.coin
    is StreamData.Clearinghouse ->
      subscription is Subscription.ClearinghouseState &&
        subscription.user.equals(data.user, ignoreCase = true)
    is StreamData.OpenOrders ->
      subscription is Subscription.OpenOrders &&
        subscription.user.equals(data.user, ignoreCase = true)
    is StreamData.SpotState ->
      subscription is Subscription.SpotState &&
        subscription.user.equals(data.user, ignoreCase = true)
    is StreamData.TwapStates ->
      subscription is Subscription.TwapStates &&
        subscription.user.equals(data.user, ignoreCase = true)
    is StreamData.OrderUpdates -> subscription is Subscription.OrderUpdates
    is StreamData.UserFills ->
      subscription is Subscription.UserFills &&
        subscription.user.equals(data.user, ignoreCase = true)
    is StreamData.UserEvent -> subscription is Subscription.UserEvents
    is StreamData.UserFundings ->
      subscription is Subscription.UserFundings &&
        subscription.user.equals(data.user, ignoreCase = true)
    is StreamData.LedgerUpdates ->
      subscription is Subscription.LedgerUpdates &&
        subscription.user.equals(data.user, ignoreCase = true)
    is StreamData.Malformed -> matchesChannel(subscription, channel)
    is StreamData.Raw -> false
  }

private fun matchesChannel(subscription: Subscription, channel: String): Boolean =
  when (subscription) {
    Subscription.AllMids -> channel == "allMids"
    is Subscription.L2Book -> channel == "l2Book"
    is Subscription.Trades -> channel == "trades"
    is Subscription.Candles -> channel == "candle"
    is Subscription.ActiveAssetContext ->
      channel == "activeAssetCtx" || channel == "activeSpotAssetCtx"
    is Subscription.ActiveAssetData -> channel == "activeAssetData"
    is Subscription.ClearinghouseState -> channel == "clearinghouseState"
    is Subscription.OpenOrders -> channel == "openOrders"
    is Subscription.SpotState -> channel == "spotState"
    is Subscription.TwapStates -> channel == "twapStates"
    is Subscription.OrderUpdates -> channel == "orderUpdates"
    is Subscription.UserFills -> channel == "userFills"
    is Subscription.UserEvents -> channel == "user"
    is Subscription.UserFundings -> channel == "userFundings"
    is Subscription.LedgerUpdates -> channel == "userNonFundingLedgerUpdates"
  }

private class StreamReconnectBackoff {
  private var attempt = 0

  fun nextDelay(connectedForMs: Long): Long {
    if (connectedForMs >= 30_000L) attempt = 0
    val base = 500L shl attempt
    attempt = (attempt + 1).coerceAtMost(6)
    return base + Random.nextLong(0L, base / 2L)
  }
}
