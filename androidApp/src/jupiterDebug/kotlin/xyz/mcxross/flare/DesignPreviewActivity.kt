package xyz.mcxross.flare

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import kotlin.math.sin
import xyz.mcxross.flare.data.MarketDetails
import xyz.mcxross.flare.data.MarketQuote
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareTheme
import xyz.mcxross.flare.design.LocalTransactionExplorer
import xyz.mcxross.flare.design.LocalVenue
import xyz.mcxross.flare.design.TransactionExplorer
import xyz.mcxross.flare.feature.markets.MarketInstrumentFilter
import xyz.mcxross.flare.feature.markets.MarketPageKey
import xyz.mcxross.flare.feature.markets.MarketsIntent
import xyz.mcxross.flare.feature.markets.MarketsScreen
import xyz.mcxross.flare.feature.markets.MarketsUiState
import xyz.mcxross.flare.feature.onboarding.LocalCredentialParser
import xyz.mcxross.flare.feature.trade.ChartDrawTool
import xyz.mcxross.flare.feature.trade.ChartStyle
import xyz.mcxross.flare.feature.trade.JoinRoomSheet
import xyz.mcxross.flare.feature.trade.RoomParticipant
import xyz.mcxross.flare.feature.trade.SyncedChartDrawing
import xyz.mcxross.flare.feature.trade.SyncedRoomPosition
import xyz.mcxross.flare.feature.trade.TradeIntent
import xyz.mcxross.flare.feature.trade.TradeRoomState
import xyz.mcxross.flare.feature.trade.TradeScreen
import xyz.mcxross.flare.feature.trade.TradeUiState
import xyz.mcxross.flare.venue.jupiter.JupiterCredentialParser
import xyz.mcxross.flare.venue.jupiter.JupiterVenue
import xyz.mcxross.flare.venue.model.Candle
import xyz.mcxross.flare.venue.model.ChartTimeframe
import xyz.mcxross.flare.venue.model.Market
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.OrderBook
import xyz.mcxross.flare.venue.model.OrderBookLevel
import xyz.mcxross.flare.venue.model.OrderCheck
import xyz.mcxross.flare.venue.model.OrderRequest
import xyz.mcxross.flare.venue.model.OrderRules

/** Offline UI preview harness for Jupiter debug builds; no network calls or wallet keys. */
class DesignPreviewActivity : FragmentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val initialScreen = intent.getStringExtra("screen") ?: "room"
    val showLabel = intent.getBooleanExtra("label", true)
    setContent {
      FlareTheme {
        CompositionLocalProvider(
          LocalCredentialParser provides JupiterCredentialParser,
          LocalTransactionExplorer provides TransactionExplorer(PreviewVenue.explorer),
          LocalVenue provides PreviewVenue,
        ) {
          JupiterPreviewScreens(initialScreen, showLabel, onBack = { finish() })
        }
      }
    }
  }
}

@Composable
private fun JupiterPreviewScreens(
  initialScreen: String,
  showLabel: Boolean,
  onBack: () -> Unit,
) {
  val candles = remember { previewCandles() }
  val quotes = remember { listOf(previewBtcQuote(), previewSolQuote()) }
  var activeScreen by remember { mutableStateOf(initialScreen) }
  var showJoinSheet by remember { mutableStateOf(false) }
  var marketsState by remember {
    mutableStateOf(
      MarketsUiState(
        quotes = quotes,
        pageQuotes =
          mapOf(
            MarketPageKey(MarketInstrumentFilter.PERPETUALS, favoritesOnly = true) to quotes,
            MarketPageKey(MarketInstrumentFilter.PERPETUALS, favoritesOnly = false) to quotes,
          ),
        loading = false,
        stale = false,
      ),
    )
  }
  var trade by remember {
    mutableStateOf(
      TradeUiState(
        quote = quotes.first(),
        marketDetails = previewBook(quotes.first()),
        candles = candles,
        timeframe = ChartTimeframe.ONE_MINUTE,
        stale = false,
        chartStyle =
          if (initialScreen == "candles" || initialScreen == "room") ChartStyle.CANDLESTICK
          else ChartStyle.LINE,
        tradingKeyAddress = "preview",
        tradingEnabled = true,
        quoteBalance = 10_000.0,
        room = if (initialScreen == "room") previewRoomState(candles) else null,
      ),
    )
  }
  Column(Modifier.fillMaxSize().background(FlareColors.Canvas).safeDrawingPadding()) {
    if (showLabel) {
      Text(
        "DESIGN PREVIEW · SAMPLE DATA",
        Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelSmall,
        color = FlareColors.TextTertiary,
      )
    }
    Box(Modifier.weight(1f)) {
      if (activeScreen == "markets") {
        MarketsScreen(
          state = marketsState,
          onIntent = { intent ->
            marketsState =
              when (intent) {
                MarketsIntent.OpenSearch -> marketsState.copy(searching = true)
                MarketsIntent.CloseSearch -> marketsState.copy(searching = false, query = "")
                is MarketsIntent.Search -> marketsState.copy(query = intent.value)
                else -> marketsState
              }
          },
          onMarketClick = { marketId ->
            val picked = quotes.firstOrNull { it.market.id == marketId } ?: quotes.first()
            trade = trade.copy(quote = picked, marketDetails = previewBook(picked))
            activeScreen = "trade"
          },
          onOpenJoinRoom = { showJoinSheet = true },
        )
        if (showJoinSheet) {
          JoinRoomSheet(
            joining = false,
            error = null,
            onJoin = { raw ->
              val roomId = xyz.mcxross.flare.feature.trade.parseRoomInvite(raw)?.roomId ?: "DEMO01"
              trade = trade.copy(room = previewRoomState(candles).copy(roomId = roomId))
              showJoinSheet = false
              activeScreen = "room"
            },
            onClearError = {},
            onDismiss = { showJoinSheet = false },
          )
        }
      } else {
        TradeScreen(
          state = trade,
          onIntent = { intent ->
            trade =
              when (intent) {
                is TradeIntent.SelectChartStyle -> trade.copy(chartStyle = intent.style)
                is TradeIntent.SelectTimeframe -> trade.copy(timeframe = intent.timeframe)
                TradeIntent.ToggleRsi -> trade.copy(showRsi = !trade.showRsi)
                TradeIntent.ToggleMacd -> trade.copy(showMacd = !trade.showMacd)
                TradeIntent.ToggleRoomDrawingEdit ->
                  trade.copy(
                    room = trade.room?.let { it.copy(editingDrawings = !it.editingDrawings) },
                  )
                is TradeIntent.SetRoomDrawingEdit ->
                  trade.copy(room = trade.room?.let { it.copy(editingDrawings = intent.editing) })
                is TradeIntent.SelectRoomDrawTool ->
                  trade.copy(room = trade.room?.copy(activeTool = intent.tool))
                is TradeIntent.UpsertRoomDrawing ->
                  trade.copy(room = trade.room?.upsertDrawing(intent.drawing))
                is TradeIntent.RemoveRoomDrawing ->
                  trade.copy(room = trade.room?.removeDrawing(intent.drawingId))
                TradeIntent.ToggleRoomMic ->
                  trade.copy(room = trade.room?.let { it.copy(micMuted = !it.micMuted) })
                TradeIntent.StartRoom ->
                  trade.copy(
                    room = previewRoomState(candles).copy(roomId = "FLR82K", isHost = true),
                  )
                is TradeIntent.JoinRoom -> {
                  val id =
                    xyz.mcxross.flare.feature.trade.parseRoomInvite(intent.codeOrLink)?.roomId
                      ?: "FLR82K"
                  trade.copy(room = previewRoomState(candles).copy(roomId = id, isHost = false))
                }
                TradeIntent.LeaveRoom -> trade.copy(room = null)
                TradeIntent.ClearRoomError -> trade.copy(roomError = null)
                else -> trade
              }
          },
          onBack = onBack,
        )
      }
    }
  }
}

private val PreviewVenue = JupiterVenue().descriptor

private object PreviewOrderRules : OrderRules {
  override val minimumSize = "0.0001"

  override fun check(order: OrderRequest, orderBook: OrderBook?) = OrderCheck.Valid(order)

  override fun checkExitPrices(takeProfit: String?, stopLoss: String?): String? = null
}

private fun previewBtcQuote() =
  MarketQuote(
    market =
      Market(
        id = "BTC-PERP",
        symbol = "BTC",
        displayName = "BTC-PERP",
        kind = MarketKind.PERP,
        category = "crypto",
        priceDecimals = 2,
        sizeDecimals = 4,
        maxLeverage = 250,
        isolatedOnly = false,
        rules = PreviewOrderRules,
      ),
    markPrice = 67_432.18,
    changePercent24h = 2.34,
    volume24h = 128_400_000.0,
    openInterest = 48_200_000.0,
    fundingRateBps = 0.012,
  )

private fun previewSolQuote() =
  MarketQuote(
    market =
      Market(
        id = "SOL-PERP",
        symbol = "SOL",
        displayName = "SOL-PERP",
        kind = MarketKind.PERP,
        category = "crypto",
        priceDecimals = 2,
        sizeDecimals = 3,
        maxLeverage = 100,
        isolatedOnly = false,
        rules = PreviewOrderRules,
      ),
    markPrice = 186.42,
    changePercent24h = 4.18,
    volume24h = 94_200_000.0,
    openInterest = 31_600_000.0,
    fundingRateBps = 0.010,
  )

private fun previewCandles(): List<Candle> =
  List(180) { index ->
    val close = 65_890.0 + index * 8.4 + sin(index * 0.19) * 175 + sin(index * 0.71) * 45
    Candle(
      openTimeMs = index * 60_000L,
      closeTimeMs = (index + 1) * 60_000L,
      open = close - sin(index.toDouble()) * 55,
      high = close + 72,
      low = close - 90,
      close = close,
      volume = 100.0,
      timeframe = ChartTimeframe.ONE_MINUTE,
    )
  }

private fun previewBook(quote: MarketQuote) =
  MarketDetails(
    market = quote.market.id,
    orderBook =
      OrderBook(
        marketId = quote.market.id,
        bids = listOf(OrderBookLevel(formatQuantity(quote.markPrice, 2), "10")),
        asks = listOf(OrderBookLevel(formatQuantity(quote.markPrice, 2), "10")),
      ),
    stale = false,
  )

private fun previewRoomState(candles: List<Candle>): TradeRoomState {
  val lastTime = candles.lastOrNull()?.openTimeMs ?: (180L * 60_000L)
  val startTime = (lastTime - 28L * 60_000L).coerceAtLeast(0L)
  val setupStart = (lastTime - 18L * 60_000L).coerceAtLeast(0L)
  return TradeRoomState(
    roomId = "btc-room-preview",
    connected = true,
    participants =
      listOf(
        RoomParticipant("peer-1", avatarSeed = 101, isHost = true),
        RoomParticipant("peer-2", avatarSeed = 212),
        RoomParticipant("peer-3", avatarSeed = 333),
        RoomParticipant("peer-4", avatarSeed = 404),
        RoomParticipant("peer-5", avatarSeed = 515),
      ),
    drawings =
      listOf(
        SyncedChartDrawing.TrendLine(
          id = "trend-up",
          startTimeMs = startTime,
          startPrice = 67_050.0,
          endTimeMs = lastTime,
          endPrice = 67_580.0,
          authorId = "peer-2",
          updatedAtMs = 1_790_518_610_000L,
        ),
        SyncedChartDrawing.PositionSetup(
          id = "setup-btc-long",
          startTimeMs = setupStart,
          endTimeMs = lastTime,
          entryPrice = 67_320.0,
          targetPrice = 67_840.0,
          stopPrice = 67_060.0,
          authorId = "peer-1",
          updatedAtMs = 1_790_518_620_000L,
        ),
      ),
    positions =
      listOf(
        SyncedRoomPosition(
          id = "pos-self",
          participantId = "self",
          avatarSeed = 101,
          isLong = true,
          entryPrice = 67_180.0,
          leverage = 10,
          sizeLabel = "0.25",
          isSelf = true,
        ),
        SyncedRoomPosition(
          id = "pos-peer-2",
          participantId = "peer-2",
          avatarSeed = 212,
          isLong = false,
          entryPrice = 67_560.0,
          leverage = 5,
          sizeLabel = "0.18",
          isSelf = false,
        ),
      ),
    editingDrawings = false,
    activeTool = ChartDrawTool.TREND_LINE,
  )
}
