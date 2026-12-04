package xyz.mcxross.flare.venue.phoenix

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import xyz.mcxross.flare.phoenix.PhoenixMarketUnits
import xyz.mcxross.flare.phoenix.model.ExchangeLeverageTier
import xyz.mcxross.flare.phoenix.model.ExchangeMarketSnapshot
import xyz.mcxross.flare.phoenix.model.FillRecord
import xyz.mcxross.flare.phoenix.model.LatestMarketStats
import xyz.mcxross.flare.phoenix.model.MarketFillRecord
import xyz.mcxross.flare.phoenix.model.MarketPublicMetadata
import xyz.mcxross.flare.phoenix.model.OrderbookView
import xyz.mcxross.flare.phoenix.model.PhoenixTokenAmount
import xyz.mcxross.flare.phoenix.model.TraderFundingHistoryEvent
import xyz.mcxross.flare.phoenix.model.TraderStateLimitOrderEvent
import xyz.mcxross.flare.phoenix.model.TraderStateMargin
import xyz.mcxross.flare.phoenix.model.TraderStateMarketLimitOrderRow
import xyz.mcxross.flare.phoenix.model.TraderStatePositionMargin
import xyz.mcxross.flare.phoenix.model.TraderStatePositionSnapshot
import xyz.mcxross.flare.phoenix.model.TraderStateSnapshot
import xyz.mcxross.flare.phoenix.model.TraderStateSnapshotResponse
import xyz.mcxross.flare.phoenix.model.TraderStateSpotCollateral
import xyz.mcxross.flare.phoenix.model.TraderStateSubaccountSnapshot
import xyz.mcxross.flare.solana.SolanaProgramIds
import xyz.mcxross.flare.venue.FeePolicy
import xyz.mcxross.flare.venue.Network
import xyz.mcxross.flare.venue.model.FillDirection
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.OrderBook
import xyz.mcxross.flare.venue.model.OrderBookLevel
import xyz.mcxross.flare.venue.model.OrderCheck
import xyz.mcxross.flare.venue.model.OrderRequest
import xyz.mcxross.flare.venue.model.OrderSide
import xyz.mcxross.flare.venue.model.OrderType

class PhoenixVenueAndMappersTest {
  private val solMarket =
    ExchangeMarketSnapshot(
      symbol = "SOL-PERP",
      displayName = "SOL",
      assetId = 1,
      marketPubkey = SolanaProgramIds.SYSTEM_PROGRAM,
      splinePubkey = SolanaProgramIds.SYSTEM_PROGRAM,
      tickSize = 100L,
      baseLotsDecimals = 3,
      leverageTiers =
        listOf(ExchangeLeverageTier(maxLeverage = 50.0, maxSizeBaseLots = 1_000_000L)),
      isolatedOnly = false,
      metadata = MarketPublicMetadata(assetClass = "crypto"),
    )

  private val nvdaMarket =
    ExchangeMarketSnapshot(
      symbol = "NVDA-PERP",
      displayName = "NVDA",
      assetId = 2,
      marketPubkey = SolanaProgramIds.SYSTEM_PROGRAM,
      splinePubkey = SolanaProgramIds.SYSTEM_PROGRAM,
      tickSize = 100L,
      baseLotsDecimals = 2,
      leverageTiers = listOf(ExchangeLeverageTier(maxLeverage = 20.0, maxSizeBaseLots = 500_000L)),
      isolatedOnly = true,
      metadata = MarketPublicMetadata(assetClass = "equities"),
    )

  @Test
  fun descriptorDefaultsToNoBuilderAndEnablesBuilderOnlyWhenValidSolanaKeyGiven() {
    val defaultVenue = PhoenixVenue()
    val desc = defaultVenue.descriptor
    assertEquals("phoenix", desc.id)
    assertEquals("Phoenix", desc.displayName)
    assertEquals(Network.MAINNET, desc.network)
    assertEquals("Solana", desc.chain.name)
    assertEquals("SOL", desc.chain.feeToken)
    assertEquals(9, desc.chain.feeTokenDecimals)
    assertEquals(FeePolicy.NativeGas, desc.feePolicy)
    assertTrue(desc.capabilities.inAppDeposit)
    assertFalse(desc.capabilities.spot)
    assertFalse(desc.capabilities.predictions)
    assertTrue(desc.setup.enableTrading)
    assertNull(desc.builderFee)
    assertEquals(0, desc.maxBuilderFeeBps)

    val withBuilder = PhoenixVenue(builderAddress = SolanaProgramIds.USDC_MINT)
    val builderCfg = assertNotNull(withBuilder.descriptor.builderFee)
    assertEquals(SolanaProgramIds.USDC_MINT, builderCfg.address)
    assertEquals(PhoenixVenue.BUILDER_FEE_BPS, builderCfg.defaultBps)
    assertEquals(10, builderCfg.maxBps)

    assertFailsWith<IllegalArgumentException> { PhoenixVenue(builderAddress = "0x1234") }
  }

  @Test
  fun credentialParserValidatesSolanaAddresses() {
    assertTrue(PhoenixCredentialParser.isAddress(SolanaProgramIds.USDC_MINT))
    assertFalse(PhoenixCredentialParser.isAddress("0x1234567890abcdef1234567890abcdef12345678"))
    assertFalse(PhoenixCredentialParser.isAddress("not-valid-0OIl"))
    assertTrue(
      PhoenixCredentialParser.sameAddress(SolanaProgramIds.USDC_MINT, SolanaProgramIds.USDC_MINT),
    )
    assertFalse(
      PhoenixCredentialParser.sameAddress(
        SolanaProgramIds.USDC_MINT,
        SolanaProgramIds.USDC_MINT.lowercase(),
      ),
    )
  }

  @Test
  fun orderRulesValidateTicksLotsSlippageBoundsAndExits() {
    val rules = PhoenixOrderRules(PhoenixMarketUnits(tickSize = 100L, baseLotsDecimals = 3))
    assertEquals("0.001", rules.minimumSize)

    val validLimit =
      rules.check(
        OrderRequest(
          marketId = "SOL-PERP",
          side = OrderSide.BUY,
          type = OrderType.LIMIT,
          size = "1.2509",
          price = "145.129",
        ),
        orderBook = null,
      )
    val checkedLimit = assertIs<OrderCheck.Valid>(validLimit)
    assertEquals("1.25", checkedLimit.order.size)
    // tickSize=100, baseLotsDecimals=3 => display tick = 100 * 10^(3-6) = $0.10; bid floors down
    assertEquals("145.1", checkedLimit.order.price)

    val book =
      OrderBook(
        marketId = "SOL-PERP",
        bids = listOf(OrderBookLevel("145.00", "10")),
        asks = listOf(OrderBookLevel("145.10", "10")),
      )
    val validMarketBuy =
      rules.check(
        OrderRequest(
          marketId = "SOL-PERP",
          side = OrderSide.BUY,
          type = OrderType.MARKET,
          size = "2.5",
          slippageBps = 100, // 1%
        ),
        orderBook = book,
      )
    val checkedMarket = assertIs<OrderCheck.Valid>(validMarketBuy)
    val marketPrice = assertNotNull(checkedMarket.order.price).toDouble()
    assertTrue(marketPrice >= 146.50 && marketPrice <= 146.60)

    val tooSmall =
      rules.check(
        OrderRequest(
          marketId = "SOL-PERP",
          side = OrderSide.BUY,
          type = OrderType.MARKET,
          size = "0.0001",
        ),
        orderBook = book,
      )
    assertIs<OrderCheck.Invalid>(tooSmall)

    val twap =
      rules.check(
        OrderRequest(
          marketId = "SOL-PERP",
          side = OrderSide.BUY,
          type = OrderType.TWAP,
          size = "1.0",
        ),
        orderBook = book,
      )
    assertIs<OrderCheck.Invalid>(twap)

    assertNotNull(rules.checkExitPrices("0", null))
    assertNull(rules.checkExitPrices("180.00", "120.00"))
  }

  @Test
  fun mapsMultiCollateralEquityPositionsOrdersFillsAndFunding() {
    val market = PhoenixMappers.toMarket(solMarket)
    assertEquals("SOL-PERP", market.id)
    assertEquals("SOL", market.symbol)
    assertEquals("SOL/USD", market.displayName)
    assertEquals(MarketKind.PERP, market.kind)
    assertEquals("crypto", market.category)
    assertEquals(50, market.maxLeverage)
    assertFalse(market.isolatedOnly)

    val eqMarket = PhoenixMappers.toMarket(nvdaMarket)
    assertEquals("equity", eqMarket.category)
    assertEquals(20, eqMarket.maxLeverage)
    assertTrue(eqMarket.isolatedOnly)

    val quote =
      PhoenixMappers.toQuote(
        solMarket,
        LatestMarketStats(
          symbol = "SOL-PERP",
          markPrice = 150.0,
          prevDayMarkPrice = 140.0,
          dayVolumeUsd = 50_000_000.0,
          openInterest = 10_000.0, // 10,000 SOL base units -> $1,500,000 USD OI
          currentFundingRate = 0.00125, // 0.00125%/hr -> 0.125 bps
        ),
      )
    assertEquals(150.0, quote.markPrice, 1e-6)
    assertEquals((10.0 / 140.0) * 100.0, quote.changePercent24h, 1e-4)
    assertEquals(1_500_000.0, quote.openInterest, 1e-4)
    assertEquals(0.125, quote.fundingRateBps ?: 0.0, 1e-6)

    val sub =
      TraderStateSubaccountSnapshot(
        subaccountIndex = 0,
        collateral = "500000000", // 500 USDC quote lots
        spotCollaterals =
          listOf(
            TraderStateSpotCollateral(
              assetIndex = 1,
              symbol = "SOL",
              balance = "2000000000", // 2 SOL
              decimals = 9,
            ),
          ),
        margin =
          TraderStateMargin(
            portfolioValue = PhoenixTokenAmount(value = 800.0, ui = "800.00"),
            unrealizedPnl = PhoenixTokenAmount(value = 25.5, ui = "25.50"),
            initialMargin = PhoenixTokenAmount(value = 120.0, ui = "120.00"),
            maintenanceMargin = PhoenixTokenAmount(value = 60.0, ui = "60.00"),
            withdrawableQuoteCollateral = PhoenixTokenAmount(value = 380.0, ui = "380.00"),
            positions =
              mapOf(
                "SOL-PERP" to
                  TraderStatePositionMargin(
                    positionValue = PhoenixTokenAmount(value = 1500.0, ui = "1500.00"),
                    liquidationPrice = PhoenixTokenAmount(value = 110.0, ui = "110.00"),
                  ),
              ),
          ),
        positions =
          listOf(
            TraderStatePositionSnapshot(
              symbol = "SOL-PERP",
              basePositionLots = "10000", // 10 SOL
              basePositionUnits = "10",
              entryPriceTicks = "14745",
              entryPriceUsd = "147.45",
            ),
          ),
        orders =
          listOf(
            TraderStateLimitOrderEvent(
              symbol = "SOL-PERP",
              orders =
                listOf(
                  TraderStateMarketLimitOrderRow(
                    orderSequenceNumber = "99",
                    side = "bid",
                    priceTicks = "14000",
                    priceUsd = "140.00",
                    initialSizeLots = "5000",
                    sizeRemainingLots = "5000",
                    sizeRemainingUnits = "5",
                    reduceOnly = false,
                  ),
                ),
            ),
          ),
      )
    val snapshotResponse =
      TraderStateSnapshotResponse(
        authority = SolanaProgramIds.USDC_MINT,
        snapshot = TraderStateSnapshot(subaccounts = listOf(sub)),
      )

    val overview = PhoenixMappers.toAccountOverview(snapshotResponse, solPriceUsd = 150.0)
    assertEquals(800.0, overview.equity, 1e-4)
    assertEquals(25.5, overview.unrealizedPnl, 1e-4)
    assertEquals(680.0, overview.availableToTrade, 1e-4)
    assertEquals(380.0, overview.withdrawable, 1e-4)
    assertEquals(500.0, overview.balances.collateral ?: 0.0, 1e-4)
    assertEquals(1, overview.secondaryCollateral.size)
    assertEquals("SOL", overview.secondaryCollateral.single().name)
    assertEquals(2.0, overview.secondaryCollateral.single().amount, 1e-6)
    assertEquals(300.0, overview.secondaryCollateral.single().valueUsd, 1e-4)

    val bySymbol = mapOf("SOL-PERP" to solMarket)
    val positions =
      PhoenixMappers.toPositions(
        snapshotResponse,
        marketLookup = { bySymbol[it] },
        leverageForMarket = { 10 },
      )
    assertEquals(1, positions.size)
    assertEquals("SOL-PERP", positions.single().marketId)
    assertEquals("10", positions.single().size)
    assertEquals(147.45, positions.single().entryPrice, 1e-4)
    assertEquals(110.0, positions.single().liquidationPrice ?: 0.0, 1e-4)

    val openOrders = PhoenixMappers.toOpenOrders(snapshotResponse, marketLookup = { bySymbol[it] })
    assertEquals(1, openOrders.size)
    assertEquals("14000:99", openOrders.single().orderId)
    assertTrue(openOrders.single().isBuy)
    assertEquals(140.0, openOrders.single().price ?: 0.0, 1e-4)
    assertEquals(5.0, openOrders.single().remainingSize ?: 0.0, 1e-6)

    val book =
      PhoenixMappers.toOrderBook(
        "SOL-PERP",
        OrderbookView(bids = listOf(listOf(149.9, 5.0)), asks = listOf(listOf(150.1, 4.0))),
        priceDecimals = 2,
        sizeDecimals = 3,
      )
    assertEquals("149.9", book.bestBid)
    assertEquals("150.1", book.bestAsk)

    val trade =
      assertNotNull(
        PhoenixMappers.toMarketTrade(
          "SOL-PERP",
          MarketFillRecord(
            marketSymbol = "SOL-PERP",
            baseQty = "-2.5",
            quoteQty = "375.0",
            price = "150.0",
            timestamp = 1_700_000_000L,
          ),
        ),
      )
    assertFalse(trade.isBuy)
    assertEquals(2.5, trade.size, 1e-6)
    assertEquals(1_700_000_000_000L, trade.timeMs)

    val fill =
      PhoenixMappers.toFill(
        FillRecord(
          marketSymbol = "SOL-PERP",
          fillId = "fill-1",
          timestamp = 1_700_000_000L,
          baseLotsBefore = "0",
          baseLotsAfter = "1000",
          baseLotsDelta = "1000",
          price = "150.0",
          fees = "0.05",
          realizedPnl = "0",
          orderSequenceNumber = 42L,
        ),
        baseDecimals = 3,
      )
    assertEquals(FillDirection.OPEN_LONG, fill.direction)
    assertEquals(1.0, fill.size, 1e-6)
    assertEquals(150.0, fill.price, 1e-6)

    val funding =
      PhoenixMappers.toFundingPayment(
        TraderFundingHistoryEvent(
          symbol = "SOL-PERP",
          timestamp = 1_700_000_000L,
          fundingPayment = "-1.25",
          fundingRatePercentage = "0.01",
          positionSize = "10",
          positionSide = "long",
        ),
      )
    assertEquals("SOL-PERP", funding.marketId)
    assertEquals(-1.25, funding.amount, 1e-6)
    assertEquals(10.0, funding.size, 1e-6)
  }
}
