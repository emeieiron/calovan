package com.calovan.app.hyperliquid.api

import com.calovan.app.hyperliquid.Fixtures
import com.calovan.app.hyperliquid.HyperliquidClient
import com.calovan.app.hyperliquid.HyperliquidConfig
import com.calovan.app.hyperliquid.model.CandleInterval
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class StreamServiceTest {
  private class Socket : HyperliquidStreamSocket {
    val incoming = Channel<String>(Channel.UNLIMITED)
    val sent = mutableListOf<String>()
    var closed = false

    override suspend fun send(message: String) {
      sent += message
    }

    override suspend fun receive(): String? = incoming.receiveCatching().getOrNull()

    fun messages(method: String) = sent.filter { "\"method\":\"$method\"" in it }
  }

  private class Fixture(scope: CoroutineScope, pingIntervalMs: Long = 30_000L) {
    val sockets = mutableListOf<Socket>()
    private val client = HttpClient(MockEngine { error("Unexpected HTTP request") })
    val stream =
      DefaultStreamService(
        client = client,
        config = HyperliquidConfig(),
        json = HyperliquidClient.DefaultJson,
        pingIntervalMs = pingIntervalMs,
        transport =
          HyperliquidStreamTransport { block ->
            val socket = Socket().also { sockets += it }
            try {
              socket.block()
            } finally {
              socket.closed = true
            }
          },
        parentScope = scope,
      )

    fun close() {
      stream.close()
      client.close()
    }
  }

  private fun TestScope.follow(
    f: Fixture,
    subscriptions: Set<Subscription>,
    events: MutableList<StreamEvent>,
  ): Job = backgroundScope.launch { f.stream.subscribe(subscriptions).collect { events += it } }

  @Test
  fun multipleSubscribersShareOneSocketOnePingLoopAndRouteAccurately() = runTest {
    val f = Fixture(backgroundScope, pingIntervalMs = 30_000L)
    try {
      val midsEvents = mutableListOf<StreamEvent>()
      val ethBookEvents = mutableListOf<StreamEvent>()
      val btcCandle1mEvents = mutableListOf<StreamEvent>()
      val btcCandle5mEvents = mutableListOf<StreamEvent>()
      val spotCtxEvents = mutableListOf<StreamEvent>()
      val tradesEvents = mutableListOf<StreamEvent>()

      follow(f, setOf(Subscription.AllMids), midsEvents)
      follow(f, setOf(Subscription.L2Book("ETH")), ethBookEvents)
      follow(f, setOf(Subscription.Candles("BTC", CandleInterval.ONE_MINUTE)), btcCandle1mEvents)
      follow(f, setOf(Subscription.Candles("BTC", CandleInterval.FIVE_MINUTES)), btcCandle5mEvents)
      follow(f, setOf(Subscription.ActiveAssetContext("@1035")), spotCtxEvents)
      follow(f, setOf(Subscription.Trades("SOL")), tradesEvents)
      runCurrent()

      assertEquals(1, f.sockets.size)
      val socket = f.sockets.single()
      assertEquals(6, socket.messages("subscribe").size)
      assertEquals(1, midsEvents.filterIsInstance<StreamEvent.Connected>().size)

      // Single 30s ping loop even with 6 concurrent subscribers.
      advanceTimeBy(30_000L)
      runCurrent()
      assertEquals(1, socket.messages("ping").size)

      socket.incoming.send("""{"channel":"allMids","data":{"mids":{"BTC":"83109"}}}""")
      socket.incoming.send(
        """{"channel":"candle","data":{"t":1000,"T":60000,"s":"BTC","i":"1m","o":"83000","c":"83100","h":"83200","l":"82900","v":"12.5","n":4}}""",
      )
      socket.incoming.send(
        """{"channel":"activeSpotAssetCtx","data":{"coin":"@1035","ctx":{"prevDayPx":"38.0","dayNtlVlm":"100000","markPx":"39.141","midPx":"39.14","circulatingSupply":"1000000"}}}""",
      )
      // Empty trades payload must not crash or match unrelated feeds.
      socket.incoming.send("""{"channel":"trades","data":[]}""")
      // Malformed candle payload must route only to candle subscribers.
      socket.incoming.send("""{"channel":"candle","data":null}""")
      runCurrent()

      assertEquals(1, midsEvents.filterIsInstance<StreamEvent.Message>().size)
      assertEquals(2, btcCandle1mEvents.filterIsInstance<StreamEvent.Message>().size)
      assertEquals(1, btcCandle5mEvents.filterIsInstance<StreamEvent.Message>().size)
      assertEquals(1, spotCtxEvents.filterIsInstance<StreamEvent.Message>().size)
      assertTrue(ethBookEvents.none { it is StreamEvent.Message })
      assertTrue(tradesEvents.none { it is StreamEvent.Message })
    } finally {
      f.close()
    }
  }

  @Test
  fun controlFramesReachNoFeedAndErrorsRejectEverySubscriber() = runTest {
    val f = Fixture(backgroundScope)
    try {
      val mids = mutableListOf<StreamEvent>()
      val book = mutableListOf<StreamEvent>()
      follow(f, setOf(Subscription.AllMids), mids)
      follow(f, setOf(Subscription.L2Book("BTC")), book)
      runCurrent()

      val socket = f.sockets.single()
      socket.incoming.send(Fixtures.WS_PONG)
      socket.incoming.send(Fixtures.WS_SUBSCRIPTION_RESPONSE)
      socket.incoming.send(Fixtures.WS_ERROR)
      runCurrent()

      for (events in listOf(mids, book)) {
        assertTrue(events.none { it is StreamEvent.Message })
        val rejected = events.filterIsInstance<StreamEvent.Rejected>().single()
        assertTrue(rejected.reason.startsWith("Error parsing JSON"))
      }
    } finally {
      f.close()
    }
  }

  @Test
  fun subscriptionsAreRefCountedAndLateJoinersReceiveConnected() = runTest {
    val f = Fixture(backgroundScope)
    try {
      val firstEvents = mutableListOf<StreamEvent>()
      val secondEvents = mutableListOf<StreamEvent>()
      val first = follow(f, setOf(Subscription.AllMids), firstEvents)
      runCurrent()
      val second = follow(f, setOf(Subscription.AllMids), secondEvents)
      runCurrent()

      val socket = f.sockets.single()
      assertEquals(1, socket.messages("subscribe").size)
      assertEquals(1, firstEvents.filterIsInstance<StreamEvent.Connected>().size)
      assertEquals(1, secondEvents.filterIsInstance<StreamEvent.Connected>().size)

      first.cancel()
      runCurrent()
      assertTrue(socket.messages("unsubscribe").isEmpty())

      second.cancel()
      runCurrent()
      assertEquals(1, socket.messages("unsubscribe").size)
      assertFalse(socket.closed)
      advanceTimeBy(2_000L)
      runCurrent()
      assertTrue(socket.closed)
    } finally {
      f.close()
    }
  }

  @Test
  fun userStreamsRouteCaseInsensitivelyAndRejectConcurrentDifferentOrderUpdateUsers() = runTest {
    val f = Fixture(backgroundScope)
    try {
      val userA = "0x1111111111111111111111111111111111111111"
      val userB = "0x2222222222222222222222222222222222222222"
      val eventsA = mutableListOf<StreamEvent>()
      follow(
        f,
        setOf(Subscription.OpenOrders(userA), Subscription.OrderUpdates(userA)),
        eventsA,
      )
      runCurrent()

      val conflictJob = launch {
        assertFailsWith<IllegalStateException> {
          f.stream.subscribe(setOf(Subscription.OrderUpdates(userB))).collect {}
        }
      }
      runCurrent()
      assertTrue(conflictJob.isCompleted)

      val socket = f.sockets.single()
      socket.incoming.send(
        """{"channel":"openOrders","data":{"user":"${userA.uppercase()}","orders":[]}}""",
      )
      runCurrent()
      assertEquals(1, eventsA.filterIsInstance<StreamEvent.Message>().size)
    } finally {
      f.close()
    }
  }

  @Test
  fun setEnabledFalseClosesSocketAndResumesWhenEnabledTrue() = runTest {
    val f = Fixture(backgroundScope)
    try {
      val events = mutableListOf<StreamEvent>()
      follow(f, setOf(Subscription.AllMids), events)
      runCurrent()
      assertEquals(1, f.sockets.size)
      assertFalse(f.sockets.first().closed)

      f.stream.setEnabled(false)
      runCurrent()
      assertTrue(f.sockets.first().closed)
      assertTrue(events.any { it is StreamEvent.Disconnected })

      f.stream.setEnabled(true)
      runCurrent()
      assertEquals(2, f.sockets.size)
      assertFalse(f.sockets.last().closed)
    } finally {
      f.close()
    }
  }
}
