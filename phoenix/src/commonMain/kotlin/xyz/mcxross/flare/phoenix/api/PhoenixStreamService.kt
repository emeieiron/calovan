package xyz.mcxross.flare.phoenix.api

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
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import xyz.mcxross.flare.phoenix.PhoenixConfig
import xyz.mcxross.flare.phoenix.model.FlexibleLongSerializer
import xyz.mcxross.flare.phoenix.model.L2OrderbookPayload
import xyz.mcxross.flare.phoenix.model.MarketFillRecord
import xyz.mcxross.flare.phoenix.model.PhoenixCandleV2
import xyz.mcxross.flare.phoenix.model.TraderStateCapabilities
import xyz.mcxross.flare.phoenix.model.TraderStateSubaccountDelta
import xyz.mcxross.flare.phoenix.model.TraderStateSubaccountSnapshot

sealed interface PhoenixSubscription {
  val wire: JsonObject

  data object AllMids : PhoenixSubscription {
    override val wire: JsonObject = buildJsonObject { put("channel", "allMids") }
  }

  data class MarketStatsV2(val symbols: List<String>? = null) : PhoenixSubscription {
    override val wire: JsonObject = buildJsonObject {
      put("channel", "marketStatsV2")
      val list = symbols?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct()?.sorted()
      if (!list.isNullOrEmpty()) {
        put("symbols", buildJsonArray { list.forEach { add(JsonPrimitive(it)) } })
      }
    }
  }

  data class Orderbook(val symbol: String) : PhoenixSubscription {
    override val wire: JsonObject = buildJsonObject {
      put("channel", "orderbook")
      put("symbol", symbol)
    }
  }

  data class Candles(val symbol: String, val timeframe: String) : PhoenixSubscription {
    override val wire: JsonObject = buildJsonObject {
      put("channel", "candles")
      put("symbol", symbol)
      put("timeframe", timeframe)
    }
  }

  data class Fills(val symbol: String? = null) : PhoenixSubscription {
    override val wire: JsonObject = buildJsonObject {
      put("channel", "fills")
      if (!symbol.isNullOrBlank()) put("marketSymbol", symbol)
    }
  }

  data class TraderState(val authority: String, val traderPdaIndex: Int = 0) : PhoenixSubscription {
    override val wire: JsonObject = buildJsonObject {
      put("channel", "traderState")
      put("authority", authority)
      put("traderPdaIndex", traderPdaIndex)
    }
  }
}

@Serializable
data class WsMarketStatsV2Entry(
  val symbol: String,
  val displayName: String? = null,
  @Serializable(with = FlexibleLongSerializer::class) val timestamp: Long = 0L,
  val openInterest: Double = 0.0,
  val markPrice: Double = 0.0,
  val oraclePrice: Double = 0.0,
  val prevDayMarkPrice: Double = 0.0,
  val dayVolumeUsd: Double = 0.0,
  val dayVolumeBase: Double = 0.0,
  val currentFundingRate: Double = 0.0,
  val eightHourFundingRate: Double = 0.0,
  val annualizedFundingRate: Double = 0.0,
  val midPrice: Double? = null,
)

@Serializable
data class WsCandlePayload(
  val time: Long,
  val open: Double,
  val high: Double,
  val low: Double,
  val close: Double,
  val markOpen: Double? = null,
  val markHigh: Double? = null,
  val markLow: Double? = null,
  val markClose: Double? = null,
  val volume: Double = 0.0,
  val volumeQuote: Double? = null,
  val tradeCount: Int = 0,
) {
  fun toCandleV2(): PhoenixCandleV2 =
    PhoenixCandleV2(
      time = if (time < 1_000_000_000_000L) time * 1000L else time,
      open = open,
      high = high,
      low = low,
      close = close,
      markOpen = markOpen,
      markHigh = markHigh,
      markLow = markLow,
      markClose = markClose,
      volume = volume,
      volumeQuote = volumeQuote,
      tradeCount = tradeCount,
      isFinal = false,
    )
}

sealed interface PhoenixStreamData {
  data class AllMids(val mids: Map<String, Double>, val slot: Long) : PhoenixStreamData

  data class MarketStatsV2(val stats: List<WsMarketStatsV2Entry>, val slot: Long?) :
    PhoenixStreamData

  data class Orderbook(
    val symbol: String,
    val orderbook: L2OrderbookPayload,
    val slot: Long?,
  ) : PhoenixStreamData

  data class Candle(
    val symbol: String,
    val timeframe: String,
    val candle: WsCandlePayload,
  ) : PhoenixStreamData

  data class Fills(
    val symbol: String,
    val fills: List<MarketFillRecord>,
  ) : PhoenixStreamData

  data class TraderState(
    val authority: String,
    val traderPdaIndex: Int,
    val slot: Long,
    val messageType: String,
    val capabilities: TraderStateCapabilities?,
    val subaccounts: List<TraderStateSubaccountSnapshot>,
    val deltas: List<TraderStateSubaccountDelta>,
  ) : PhoenixStreamData

  data class Malformed(val channel: String, val reason: String) : PhoenixStreamData
}

sealed interface PhoenixStreamEvent {
  data class Connected(val subscriptions: Set<PhoenixSubscription>) : PhoenixStreamEvent

  data class Message(val channel: String, val data: PhoenixStreamData) : PhoenixStreamEvent

  data class Rejected(val reason: String) : PhoenixStreamEvent

  data class Disconnected(val reason: String?) : PhoenixStreamEvent
}

interface PhoenixStreamService {
  fun subscribe(subscriptions: Set<PhoenixSubscription>): Flow<PhoenixStreamEvent>

  fun setEnabled(enabled: Boolean) {}

  fun close() {}
}

internal interface PhoenixStreamSocket {
  suspend fun send(message: String)

  suspend fun receive(): String?
}

internal fun interface PhoenixStreamTransport {
  suspend fun connect(block: suspend PhoenixStreamSocket.() -> Unit)
}

private class KtorPhoenixStreamTransport(
  private val client: HttpClient,
  private val config: PhoenixConfig,
) : PhoenixStreamTransport {
  override suspend fun connect(block: suspend PhoenixStreamSocket.() -> Unit) {
    val session =
      withTimeout(HANDSHAKE_TIMEOUT_MS) {
        client.webSocketSession(urlString = config.wsUrl)
      }
    try {
      block(
        object : PhoenixStreamSocket {
          override suspend fun send(message: String) = session.send(message)

          override suspend fun receive(): String? {
            for (frame in session.incoming) {
              if (frame is Frame.Text) return frame.readText()
            }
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

internal class DefaultPhoenixStreamService(
  client: HttpClient,
  config: PhoenixConfig,
  private val json: Json = PhoenixHttpService.DefaultPhoenixJson,
  private val idleTimeoutMs: Long = IDLE_TIMEOUT_MS,
  private val transport: PhoenixStreamTransport = KtorPhoenixStreamTransport(client, config),
  parentScope: CoroutineScope? = null,
) : PhoenixStreamService {
  private val parentContext = parentScope?.coroutineContext ?: client.coroutineContext
  private val serviceJob = SupervisorJob()
  private val scope = CoroutineScope(parentContext + serviceJob)
  private val activeConnection = MutableStateFlow<Job?>(null)

  private class Subscriber(val subscriptions: Set<PhoenixSubscription>) {
    val events = Channel<PhoenixStreamEvent>(Channel.UNLIMITED)
    val distinctWires: Set<JsonObject> = subscriptions.mapTo(linkedSetOf()) { it.wire }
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
    parentContext[Job]?.invokeOnCompletion { serviceJob.cancel() }
    actor.invokeOnCompletion { serviceJob.cancel() }
  }

  override fun subscribe(subscriptions: Set<PhoenixSubscription>): Flow<PhoenixStreamEvent> =
    channelFlow {
      require(subscriptions.isNotEmpty()) { "At least one Phoenix subscription is required" }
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

    fun deliver(subscriber: Subscriber, event: PhoenixStreamEvent) {
      subscriber.events.trySend(event)
    }

    fun broadcastAll(event: PhoenixStreamEvent) {
      subscribers.forEach { deliver(it, event) }
    }

    fun envelope(type: String, wire: JsonObject): String =
      json.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
          put("type", type)
          put("subscription", wire)
        },
      )

    try {
      for (command in commands) {
        if (active != enabled.value) {
          active = enabled.value
          stopConnection()
          if (active) startConnection()
          else broadcastAll(PhoenixStreamEvent.Disconnected("Live data paused in background"))
        } else if (active && connection?.isCancelled == true) {
          stopConnection()
          startConnection()
        }

        when (command) {
          is Command.Add -> {
            idle?.cancel()
            val subscriber = command.subscriber
            subscribers += subscriber
            val addedWires = mutableListOf<JsonObject>()
            subscriber.distinctWires.forEach { wire ->
              val count = wireRefCounts[wire] ?: 0
              if (count == 0) addedWires += wire
              wireRefCounts[wire] = count + 1
            }
            if (outgoing != null) {
              addedWires.forEach { wire ->
                if (wire != HEARTBEAT_WIRE) outgoing?.trySend(envelope("subscribe", wire))
              }
              deliver(subscriber, PhoenixStreamEvent.Connected(subscriber.subscriptions))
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
                if (wire != HEARTBEAT_WIRE) outgoing?.trySend(envelope("unsubscribe", wire))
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
              // Always keep `allMids` subscribed as the Phoenix liveness heartbeat (per
              // WsClient.ts).
              command.outgoing.trySend(envelope("subscribe", HEARTBEAT_WIRE))
              wireRefCounts.keys.forEach { wire ->
                if (wire != HEARTBEAT_WIRE) {
                  command.outgoing.trySend(envelope("subscribe", wire))
                }
              }
              subscribers.forEach { deliver(it, PhoenixStreamEvent.Connected(it.subscriptions)) }
            }
          is Command.Closed ->
            if (command.generation == generation) {
              outgoing = null
              if (subscribers.isEmpty()) stopConnection()
              else broadcastAll(PhoenixStreamEvent.Disconnected(command.reason))
            }
          is Command.Received ->
            if (command.generation == generation && active) {
              val payload =
                runCatching { json.parseToJsonElement(command.text) as? JsonObject }.getOrNull()
                  ?: continue
              val channel = (payload["channel"] as? JsonPrimitive)?.contentOrNull ?: continue
              when (channel) {
                "subscriptionResponse",
                "subscribed",
                "unsubscribed",
                "pong" -> Unit
                "error" -> {
                  val reason =
                    (payload["error"] as? JsonPrimitive)?.contentOrNull
                      ?: (payload["message"] as? JsonPrimitive)?.contentOrNull
                      ?: "Phoenix stream rejected request"
                  broadcastAll(PhoenixStreamEvent.Rejected(reason))
                }
                else -> {
                  val decoded = decodePhoenixStreamData(channel, payload, json) ?: continue
                  val event = PhoenixStreamEvent.Message(channel, decoded)
                  subscribers.forEach { subscriber ->
                    if (subscriber.subscriptions.any { matchesMessage(it, channel, decoded) }) {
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
    val backoff = PhoenixReconnectBackoff()
    while (currentCoroutineContext().isActive) {
      var connectedAt: TimeMark? = null
      try {
        transport.connect socket@{
          connectedAt = TimeSource.Monotonic.markNow()
          coroutineScope {
            val socket = this@socket
            val outgoing = Channel<String>(Channel.UNLIMITED)
            val writer = launch { for (msg in outgoing) socket.send(msg) }
            try {
              commands.send(Command.Opened(generation, outgoing))
              while (true) {
                val message =
                  if (idleTimeoutMs > 0L) {
                    withTimeout(idleTimeoutMs) { socket.receive() }
                  } else {
                    socket.receive()
                  }
                if (message == null) break
                commands.send(Command.Received(generation, message))
              }
            } finally {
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
    const val IDLE_TIMEOUT_MS = 90_000L
    const val IDLE_CLOSE_DELAY_MS = 2_000L
    val HEARTBEAT_WIRE: JsonObject = PhoenixSubscription.AllMids.wire
  }
}

internal fun decodePhoenixStreamData(
  channel: String,
  payload: JsonObject,
  json: Json,
): PhoenixStreamData? =
  try {
    when (channel) {
      "allMids" -> {
        val midsObj =
          payload["mids"] as? JsonObject
            ?: return PhoenixStreamData.Malformed(channel, "missing mids")
        val mids = buildMap {
          for ((k, v) in midsObj) {
            val price = (v as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: continue
            put(k, price)
          }
        }
        val slot = (payload["slot"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L
        PhoenixStreamData.AllMids(mids = mids, slot = slot)
      }
      "marketStatsV2" -> {
        val statsArr =
          payload["stats"] as? JsonArray
            ?: return PhoenixStreamData.Malformed(channel, "missing stats")
        val entries = statsArr.map { json.decodeFromJsonElement<WsMarketStatsV2Entry>(it) }
        val slot = (payload["slot"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
        PhoenixStreamData.MarketStatsV2(stats = entries, slot = slot)
      }
      "orderbook" -> {
        val symbol =
          (payload["symbol"] as? JsonPrimitive)?.contentOrNull
            ?: return PhoenixStreamData.Malformed(channel, "missing symbol")
        val bookElem =
          payload["orderbook"] ?: return PhoenixStreamData.Malformed(channel, "missing orderbook")
        val book = json.decodeFromJsonElement<L2OrderbookPayload>(bookElem)
        val slot = (payload["slot"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
        PhoenixStreamData.Orderbook(symbol = symbol, orderbook = book, slot = slot)
      }
      "candle" -> {
        val symbol =
          (payload["symbol"] as? JsonPrimitive)?.contentOrNull
            ?: return PhoenixStreamData.Malformed(channel, "missing symbol")
        val timeframe =
          (payload["timeframe"] as? JsonPrimitive)?.contentOrNull
            ?: return PhoenixStreamData.Malformed(channel, "missing timeframe")
        val candleElem =
          payload["candle"] ?: return PhoenixStreamData.Malformed(channel, "missing candle")
        val candle = json.decodeFromJsonElement<WsCandlePayload>(candleElem)
        PhoenixStreamData.Candle(symbol = symbol, timeframe = timeframe, candle = candle)
      }
      "fills" -> {
        val symbol = (payload["symbol"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val fillsArr =
          payload["fills"] as? JsonArray
            ?: return PhoenixStreamData.Malformed(channel, "missing fills")
        val fills = fillsArr.map { json.decodeFromJsonElement<MarketFillRecord>(it) }
        PhoenixStreamData.Fills(symbol = symbol, fills = fills)
      }
      "traderState" -> {
        val authority =
          (payload["authority"] as? JsonPrimitive)?.contentOrNull
            ?: return PhoenixStreamData.Malformed(channel, "missing authority")
        val pdaIdx =
          (payload["traderPdaIndex"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
        val slot = (payload["slot"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L
        val messageType =
          (payload["messageType"] as? JsonPrimitive)?.contentOrNull
            ?: return PhoenixStreamData.Malformed(channel, "missing messageType")
        val capabilities =
          payload["capabilities"]?.let { json.decodeFromJsonElement<TraderStateCapabilities>(it) }
        val subaccounts =
          (payload["subaccounts"] as? JsonArray)?.map {
            json.decodeFromJsonElement<TraderStateSubaccountSnapshot>(it)
          } ?: emptyList()
        val deltas =
          (payload["deltas"] as? JsonArray)?.map {
            json.decodeFromJsonElement<TraderStateSubaccountDelta>(it)
          } ?: emptyList()
        PhoenixStreamData.TraderState(
          authority = authority,
          traderPdaIndex = pdaIdx,
          slot = slot,
          messageType = messageType,
          capabilities = capabilities,
          subaccounts = subaccounts,
          deltas = deltas,
        )
      }
      else -> null
    }
  } catch (e: Throwable) {
    PhoenixStreamData.Malformed(channel, e.message ?: "decode failure")
  }

private fun matchesMessage(
  subscription: PhoenixSubscription,
  channel: String,
  data: PhoenixStreamData,
): Boolean =
  when (data) {
    is PhoenixStreamData.AllMids -> subscription is PhoenixSubscription.AllMids
    is PhoenixStreamData.MarketStatsV2 ->
      subscription is PhoenixSubscription.MarketStatsV2 &&
        (subscription.symbols.isNullOrEmpty() ||
          data.stats.any { entry ->
            subscription.symbols.any { it.equals(entry.symbol, ignoreCase = true) }
          })
    is PhoenixStreamData.Orderbook ->
      subscription is PhoenixSubscription.Orderbook &&
        subscription.symbol.equals(data.symbol, ignoreCase = true)
    is PhoenixStreamData.Candle ->
      subscription is PhoenixSubscription.Candles &&
        subscription.symbol.equals(data.symbol, ignoreCase = true) &&
        subscription.timeframe == data.timeframe
    is PhoenixStreamData.Fills ->
      subscription is PhoenixSubscription.Fills &&
        (subscription.symbol.isNullOrBlank() ||
          subscription.symbol.equals(data.symbol, ignoreCase = true) ||
          data.fills.any { it.marketSymbol.equals(subscription.symbol, ignoreCase = true) })
    is PhoenixStreamData.TraderState ->
      subscription is PhoenixSubscription.TraderState &&
        subscription.authority == data.authority &&
        subscription.traderPdaIndex == data.traderPdaIndex
    is PhoenixStreamData.Malformed ->
      when (subscription) {
        PhoenixSubscription.AllMids -> channel == "allMids"
        is PhoenixSubscription.MarketStatsV2 -> channel == "marketStatsV2"
        is PhoenixSubscription.Orderbook -> channel == "orderbook"
        is PhoenixSubscription.Candles -> channel == "candle"
        is PhoenixSubscription.Fills -> channel == "fills"
        is PhoenixSubscription.TraderState -> channel == "traderState"
      }
  }

private class PhoenixReconnectBackoff {
  private var attempt = 0

  fun nextDelay(connectedForMs: Long): Long {
    if (connectedForMs >= 30_000L) attempt = 0
    val base = 500L shl attempt
    attempt = (attempt + 1).coerceAtMost(6)
    return base + Random.nextLong(0L, base / 2L)
  }
}
