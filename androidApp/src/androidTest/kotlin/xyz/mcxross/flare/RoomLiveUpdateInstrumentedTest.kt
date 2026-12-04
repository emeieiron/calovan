package xyz.mcxross.flare

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import xyz.mcxross.flare.data.MarketQuote
import xyz.mcxross.flare.feature.trade.RoomAudioForegroundService
import xyz.mcxross.flare.feature.trade.RoomLiveUpdateFormatter
import xyz.mcxross.flare.feature.trade.RoomLiveUpdateNotificationFactory
import xyz.mcxross.flare.feature.trade.RoomParticipant
import xyz.mcxross.flare.feature.trade.RoomTradeCallout
import xyz.mcxross.flare.feature.trade.RoomVoiceStatus
import xyz.mcxross.flare.feature.trade.SyncedRoomPosition
import xyz.mcxross.flare.feature.trade.TradeRoomState
import xyz.mcxross.flare.venue.model.Market
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.OrderBook
import xyz.mcxross.flare.venue.model.OrderCheck
import xyz.mcxross.flare.venue.model.OrderRequest
import xyz.mcxross.flare.venue.model.OrderRules

@RunWith(AndroidJUnit4::class)
class RoomLiveUpdateInstrumentedTest {
  private val stubRules =
    object : OrderRules {
      override val minimumSize: String? = null

      override fun check(order: OrderRequest, orderBook: OrderBook?): OrderCheck =
        OrderCheck.Valid(order)

      override fun checkExitPrices(takeProfit: String?, stopLoss: String?): String? = null
    }

  private fun sampleRoom(micMuted: Boolean = true): TradeRoomState =
    TradeRoomState(
      roomId = "XK7P2M",
      marketId = "perp:BTC",
      marketSymbol = "BTC",
      participantId = "self-1",
      connected = true,
      micMuted = micMuted,
      voiceStatus = RoomVoiceStatus.CONNECTED,
      activeSpeakerId = "peer-2",
      unmutedParticipantIds = if (micMuted) setOf("peer-2") else setOf("self-1", "peer-2"),
      participants =
        listOf(
          RoomParticipant(id = "self-1", avatarSeed = 101, displayName = "You", isHost = true),
          RoomParticipant(id = "peer-2", avatarSeed = 202, displayName = "Alex"),
        ),
      positions =
        listOf(
          SyncedRoomPosition(
            id = "pos-1",
            participantId = "self-1",
            avatarSeed = 101,
            isLong = true,
            entryPrice = 45_000.0,
            leverage = 10,
            isSelf = true,
          ),
        ),
      activeCalloutBanner =
        RoomTradeCallout(
          id = "c1",
          participantId = "peer-2",
          avatarSeed = 202,
          displayName = "Alex",
          action = "open",
          isLong = true,
          price = 48_500.0,
          leverage = 10,
        ),
    )

  private fun sampleQuote(): MarketQuote =
    MarketQuote(
      market =
        Market(
          id = "perp:BTC",
          symbol = "BTC",
          displayName = "Bitcoin",
          kind = MarketKind.PERP,
          category = "crypto",
          priceDecimals = 2,
          sizeDecimals = 3,
          maxLeverage = 40,
          isolatedOnly = false,
          rules = stubRules,
        ),
      markPrice = 48_568.0,
      changePercent24h = -6.80,
      volume24h = 1_000_000.0,
      openInterest = 500_000.0,
    )

  @After
  fun tearDown() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    RoomAudioForegroundService.stop(context)
  }

  @Test
  fun builtLiveUpdateMeetsAndroid16PromotionCriteriaAndApi37MetricStyle() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    RoomLiveUpdateNotificationFactory.ensureChannel(context)

    val manager = context.getSystemService(NotificationManager::class.java)
    val channel = manager.getNotificationChannel(RoomLiveUpdateNotificationFactory.CHANNEL_ID)
    assertNotNull("Expected Live Update channel to be created", channel)
    assertTrue(
      "Live Update channel must not be IMPORTANCE_MIN",
      channel.importance > NotificationManager.IMPORTANCE_MIN,
    )

    val snapshot =
      RoomLiveUpdateFormatter.fromRoom(
        room = sampleRoom(micMuted = true),
        venueId = "decibel",
        venueName = "Decibel",
        quote = sampleQuote(),
        startedAtEpochMs = System.currentTimeMillis() - 12_000L,
        startedAtElapsedRealtimeMs = SystemClock.elapsedRealtime() - 12_000L,
      )

    val api36Notification =
      RoomLiveUpdateNotificationFactory.build(context, snapshot, largeIcon = null, sdkInt = 36)
    assertTrue((api36Notification.flags and Notification.FLAG_ONGOING_EVENT) != 0)
    assertTrue(NotificationCompat.isRequestPromotedOngoing(api36Notification))
    assertEquals(
      snapshot.shortCriticalText,
      NotificationCompat.getShortCriticalText(api36Notification),
    )
    assertEquals(2, api36Notification.actions?.size ?: 0)
    assertEquals("Unmute", api36Notification.actions[0].title.toString())
    assertEquals("Leave", api36Notification.actions[1].title.toString())

    if (Build.VERSION.SDK_INT >= 36) {
      assertTrue(
        "Built notification must pass Android 16+ hasPromotableCharacteristics()",
        NotificationCompat.hasPromotableCharacteristics(api36Notification),
      )
    }

    val metricStyle = RoomLiveUpdateNotificationFactory.buildMetricStyle(snapshot)
    assertEquals(3, metricStyle.metrics.size)
    assertNotNull(metricStyle.criticalMetric)
    assertEquals("LONG 10×", metricStyle.criticalMetric?.label?.toString())
  }

  @Test
  fun liveUpdateForegroundServiceLifecycleAndInteractiveActionsWorkEndToEnd() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val manager = context.getSystemService(NotificationManager::class.java)

    val prevToggle = RoomAudioForegroundService.onToggleMic
    val prevLeave = RoomAudioForegroundService.onLeaveRoom
    val micLatch = CountDownLatch(1)
    val leaveLatch = CountDownLatch(1)

    try {
      RoomAudioForegroundService.onToggleMic = { micLatch.countDown() }
      RoomAudioForegroundService.onLeaveRoom = { leaveLatch.countDown() }

      RoomAudioForegroundService.syncRoom(
        context = context,
        room = sampleRoom(micMuted = true),
        venueId = "decibel",
        venueName = "Decibel",
        quote = sampleQuote(),
        hasMicPermission = false,
      )

      val posted = waitForActiveNotification(manager, RoomAudioForegroundService.NOTIFICATION_ID)
      assertNotNull("Expected Live Update notification to be posted", posted)
      val notification = posted!!.notification
      assertTrue((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0)
      assertTrue(NotificationCompat.isRequestPromotedOngoing(notification))
      if (Build.VERSION.SDK_INT >= 36) {
        assertTrue(NotificationCompat.hasPromotableCharacteristics(notification))
        if (manager.canPostPromotedNotifications()) {
          assertTrue(
            "Expected Android 16 system to promote notification with FLAG_PROMOTED_ONGOING",
            (notification.flags and Notification.FLAG_PROMOTED_ONGOING) != 0,
          )
        }
      }

      // Exercise interactive Mute/Unmute action directly through the service.
      context.startService(
        Intent(context, RoomAudioForegroundService::class.java)
          .setAction(RoomAudioForegroundService.ACTION_TOGGLE_MIC),
      )
      assertTrue("Expected ACTION_TOGGLE_MIC callback to fire", micLatch.await(5, TimeUnit.SECONDS))

      // Update to unmuted state and verify action label flips to "Mute".
      RoomAudioForegroundService.syncRoom(
        context = context,
        room = sampleRoom(micMuted = false),
        venueId = "decibel",
        venueName = "Decibel",
        quote = sampleQuote(),
        hasMicPermission = false,
      )
      val updated =
        waitForCondition(timeoutMs = 5_000L) {
          manager.activeNotifications
            .firstOrNull { it.id == RoomAudioForegroundService.NOTIFICATION_ID }
            ?.notification
            ?.actions
            ?.firstOrNull()
            ?.title
            ?.toString() == "Mute"
        }
      assertTrue("Expected Live Update action label to update from Unmute to Mute", updated)

      // Exercise interactive Leave action and verify dismissal.
      context.startService(
        Intent(context, RoomAudioForegroundService::class.java)
          .setAction(RoomAudioForegroundService.ACTION_LEAVE_ROOM),
      )
      assertTrue(
        "Expected ACTION_LEAVE_ROOM callback to fire",
        leaveLatch.await(5, TimeUnit.SECONDS),
      )

      val dismissed =
        waitForCondition(timeoutMs = 5_000L) {
          manager.activeNotifications.none { it.id == RoomAudioForegroundService.NOTIFICATION_ID }
        }
      assertTrue("Expected Live Update notification to dismiss after Leave", dismissed)
      assertFalse(
        manager.activeNotifications.any { it.id == RoomAudioForegroundService.NOTIFICATION_ID },
      )
    } finally {
      RoomAudioForegroundService.onToggleMic = prevToggle
      RoomAudioForegroundService.onLeaveRoom = prevLeave
    }
  }

  @Test
  fun liveRoomFullUiNotificationDeepLinkAndLeaveEndToEnd() {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context = instrumentation.targetContext
    val manager = context.getSystemService(NotificationManager::class.java)
    val device = UiDevice.getInstance(instrumentation)

    device.wakeUp()
    device.executeShellCommand("wm dismiss-keyguard")
    device.executeShellCommand(
      "pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS",
    )

    val launchIntent =
      context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
      }
    assertNotNull("Expected launch intent for Flare", launchIntent)
    context.startActivity(launchIntent)
    assertTrue(
      "Expected Flare to come to foreground",
      device.wait(Until.hasObject(By.pkg(context.packageName).depth(0)), 15_000L),
    )

    // Dismiss intro/onboarding if running on fresh app state.
    device.wait(Until.findObject(By.text("Skip intro")), 2_000L)?.click()
    device.wait(Until.findObject(By.text("Explore markets")), 2_000L)?.click()

    // Open BTC market from Markets feed.
    val btcRow = device.wait(Until.findObject(By.text("BTC")), 20_000L)
    assertNotNull("Expected BTC market row to load in Markets", btcRow)
    btcRow.click()

    // Start a live room on live.mcxross.xyz (or reuse if already active).
    val startOrJoin = device.wait(Until.findObject(By.desc("Start or join live room")), 15_000L)
    if (startOrJoin != null) {
      startOrJoin.click()
      val startBtcRoom = device.wait(Until.findObject(By.text("Start BTC room")), 10_000L)
      assertNotNull("Expected 'Start BTC room' button inside room sheet", startBtcRoom)
      startBtcRoom.click()
      // On Android the room sheet stays open showing 'Leave room' / invite code once connected.
      val leaveInSheet = device.wait(Until.findObject(By.text("Leave room")), 20_000L)
      if (leaveInSheet != null) {
        device.pressBack()
      }
    }

    val manageRoom = device.wait(Until.findObject(By.descContains("Manage live room")), 15_000L)
    assertNotNull("Expected room to connect and show 'Manage live room'", manageRoom)
    Thread.sleep(1_500L)

    // Background Flare and verify the Android 16 Live Update notification is live.
    device.pressHome()
    val posted = waitForActiveNotification(manager, RoomAudioForegroundService.NOTIFICATION_ID)
    assertNotNull("Expected active Live Update notification after backgrounding", posted)
    val liveNotification = posted!!.notification
    val title =
      liveNotification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
    assertTrue("Expected BTC live room title, got '$title'", title.startsWith("BTC"))
    assertTrue(NotificationCompat.isRequestPromotedOngoing(liveNotification))
    if (Build.VERSION.SDK_INT >= 36) {
      assertTrue(
        "Expected live room notification to pass hasPromotableCharacteristics()",
        NotificationCompat.hasPromotableCharacteristics(liveNotification),
      )
    }

    // Open Notification Shade and tap the Live Update card to deep-link back into Flare.
    assertTrue("Expected Notification Shade to open", device.openNotification())
    val shadeTitle = device.wait(Until.findObject(By.textContains("BTC")), 8_000L)
    assertNotNull("Expected BTC Live Update card in Notification Shade", shadeTitle)
    shadeTitle.click()
    assertTrue(
      "Expected tapping Live Update to return to Flare",
      device.wait(Until.hasObject(By.pkg(context.packageName).depth(0)), 10_000L),
    )
    assertNotNull(
      "Expected active room Trade screen after deep-linking from Live Update",
      device.wait(Until.findObject(By.descContains("Manage live room")), 10_000L),
    )

    // Background again, open Notification Shade, and tap 'Leave' directly on the Live Update.
    device.pressHome()
    Thread.sleep(800L)
    assertTrue("Expected Notification Shade to open for Leave test", device.openNotification())
    val leaveButton = device.wait(Until.findObject(By.text("Leave")), 8_000L)
    assertNotNull("Expected 'Leave' action button on Live Update notification", leaveButton)
    leaveButton.click()

    val dismissed =
      waitForCondition(timeoutMs = 8_000L) {
        manager.activeNotifications.none { it.id == RoomAudioForegroundService.NOTIFICATION_ID }
      }
    assertTrue("Expected Live Update to dismiss immediately after tapping Leave", dismissed)
    device.pressHome()
  }

  private fun waitForActiveNotification(
    manager: NotificationManager,
    id: Int,
    timeoutMs: Long = 8_000L,
  ) = run {
    val deadline = SystemClock.uptimeMillis() + timeoutMs
    var found = manager.activeNotifications.firstOrNull { it.id == id }
    while (found == null && SystemClock.uptimeMillis() < deadline) {
      Thread.sleep(100)
      found = manager.activeNotifications.firstOrNull { it.id == id }
    }
    found
  }

  private fun waitForCondition(timeoutMs: Long, predicate: () -> Boolean): Boolean {
    val deadline = SystemClock.uptimeMillis() + timeoutMs
    while (SystemClock.uptimeMillis() < deadline) {
      if (predicate()) return true
      Thread.sleep(100)
    }
    return predicate()
  }
}
