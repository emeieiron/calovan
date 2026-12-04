package xyz.mcxross.flare.phoenix

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import xyz.mcxross.flare.phoenix.model.ExchangeMarketSnapshot
import xyz.mcxross.flare.phoenix.model.PhoenixDirection
import xyz.mcxross.flare.phoenix.model.PhoenixSelfTradeBehavior
import xyz.mcxross.flare.phoenix.model.PhoenixSide
import xyz.mcxross.flare.phoenix.model.PhoenixStopLossOrderKind
import xyz.mcxross.flare.phoenix.tx.PhoenixCancelId
import xyz.mcxross.flare.phoenix.tx.PhoenixInstructions
import xyz.mcxross.flare.phoenix.tx.PhoenixIocOrderPacket
import xyz.mcxross.flare.phoenix.tx.PhoenixLimitOrderPacket
import xyz.mcxross.flare.phoenix.tx.PhoenixPdas
import xyz.mcxross.flare.phoenix.tx.PhoenixPostOnlyOrderPacket
import xyz.mcxross.flare.phoenix.tx.PhoenixResolvedExchangeAccounts
import xyz.mcxross.flare.phoenix.tx.PhoenixTraderAccountCodec
import xyz.mcxross.flare.phoenix.tx.PhoenixTriggerOrderParams
import xyz.mcxross.flare.solana.BorshReader
import xyz.mcxross.flare.solana.BorshWriter
import xyz.mcxross.flare.solana.SolanaAddress
import xyz.mcxross.flare.solana.SolanaProgramIds

class PhoenixInstructionsTest {
  private val phoenixProgram = SolanaAddress.parse(PhoenixProgramIds.PHOENIX_PROGRAM)
  private val logAuthority = SolanaAddress.parse(PhoenixProgramIds.PHOENIX_LOG_AUTHORITY)
  private val globalConfig = SolanaAddress.parse(PhoenixProgramIds.PHOENIX_GLOBAL_CONFIG)
  private val usdcMint = SolanaAddress.parse(PhoenixProgramIds.USDC_MINT)

  private fun addr(seedByte: Int): SolanaAddress =
    SolanaAddress.fromBytes(ByteArray(32) { seedByte.toByte() })

  private fun sampleExchange(): PhoenixResolvedExchangeAccounts =
    PhoenixResolvedExchangeAccounts(
      phoenixProgram = phoenixProgram,
      logAuthority = logAuthority,
      globalConfig = globalConfig,
      canonicalMint = addr(10),
      usdcMint = usdcMint,
      globalVault = addr(11),
      perpAssetMap = addr(12),
      globalTraderIndex = listOf(addr(13), addr(14)),
      activeTraderBuffer = listOf(addr(15)),
      withdrawQueue = addr(16),
      rootAuthority = addr(17),
    )

  private fun sampleMarket(): ExchangeMarketSnapshot =
    ExchangeMarketSnapshot(
      symbol = "SOL-PERP",
      assetId = 0,
      marketPubkey = addr(20).base58,
      splinePubkey = addr(21).base58,
      tickSize = 100L,
      baseLotsDecimals = 2,
    )

  @Test
  fun derivesCanonicalMainnetPdasMatchingRisePublicConstants() = runTest {
    assertEquals(PhoenixProgramIds.PHOENIX_LOG_AUTHORITY, PhoenixPdas.logAuthority().base58)
    assertEquals(PhoenixProgramIds.PHOENIX_GLOBAL_CONFIG, PhoenixPdas.globalConfiguration().base58)

    val trader0 = PhoenixPdas.traderSubaccount(addr(1), traderPdaIndex = 0, subaccountIndex = 0)
    val trader1 = PhoenixPdas.traderSubaccount(addr(1), traderPdaIndex = 0, subaccountIndex = 1)
    assertTrue(trader0 != trader1)
  }

  @Test
  fun encodesLimitPostOnlyMarketAndCancelInstructionsExactBorsh() {
    val exchange = sampleExchange()
    val market = sampleMarket()
    val signer = addr(30)
    val traderPda = addr(31)

    val limitIx =
      PhoenixInstructions.buildPlaceLimitOrderIx(
        exchange = exchange,
        market = market,
        signerAuthority = signer,
        traderAccount = traderPda,
        packet =
          PhoenixLimitOrderPacket(
            side = PhoenixSide.Bid,
            priceInTicks = 15_050L,
            numBaseLots = 25L,
            selfTradeBehavior = PhoenixSelfTradeBehavior.Abort,
            matchLimit = 100L,
            clientOrderIdLo = 42L,
            clientOrderIdHi = 0L,
            lastValidSlot = null,
            orderFlags = PhoenixOrderFlags.REDUCE_ONLY,
            cancelExisting = true,
          ),
      )
    assertEquals(11, limitIx.accounts.size)
    assertTrue(limitIx.accounts[3].isSigner && !limitIx.accounts[3].isWritable)
    val r1 = BorshReader(limitIx.data)
    assertContentEquals(PhoenixDiscriminants.PLACE_LIMIT_ORDER, r1.fixedBytes(8))
    assertEquals(1, r1.u8()) // OrderPacketKind::Limit
    assertEquals(0, r1.u8()) // Bid
    assertEquals(15_050uL, r1.u64())
    assertEquals(25uL, r1.u64())
    assertEquals(0, r1.u8()) // Abort
    assertEquals(100uL, r1.option { u64() })
    assertEquals(42uL, r1.u64())
    assertEquals(0uL, r1.u64())
    assertEquals(null, r1.option { u64() })
    assertEquals(128, r1.u8())
    assertEquals(true, r1.bool())
    assertEquals(0, r1.remaining)

    val postOnlyIx =
      PhoenixInstructions.buildPlacePostOnlyOrderIx(
        exchange = exchange,
        market = market,
        signerAuthority = signer,
        traderAccount = traderPda,
        packet =
          PhoenixPostOnlyOrderPacket(
            side = PhoenixSide.Ask,
            priceInTicks = 15_100L,
            numBaseLots = 10L,
            slide = true,
          ),
      )
    val r2 = BorshReader(postOnlyIx.data)
    assertContentEquals(PhoenixDiscriminants.PLACE_LIMIT_ORDER, r2.fixedBytes(8))
    assertEquals(0, r2.u8()) // PostOnly
    assertEquals(1, r2.u8()) // Ask
    assertEquals(15_100uL, r2.u64())
    assertEquals(10uL, r2.u64())

    val mktIx =
      PhoenixInstructions.buildPlaceMarketOrderIx(
        exchange = exchange,
        market = market,
        signerAuthority = signer,
        traderAccount = traderPda,
        packet =
          PhoenixIocOrderPacket(
            side = PhoenixSide.Bid,
            priceInTicks = 15_500L,
            numBaseLots = 50L,
            minBaseLotsToFill = 1L,
            minQuoteLotsToFill = 1L,
          ),
      )
    val r3 = BorshReader(mktIx.data)
    assertContentEquals(PhoenixDiscriminants.PLACE_MARKET_ORDER, r3.fixedBytes(8))
    assertEquals(2, r3.u8()) // IOC
    assertEquals(0, r3.u8())
    assertEquals(15_500uL, r3.option { u64() })
    assertEquals(50uL, r3.u64())
    assertEquals(null, r3.option { u64() })
    assertEquals(1uL, r3.u64())
    assertEquals(1uL, r3.u64())

    val cancelByIdIx =
      PhoenixInstructions.buildCancelOrdersByIdIx(
        exchange = exchange,
        market = market,
        signerAuthority = signer,
        traderAccount = traderPda,
        orderIds = listOf(PhoenixCancelId(priceInTicks = 15_050L, orderSequenceNumber = 999L)),
      )
    val r4 = BorshReader(cancelByIdIx.data)
    assertContentEquals(PhoenixDiscriminants.CANCEL_ORDERS_BY_ID, r4.fixedBytes(8))
    assertEquals(1L, r4.u32())
    assertEquals(0L, r4.u32())
    assertEquals(15_050uL, r4.u64())
    assertEquals(999uL, r4.u64())
    assertEquals(0, r4.remaining)

    val cancelAllIx = PhoenixInstructions.buildCancelAllIx(exchange, market, signer, traderPda)
    assertContentEquals(PhoenixDiscriminants.CANCEL_ALL, cancelAllIx.data)
  }

  @Test
  fun buildsUsdcEmberDepositAndWithdrawBundlesAndDelegateAndFlightWrap() = runTest {
    val exchange = sampleExchange()
    val market = sampleMarket()
    val owner = addr(40)
    val delegate = addr(41)
    val traderPda = PhoenixPdas.traderSubaccount(owner)

    // Deposit bundle = 3 instructions (Create canonical ATA + EmberDeposit + DepositFunds)
    val depositIxs =
      PhoenixInstructions.buildUsdcDepositIxs(
        exchange = exchange,
        traderAuthority = owner,
        traderAccount = traderPda,
        amountQuoteLots = 50_000_000L,
      )
    assertEquals(3, depositIxs.size)
    assertEquals(
      SolanaProgramIds.ASSOCIATED_TOKEN,
      SolanaAddress.fromBytes(depositIxs[0].programId.bytes).base58,
    )
    assertEquals(
      PhoenixProgramIds.EMBER_PROGRAM,
      SolanaAddress.fromBytes(depositIxs[1].programId.bytes).base58,
    )
    assertEquals(
      PhoenixProgramIds.PHOENIX_PROGRAM,
      SolanaAddress.fromBytes(depositIxs[2].programId.bytes).base58,
    )
    assertContentEquals(PhoenixDiscriminants.EMBER_DEPOSIT, depositIxs[1].data.copyOfRange(0, 8))
    assertEquals(50_000_000uL, BorshReader(depositIxs[1].data.copyOfRange(8, 16)).u64())

    // Withdraw bundle = 5 instructions (Create canonical ATA + Approve + Create USDC ATA +
    // WithdrawFunds + EmberWithdraw)
    val withdrawIxs =
      PhoenixInstructions.buildUsdcWithdrawIxs(
        exchange = exchange,
        traderAuthority = owner,
        traderAccount = traderPda,
        amountQuoteLots = 25_000_000L,
      )
    assertEquals(5, withdrawIxs.size)
    assertEquals(
      SolanaProgramIds.SPL_TOKEN,
      SolanaAddress.fromBytes(withdrawIxs[1].programId.bytes).base58,
    )
    assertEquals(4, withdrawIxs[1].data[0].toInt()) // SPL Token Approve
    assertEquals(
      PhoenixProgramIds.EMBER_PROGRAM,
      SolanaAddress.fromBytes(withdrawIxs[4].programId.bytes).base58,
    )
    assertEquals(17, withdrawIxs[4].data.size) // 8 disc + 1 Some + 8 u64
    assertEquals(1, withdrawIxs[4].data[8].toInt())

    // DelegateTrader instruction
    val delegateIx =
      PhoenixInstructions.buildDelegateTraderIx(
        exchange = exchange,
        traderWallet = owner,
        traderAccount = traderPda,
        newPositionAuthority = delegate,
      )
    assertEquals(6, delegateIx.accounts.size)
    assertContentEquals(PhoenixDiscriminants.DELEGATE_TRADER, delegateIx.data)

    // Flight proxy wrap: owner-signed (no tail) vs delegated signer (with 2-account tail) vs
    // passthrough
    val innerOrder =
      PhoenixInstructions.buildPlaceMarketOrderIx(
        exchange = exchange,
        market = market,
        signerAuthority = owner,
        traderAccount = traderPda,
        packet = PhoenixIocOrderPacket(side = PhoenixSide.Bid, numBaseLots = 10L),
      )
    val builderAuth = addr(50)
    val ownerWrapped =
      PhoenixInstructions.tryWrapWithFlightProxyIx(
        innerInstruction = innerOrder,
        exchange = exchange,
        signerAuthority = owner,
        builderAuthority = builderAuth,
        usePositionAuthority = false,
      )
    assertEquals(
      PhoenixProgramIds.FLIGHT_PROGRAM,
      SolanaAddress.fromBytes(ownerWrapped.programId.bytes).base58,
    )
    assertEquals(6 + innerOrder.accounts.size, ownerWrapped.accounts.size)
    assertContentEquals(
      PhoenixDiscriminants.FLIGHT_PROXY_INSTRUCTION,
      ownerWrapped.data.copyOfRange(0, 8),
    )

    val delegatedWrapped =
      PhoenixInstructions.tryWrapWithFlightProxyIx(
        innerInstruction = innerOrder,
        exchange = exchange,
        signerAuthority = delegate,
        builderAuthority = builderAuth,
        usePositionAuthority = true,
        feeBpsOverride = 2L,
      )
    assertEquals(6 + innerOrder.accounts.size + 2, delegatedWrapped.accounts.size)
    assertContentEquals(
      PhoenixDiscriminants.FLIGHT_PROXY_INSTRUCTION_WITH_FEE_OVERRIDE,
      delegatedWrapped.data.copyOfRange(0, 8),
    )

    // Non-routable instruction passes through unwrapped
    val cancelIx = PhoenixInstructions.buildCancelAllIx(exchange, market, owner, traderPda)
    val passthrough =
      PhoenixInstructions.tryWrapWithFlightProxyIx(
        innerInstruction = cancelIx,
        exchange = exchange,
        signerAuthority = owner,
        builderAuthority = builderAuth,
      )
    assertEquals(
      PhoenixProgramIds.PHOENIX_PROGRAM,
      SolanaAddress.fromBytes(passthrough.programId.bytes).base58,
    )

    // Conditional order TP/SL builder
    val condPda = PhoenixPdas.conditionalOrders(traderPda)
    val condIx =
      PhoenixInstructions.buildPlacePositionConditionalOrderIx(
        exchange = exchange,
        market = market,
        payer = owner,
        signerAuthority = owner,
        traderAccount = traderPda,
        conditionalOrdersAccount = condPda,
        lessTrigger =
          PhoenixTriggerOrderParams(
            triggerDirection = PhoenixDirection.LessThan,
            tradeSide = PhoenixSide.Ask,
            orderKind = PhoenixStopLossOrderKind.IOC,
            triggerPriceTicks = 14_000L,
            executionPriceTicks = 13_900L,
          ),
        sizePercent = 100,
      )
    assertContentEquals(
      PhoenixDiscriminants.PLACE_POSITION_CONDITIONAL_ORDER,
      condIx.data.copyOfRange(0, 8),
    )
  }

  @Test
  fun decodesOnChainTraderAccountHeaderFlagsAndPositionAuthority() {
    val key = addr(60)
    val authority = addr(61)
    val delegate = addr(62)
    val raw =
      BorshWriter(160)
        .fixedBytes(PhoenixDiscriminants.ACCOUNT_TRADER)
        .u64(10L)
        .u64(1000L)
        .fixedBytes(key.toByteArray())
        .fixedBytes(authority.toByteArray())
        .i64(500_000_000L)
        .u32(
          PhoenixCapabilityFlags.CAN_DEPOSIT.toLong() or
            PhoenixCapabilityFlags.CAN_PLACE_LIMIT_ORDER.toLong(),
        )
        .fixedBytes(byteArrayOf(0, 1, 0, 0))
        .fixedBytes(ByteArray(8))
        .u32(128L)
        .u32(0L)
        .fixedBytes(delegate.toByteArray())
        .u16(0)
        .u8(0)
        .u8(0)
        .toByteArray()

    val decoded = PhoenixTraderAccountCodec.decodeHeader(raw)
    assertEquals(key.base58, decoded.traderPda)
    assertEquals(authority.base58, decoded.authority)
    assertEquals(delegate.base58, decoded.positionAuthority)
    assertEquals(500_000_000L, decoded.quoteLotCollateral)
    assertEquals(128, decoded.maxPositions)
    assertTrue(decoded.canDeposit)

    // Clear CAN_DEPOSIT bit -> canDeposit is false
    val unactivated = raw.copyOf()
    unactivated[96] = 0
    assertFalse(PhoenixTraderAccountCodec.decodeHeader(unactivated).canDeposit)
  }
}
