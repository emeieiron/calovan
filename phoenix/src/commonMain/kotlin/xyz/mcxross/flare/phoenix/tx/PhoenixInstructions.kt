package xyz.mcxross.flare.phoenix.tx

import com.solana.publickey.SolanaPublicKey
import com.solana.transaction.AccountMeta
import com.solana.transaction.TransactionInstruction
import xyz.mcxross.flare.phoenix.PhoenixDiscriminants
import xyz.mcxross.flare.phoenix.PhoenixOrderFlags
import xyz.mcxross.flare.phoenix.PhoenixProgramIds
import xyz.mcxross.flare.phoenix.PhoenixUnits
import xyz.mcxross.flare.phoenix.model.ApiInstructionResponse
import xyz.mcxross.flare.phoenix.model.ExchangeMarketSnapshot
import xyz.mcxross.flare.phoenix.model.ExchangeStateSnapshot
import xyz.mcxross.flare.phoenix.model.PhoenixDirection
import xyz.mcxross.flare.phoenix.model.PhoenixSelfTradeBehavior
import xyz.mcxross.flare.phoenix.model.PhoenixSide
import xyz.mcxross.flare.phoenix.model.PhoenixStopLossOrderKind
import xyz.mcxross.flare.solana.BorshWriter
import xyz.mcxross.flare.solana.SolanaAddress
import xyz.mcxross.flare.solana.SolanaProgramIds

data class PhoenixCancelId(
  val priceInTicks: Long,
  val orderSequenceNumber: Long,
  val nodePointer: Long = 0L,
)

data class PhoenixPostOnlyOrderPacket(
  val side: PhoenixSide,
  val priceInTicks: Long,
  val numBaseLots: Long,
  val clientOrderIdLo: Long = 0L,
  val clientOrderIdHi: Long = 0L,
  val slide: Boolean = false,
  val lastValidSlot: Long? = null,
  val orderFlags: Int = PhoenixOrderFlags.NONE,
  val cancelExisting: Boolean = false,
)

data class PhoenixLimitOrderPacket(
  val side: PhoenixSide,
  val priceInTicks: Long,
  val numBaseLots: Long,
  val selfTradeBehavior: PhoenixSelfTradeBehavior = PhoenixSelfTradeBehavior.Abort,
  val matchLimit: Long? = null,
  val clientOrderIdLo: Long = 0L,
  val clientOrderIdHi: Long = 0L,
  val lastValidSlot: Long? = null,
  val orderFlags: Int = PhoenixOrderFlags.NONE,
  val cancelExisting: Boolean = false,
)

data class PhoenixIocOrderPacket(
  val side: PhoenixSide,
  val priceInTicks: Long? = null,
  val numBaseLots: Long,
  val numQuoteLots: Long? = null,
  val minBaseLotsToFill: Long = 0L,
  val minQuoteLotsToFill: Long = 0L,
  val selfTradeBehavior: PhoenixSelfTradeBehavior = PhoenixSelfTradeBehavior.Abort,
  val matchLimit: Long? = null,
  val clientOrderIdLo: Long = 0L,
  val clientOrderIdHi: Long = 0L,
  val lastValidSlot: Long? = null,
  val orderFlags: Int = PhoenixOrderFlags.NONE,
  val cancelExisting: Boolean = false,
)

data class PhoenixTriggerOrderParams(
  val triggerDirection: PhoenixDirection,
  val tradeSide: PhoenixSide,
  val orderKind: PhoenixStopLossOrderKind,
  val triggerPriceTicks: Long,
  val executionPriceTicks: Long,
)

data class PhoenixResolvedExchangeAccounts(
  val phoenixProgram: SolanaAddress,
  val logAuthority: SolanaAddress,
  val globalConfig: SolanaAddress,
  val canonicalMint: SolanaAddress,
  val usdcMint: SolanaAddress,
  val globalVault: SolanaAddress,
  val perpAssetMap: SolanaAddress,
  val globalTraderIndex: List<SolanaAddress>,
  val activeTraderBuffer: List<SolanaAddress>,
  val withdrawQueue: SolanaAddress,
  val rootAuthority: SolanaAddress?,
) {
  companion object {
    suspend fun fromSnapshot(exchange: ExchangeStateSnapshot): PhoenixResolvedExchangeAccounts {
      val program = SolanaAddress.parse(exchange.programId)
      val logAuth = PhoenixPdas.logAuthority(program)
      return PhoenixResolvedExchangeAccounts(
        phoenixProgram = program,
        logAuthority = logAuth,
        globalConfig = SolanaAddress.parse(exchange.globalConfig),
        canonicalMint = SolanaAddress.parse(exchange.canonicalMint),
        usdcMint = SolanaAddress.parse(exchange.usdcMint),
        globalVault = SolanaAddress.parse(exchange.globalVault),
        perpAssetMap = SolanaAddress.parse(exchange.perpAssetMap),
        globalTraderIndex = exchange.globalTraderIndex.map { SolanaAddress.parse(it) },
        activeTraderBuffer = exchange.activeTraderBuffer.map { SolanaAddress.parse(it) },
        withdrawQueue = SolanaAddress.parse(exchange.withdrawQueue),
        rootAuthority =
          exchange.currentAuthorities.rootAuthority
            .takeIf { it.isNotBlank() }
            ?.let {
              SolanaAddress.parse(it)
            },
      )
    }
  }
}

/**
 * Exact Borsh instruction builders for Phoenix Perpetuals, Ember (USDC wrap/unwrap), and Flight
 * (optional builder-fee proxy), verified byte-for-byte against `Ellipsis-Labs/rise-public`.
 */
object PhoenixInstructions {
  private val SYSTEM_PROGRAM = SolanaAddress.parse(SolanaProgramIds.SYSTEM_PROGRAM)
  private val SPL_TOKEN = SolanaAddress.parse(SolanaProgramIds.SPL_TOKEN)
  private val SPL_ATA = SolanaAddress.parse(SolanaProgramIds.ASSOCIATED_TOKEN)
  private val EMBER_PROGRAM = SolanaAddress.parse(PhoenixProgramIds.EMBER_PROGRAM)
  private val FLIGHT_PROGRAM = SolanaAddress.parse(PhoenixProgramIds.FLIGHT_PROGRAM)

  /** Converts a server-built Phoenix API instruction (e.g. `build-register-ixs` or `v1/ix`). */
  fun fromApiInstruction(ix: ApiInstructionResponse): TransactionInstruction =
    TransactionInstruction(
      programId = SolanaAddress.parse(ix.programId).toPublicKey(),
      accounts =
        ix.keys.map { meta ->
          AccountMeta(
            publicKey = SolanaAddress.parse(meta.pubkey).toPublicKey(),
            isSigner = meta.isSigner,
            isWritable = meta.isWritable,
          )
        },
      data = ByteArray(ix.data.size) { idx -> ix.data[idx].toByte() },
    )

  fun buildRegisterTraderIx(
    exchange: PhoenixResolvedExchangeAccounts,
    payer: SolanaAddress,
    traderAuthority: SolanaAddress,
    traderAccount: SolanaAddress,
    maxPositions: Int = 128,
    traderPreferenceBits: Int = 0,
    traderPdaIndex: Int = 0,
    subaccountIndex: Int = 0,
  ): TransactionInstruction {
    require(maxPositions in 1..128) { "maxPositions must be in 1..128" }
    require(traderPdaIndex in 0..255) { "traderPdaIndex must be in 0..255" }
    require(subaccountIndex in 0..100) { "subaccountIndex must be in 0..100" }
    val data =
      BorshWriter(18)
        .fixedBytes(PhoenixDiscriminants.REGISTER_TRADER)
        .u32(maxPositions.toLong())
        .u32(traderPreferenceBits.toLong() and 0xFFFF_FFFFL)
        .u8(traderPdaIndex)
        .u8(subaccountIndex)
        .toByteArray()
    return TransactionInstruction(
      programId = exchange.phoenixProgram.toPublicKey(),
      accounts =
        listOf(
          ro(exchange.phoenixProgram),
          ro(exchange.logAuthority),
          ro(exchange.globalConfig),
          ws(payer),
          ro(traderAuthority),
          w(traderAccount),
          ro(SYSTEM_PROGRAM),
        ),
      data = data,
    )
  }

  /**
   * Builds `SetTraderCapabilitiesDelegated` enabling all 6 trader capabilities (matching
   * `OnboardTraderDelegated` in `rise-public`).
   */
  fun buildOnboardTraderDelegatedIx(
    exchange: PhoenixResolvedExchangeAccounts,
    onboarderAuthority: SolanaAddress,
    permissionAccount: SolanaAddress,
    traderAccount: SolanaAddress,
    extraReadonlySigner: SolanaAddress? = null,
  ): TransactionInstruction {
    require(exchange.globalTraderIndex.isNotEmpty()) { "globalTraderIndex cannot be empty" }
    require(exchange.activeTraderBuffer.isNotEmpty()) { "activeTraderBuffer cannot be empty" }
    // ALL_TRADER_CAPABILITY_TOGGLES order from
    // rise-public/ts/src/core/ixBuilders/OnboardTraderDelegated/codec.ts
    val targets = intArrayOf(0, 1, 3, 2, 4, 5)
    val writer =
      BorshWriter(8 + 4 + targets.size * 2)
        .fixedBytes(PhoenixDiscriminants.SET_TRADER_CAPABILITIES_DELEGATED)
        .u32(targets.size.toLong())
    for (target in targets) {
      writer.u8(target)
      writer.bool(true)
    }
    val accounts = buildList {
      add(ro(exchange.phoenixProgram))
      add(ro(exchange.logAuthority))
      add(ro(exchange.globalConfig))
      add(rs(onboarderAuthority))
      add(w(permissionAccount))
      add(w(traderAccount))
      exchange.globalTraderIndex.forEach { add(w(it)) }
      exchange.activeTraderBuffer.forEach { add(w(it)) }
      if (extraReadonlySigner != null) add(rs(extraReadonlySigner))
    }
    return TransactionInstruction(
      programId = exchange.phoenixProgram.toPublicKey(),
      accounts = accounts,
      data = writer.toByteArray(),
    )
  }

  /**
   * Authorizes [newPositionAuthority] as the trader's delegated trading key (or revokes delegation
   * by passing the owner's [traderWallet] as [newPositionAuthority]).
   */
  fun buildDelegateTraderIx(
    exchange: PhoenixResolvedExchangeAccounts,
    traderWallet: SolanaAddress,
    traderAccount: SolanaAddress,
    newPositionAuthority: SolanaAddress,
  ): TransactionInstruction =
    TransactionInstruction(
      programId = exchange.phoenixProgram.toPublicKey(),
      accounts =
        listOf(
          ro(exchange.phoenixProgram),
          ro(exchange.logAuthority),
          ro(exchange.globalConfig),
          rs(traderWallet),
          w(traderAccount),
          ro(newPositionAuthority),
        ),
      data = PhoenixDiscriminants.DELEGATE_TRADER.copyOf(),
    )

  fun buildCreateAssociatedTokenAccountIdempotentIx(
    payer: SolanaAddress,
    ataAddress: SolanaAddress,
    owner: SolanaAddress,
    mint: SolanaAddress,
    tokenProgram: SolanaAddress = SPL_TOKEN,
  ): TransactionInstruction =
    TransactionInstruction(
      programId = SPL_ATA.toPublicKey(),
      accounts =
        listOf(
          ws(payer),
          w(ataAddress),
          ro(owner),
          ro(mint),
          ro(SYSTEM_PROGRAM),
          ro(tokenProgram),
        ),
      data = byteArrayOf(1),
    )

  fun buildSplTokenApproveIx(
    owner: SolanaAddress,
    tokenAccount: SolanaAddress,
    delegate: SolanaAddress,
    amount: Long,
  ): TransactionInstruction {
    require(amount > 0L) { "Approve amount must be > 0" }
    val data = BorshWriter(9).u8(4).u64(amount).toByteArray()
    return TransactionInstruction(
      programId = SPL_TOKEN.toPublicKey(),
      accounts = listOf(w(tokenAccount), ro(delegate), rs(owner)),
      data = data,
    )
  }

  /** Wraps USDC into Phoenix's canonical quote collateral token via Ember. */
  fun buildEmberDepositIx(
    owner: SolanaAddress,
    usdcMint: SolanaAddress,
    canonicalMint: SolanaAddress,
    usdcTokenAccount: SolanaAddress,
    phoenixTokenAccount: SolanaAddress,
    emberState: SolanaAddress,
    emberVault: SolanaAddress,
    amount: Long,
    emberProgram: SolanaAddress = EMBER_PROGRAM,
  ): TransactionInstruction {
    require(amount > 0L) { "Ember deposit amount must be > 0" }
    val data =
      BorshWriter(16).fixedBytes(PhoenixDiscriminants.EMBER_DEPOSIT).u64(amount).toByteArray()
    return TransactionInstruction(
      programId = emberProgram.toPublicKey(),
      accounts =
        listOf(
          rs(owner),
          ro(emberState),
          ro(usdcMint),
          w(canonicalMint),
          w(usdcTokenAccount),
          w(phoenixTokenAccount),
          w(emberVault),
          ro(SPL_TOKEN),
        ),
      data = data,
    )
  }

  /** Unwraps Phoenix's canonical quote collateral token back into USDC via Ember. */
  fun buildEmberWithdrawIx(
    owner: SolanaAddress,
    usdcMint: SolanaAddress,
    canonicalMint: SolanaAddress,
    usdcTokenAccount: SolanaAddress,
    phoenixTokenAccount: SolanaAddress,
    emberState: SolanaAddress,
    emberVault: SolanaAddress,
    amount: Long?,
    emberProgram: SolanaAddress = EMBER_PROGRAM,
  ): TransactionInstruction {
    if (amount != null) require(amount > 0L) { "Ember withdraw amount must be > 0" }
    val writer = BorshWriter(17).fixedBytes(PhoenixDiscriminants.EMBER_WITHDRAW)
    writer.option(amount) { u64(it) }
    return TransactionInstruction(
      programId = emberProgram.toPublicKey(),
      accounts =
        listOf(
          rs(owner),
          ro(emberState),
          ro(usdcMint),
          w(canonicalMint),
          w(usdcTokenAccount),
          w(phoenixTokenAccount),
          w(emberVault),
          ro(SPL_TOKEN),
        ),
      data = writer.toByteArray(),
    )
  }

  fun buildDepositFundsIx(
    exchange: PhoenixResolvedExchangeAccounts,
    traderAuthority: SolanaAddress,
    traderTokenAccount: SolanaAddress,
    traderAccount: SolanaAddress,
    amount: Long,
    permissionAccount: SolanaAddress? = null,
  ): TransactionInstruction {
    require(amount > 0L) { "Deposit amount must be > 0" }
    val data =
      BorshWriter(16).fixedBytes(PhoenixDiscriminants.DEPOSIT_FUNDS).u64(amount).toByteArray()
    val accounts = buildList {
      add(ro(exchange.phoenixProgram))
      add(ro(exchange.logAuthority))
      add(w(exchange.globalConfig))
      add(rs(traderAuthority))
      add(w(traderTokenAccount))
      add(w(traderAccount))
      add(w(exchange.globalVault))
      add(ro(SPL_TOKEN))
      exchange.globalTraderIndex.forEach { add(w(it)) }
      exchange.activeTraderBuffer.forEach { add(w(it)) }
      if (permissionAccount != null) add(w(permissionAccount))
    }
    return TransactionInstruction(
      programId = exchange.phoenixProgram.toPublicKey(),
      accounts = accounts,
      data = data,
    )
  }

  fun buildWithdrawFundsIx(
    exchange: PhoenixResolvedExchangeAccounts,
    traderAuthority: SolanaAddress,
    traderAccount: SolanaAddress,
    destinationTokenAccount: SolanaAddress,
    amount: Long,
  ): TransactionInstruction {
    require(amount > 0L) { "Withdraw amount must be > 0" }
    val data =
      BorshWriter(16).fixedBytes(PhoenixDiscriminants.WITHDRAW_FUNDS).u64(amount).toByteArray()
    val accounts = buildList {
      add(ro(exchange.phoenixProgram))
      add(ro(exchange.logAuthority))
      add(w(exchange.globalConfig))
      add(rs(traderAuthority))
      add(w(traderAccount))
      add(w(exchange.perpAssetMap))
      add(w(exchange.globalVault))
      add(w(destinationTokenAccount))
      add(ro(SPL_TOKEN))
      exchange.globalTraderIndex.forEach { add(w(it)) }
      exchange.activeTraderBuffer.forEach { add(w(it)) }
      add(w(exchange.withdrawQueue))
    }
    return TransactionInstruction(
      programId = exchange.phoenixProgram.toPublicKey(),
      accounts = accounts,
      data = data,
    )
  }

  /**
   * Complete 3-instruction USDC deposit bundle matching `buildDepositIxsResolved`:
   * 1. Create canonical mint ATA idempotently
   * 2. Ember deposit (USDC -> canonical collateral token)
   * 3. Phoenix `DepositFunds` (canonical token -> Phoenix margin account)
   */
  suspend fun buildUsdcDepositIxs(
    exchange: PhoenixResolvedExchangeAccounts,
    traderAuthority: SolanaAddress,
    traderAccount: SolanaAddress,
    amountQuoteLots: Long,
    feePayer: SolanaAddress = traderAuthority,
  ): List<TransactionInstruction> {
    val usdcAta = PhoenixPdas.associatedTokenAccount(traderAuthority, exchange.usdcMint)
    val phoenixAta = PhoenixPdas.associatedTokenAccount(traderAuthority, exchange.canonicalMint)
    val emberState = PhoenixPdas.emberState(exchange.phoenixProgram)
    val emberVault = PhoenixPdas.emberVault(exchange.phoenixProgram)
    return listOf(
      buildCreateAssociatedTokenAccountIdempotentIx(
        payer = feePayer,
        ataAddress = phoenixAta,
        owner = traderAuthority,
        mint = exchange.canonicalMint,
      ),
      buildEmberDepositIx(
        owner = traderAuthority,
        usdcMint = exchange.usdcMint,
        canonicalMint = exchange.canonicalMint,
        usdcTokenAccount = usdcAta,
        phoenixTokenAccount = phoenixAta,
        emberState = emberState,
        emberVault = emberVault,
        amount = amountQuoteLots,
      ),
      buildDepositFundsIx(
        exchange = exchange,
        traderAuthority = traderAuthority,
        traderTokenAccount = phoenixAta,
        traderAccount = traderAccount,
        amount = amountQuoteLots,
      ),
    )
  }

  /**
   * Complete 5-instruction USDC withdrawal bundle matching `buildWithdrawIxsResolved`:
   * 1. Create canonical mint ATA idempotently
   * 2. SPL approve Ember state delegate on canonical mint ATA
   * 3. Create USDC ATA idempotently
   * 4. Phoenix `WithdrawFunds` (Phoenix margin -> canonical mint ATA)
   * 5. Ember withdraw (canonical token -> USDC ATA)
   */
  suspend fun buildUsdcWithdrawIxs(
    exchange: PhoenixResolvedExchangeAccounts,
    traderAuthority: SolanaAddress,
    traderAccount: SolanaAddress,
    amountQuoteLots: Long,
    feePayer: SolanaAddress = traderAuthority,
  ): List<TransactionInstruction> {
    val usdcAta = PhoenixPdas.associatedTokenAccount(traderAuthority, exchange.usdcMint)
    val phoenixAta = PhoenixPdas.associatedTokenAccount(traderAuthority, exchange.canonicalMint)
    val emberState = PhoenixPdas.emberState(exchange.phoenixProgram)
    val emberVault = PhoenixPdas.emberVault(exchange.phoenixProgram)
    return listOf(
      buildCreateAssociatedTokenAccountIdempotentIx(
        payer = feePayer,
        ataAddress = phoenixAta,
        owner = traderAuthority,
        mint = exchange.canonicalMint,
      ),
      buildSplTokenApproveIx(
        owner = traderAuthority,
        tokenAccount = phoenixAta,
        delegate = emberState,
        amount = amountQuoteLots,
      ),
      buildCreateAssociatedTokenAccountIdempotentIx(
        payer = feePayer,
        ataAddress = usdcAta,
        owner = traderAuthority,
        mint = exchange.usdcMint,
      ),
      buildWithdrawFundsIx(
        exchange = exchange,
        traderAuthority = traderAuthority,
        traderAccount = traderAccount,
        destinationTokenAccount = phoenixAta,
        amount = amountQuoteLots,
      ),
      buildEmberWithdrawIx(
        owner = traderAuthority,
        usdcMint = exchange.usdcMint,
        canonicalMint = exchange.canonicalMint,
        usdcTokenAccount = usdcAta,
        phoenixTokenAccount = phoenixAta,
        emberState = emberState,
        emberVault = emberVault,
        amount = amountQuoteLots,
      ),
    )
  }

  fun buildPlacePostOnlyOrderIx(
    exchange: PhoenixResolvedExchangeAccounts,
    market: ExchangeMarketSnapshot,
    signerAuthority: SolanaAddress,
    traderAccount: SolanaAddress,
    packet: PhoenixPostOnlyOrderPacket,
  ): TransactionInstruction {
    val data =
      BorshWriter(64)
        .fixedBytes(PhoenixDiscriminants.PLACE_LIMIT_ORDER)
        .u8(0) // OrderPacketKind::PostOnly
        .u8(packet.side.wireValue)
        .u64(packet.priceInTicks)
        .u64(packet.numBaseLots)
        .u128(packet.clientOrderIdLo, packet.clientOrderIdHi)
        .bool(packet.slide)
        .option(packet.lastValidSlot) { u64(it) }
        .u8(packet.orderFlags)
        .bool(packet.cancelExisting)
        .toByteArray()
    return TransactionInstruction(
      programId = exchange.phoenixProgram.toPublicKey(),
      accounts = marketActionAccounts(exchange, market, signerAuthority, traderAccount),
      data = data,
    )
  }

  fun buildPlaceLimitOrderIx(
    exchange: PhoenixResolvedExchangeAccounts,
    market: ExchangeMarketSnapshot,
    signerAuthority: SolanaAddress,
    traderAccount: SolanaAddress,
    packet: PhoenixLimitOrderPacket,
  ): TransactionInstruction {
    val data =
      BorshWriter(72)
        .fixedBytes(PhoenixDiscriminants.PLACE_LIMIT_ORDER)
        .u8(1) // OrderPacketKind::Limit
        .u8(packet.side.wireValue)
        .u64(packet.priceInTicks)
        .u64(packet.numBaseLots)
        .u8(packet.selfTradeBehavior.wireValue)
        .option(packet.matchLimit) { u64(it) }
        .u128(packet.clientOrderIdLo, packet.clientOrderIdHi)
        .option(packet.lastValidSlot) { u64(it) }
        .u8(packet.orderFlags)
        .bool(packet.cancelExisting)
        .toByteArray()
    return TransactionInstruction(
      programId = exchange.phoenixProgram.toPublicKey(),
      accounts = marketActionAccounts(exchange, market, signerAuthority, traderAccount),
      data = data,
    )
  }

  fun buildPlaceMarketOrderIx(
    exchange: PhoenixResolvedExchangeAccounts,
    market: ExchangeMarketSnapshot,
    signerAuthority: SolanaAddress,
    traderAccount: SolanaAddress,
    packet: PhoenixIocOrderPacket,
  ): TransactionInstruction {
    val data =
      BorshWriter(96)
        .fixedBytes(PhoenixDiscriminants.PLACE_MARKET_ORDER)
        .u8(2) // OrderPacketKind::ImmediateOrCancel
        .u8(packet.side.wireValue)
        .option(packet.priceInTicks) { u64(it) }
        .u64(packet.numBaseLots)
        .option(packet.numQuoteLots) { u64(it) }
        .u64(packet.minBaseLotsToFill)
        .u64(packet.minQuoteLotsToFill)
        .u8(packet.selfTradeBehavior.wireValue)
        .option(packet.matchLimit) { u64(it) }
        .u128(packet.clientOrderIdLo, packet.clientOrderIdHi)
        .option(packet.lastValidSlot) { u64(it) }
        .u8(packet.orderFlags)
        .bool(packet.cancelExisting)
        .toByteArray()
    return TransactionInstruction(
      programId = exchange.phoenixProgram.toPublicKey(),
      accounts = marketActionAccounts(exchange, market, signerAuthority, traderAccount),
      data = data,
    )
  }

  fun buildCancelOrdersByIdIx(
    exchange: PhoenixResolvedExchangeAccounts,
    market: ExchangeMarketSnapshot,
    signerAuthority: SolanaAddress,
    traderAccount: SolanaAddress,
    orderIds: List<PhoenixCancelId>,
  ): TransactionInstruction {
    require(orderIds.isNotEmpty() && orderIds.size <= 100) {
      "CancelOrdersById requires 1..100 order IDs"
    }
    val writer =
      BorshWriter(12 + orderIds.size * 20)
        .fixedBytes(PhoenixDiscriminants.CANCEL_ORDERS_BY_ID)
        .u32(orderIds.size.toLong())
    for (id in orderIds) {
      writer.u32(id.nodePointer)
      writer.u64(id.priceInTicks)
      writer.u64(id.orderSequenceNumber)
    }
    return TransactionInstruction(
      programId = exchange.phoenixProgram.toPublicKey(),
      accounts = marketActionAccounts(exchange, market, signerAuthority, traderAccount),
      data = writer.toByteArray(),
    )
  }

  fun buildCancelAllIx(
    exchange: PhoenixResolvedExchangeAccounts,
    market: ExchangeMarketSnapshot,
    signerAuthority: SolanaAddress,
    traderAccount: SolanaAddress,
  ): TransactionInstruction =
    TransactionInstruction(
      programId = exchange.phoenixProgram.toPublicKey(),
      accounts = marketActionAccounts(exchange, market, signerAuthority, traderAccount),
      data = PhoenixDiscriminants.CANCEL_ALL.copyOf(),
    )

  fun buildCreateConditionalOrdersAccountIx(
    exchange: PhoenixResolvedExchangeAccounts,
    payer: SolanaAddress,
    traderAuthority: SolanaAddress,
    traderAccount: SolanaAddress,
    conditionalOrdersAccount: SolanaAddress,
    capacity: Int = 32,
  ): TransactionInstruction {
    require(capacity in 1..191) { "Conditional orders capacity must be in 1..191" }
    val data =
      BorshWriter(9)
        .fixedBytes(PhoenixDiscriminants.CREATE_CONDITIONAL_ORDERS_ACCOUNT)
        .u8(capacity)
        .toByteArray()
    return TransactionInstruction(
      programId = exchange.phoenixProgram.toPublicKey(),
      accounts =
        listOf(
          ro(exchange.phoenixProgram),
          ro(exchange.logAuthority),
          ro(exchange.globalConfig),
          ws(payer),
          ro(traderAuthority),
          ro(traderAccount),
          w(conditionalOrdersAccount),
          ro(SYSTEM_PROGRAM),
        ),
      data = data,
    )
  }

  fun buildPlacePositionConditionalOrderIx(
    exchange: PhoenixResolvedExchangeAccounts,
    market: ExchangeMarketSnapshot,
    payer: SolanaAddress,
    signerAuthority: SolanaAddress,
    traderAccount: SolanaAddress,
    conditionalOrdersAccount: SolanaAddress,
    greaterTrigger: PhoenixTriggerOrderParams? = null,
    lessTrigger: PhoenixTriggerOrderParams? = null,
    sizeBaseLots: Long? = null,
    sizePercent: Int? = null,
  ): TransactionInstruction {
    require(greaterTrigger != null || lessTrigger != null) {
      "At least one trigger direction is required"
    }
    require((sizeBaseLots == null) != (sizePercent == null)) {
      "Exactly one of sizeBaseLots or sizePercent must be provided"
    }
    val writer =
      BorshWriter(80)
        .fixedBytes(PhoenixDiscriminants.PLACE_POSITION_CONDITIONAL_ORDER)
        .u32(market.assetId.toLong())
        .option(greaterTrigger) { writeTriggerParams(it) }
        .option(lessTrigger) { writeTriggerParams(it) }
        .option(sizeBaseLots) { u64(it) }
        .option(sizePercent) { u8(it) }
    val accounts = buildList {
      add(ro(exchange.phoenixProgram))
      add(ro(exchange.logAuthority))
      add(ro(exchange.globalConfig))
      add(ws(payer))
      add(w(traderAccount))
      add(w(exchange.perpAssetMap))
      exchange.globalTraderIndex.forEach { add(w(it)) }
      exchange.activeTraderBuffer.forEach { add(w(it)) }
      add(w(SolanaAddress.parse(market.marketPubkey)))
      add(w(SolanaAddress.parse(market.splinePubkey)))
      add(rs(signerAuthority))
      add(w(conditionalOrdersAccount))
      add(ro(SYSTEM_PROGRAM))
    }
    return TransactionInstruction(
      programId = exchange.phoenixProgram.toPublicKey(),
      accounts = accounts,
      data = writer.toByteArray(),
    )
  }

  fun buildCancelConditionalOrderIx(
    exchange: PhoenixResolvedExchangeAccounts,
    market: ExchangeMarketSnapshot,
    signerAuthority: SolanaAddress,
    traderAccount: SolanaAddress,
    conditionalOrdersAccount: SolanaAddress,
    conditionalOrderIndex: Int,
    disableFirst: Boolean = true,
    disableSecond: Boolean = true,
  ): TransactionInstruction {
    require(conditionalOrderIndex in 1..191) { "conditionalOrderIndex must be in 1..191" }
    require(disableFirst || disableSecond) { "At least one disable flag must be set" }
    val data =
      BorshWriter(11)
        .fixedBytes(PhoenixDiscriminants.CANCEL_CONDITIONAL_ORDER)
        .u8(conditionalOrderIndex)
        .bool(disableFirst)
        .bool(disableSecond)
        .toByteArray()
    return TransactionInstruction(
      programId = exchange.phoenixProgram.toPublicKey(),
      accounts =
        listOf(
          ro(exchange.phoenixProgram),
          ro(exchange.logAuthority),
          ro(exchange.globalConfig),
          w(traderAccount),
          rs(signerAuthority),
          w(SolanaAddress.parse(market.marketPubkey)),
          w(conditionalOrdersAccount),
        ),
      data = data,
    )
  }

  /**
   * Optionally wraps a Flight-routable Phoenix order instruction in a Flight builder proxy
   * instruction (`F1ightu9cujFYo34k9CabifLrJT8qzfDVM2Q7BqhJn2W`). Returns [innerInstruction]
   * unchanged if it is not Flight-routable.
   */
  suspend fun tryWrapWithFlightProxyIx(
    innerInstruction: TransactionInstruction,
    exchange: PhoenixResolvedExchangeAccounts,
    signerAuthority: SolanaAddress,
    builderAuthority: SolanaAddress,
    usePositionAuthority: Boolean = false,
    feeBpsOverride: Long? = null,
    builderPdaIndex: Int = 0,
    builderSubaccountIndex: Int = 0,
    flightProgram: SolanaAddress = FLIGHT_PROGRAM,
  ): TransactionInstruction {
    if (!isFlightRoutable(innerInstruction.data)) return innerInstruction
    if (feeBpsOverride != null) {
      require(feeBpsOverride in 0L..PhoenixUnits.BPS_DENOMINATOR) {
        "Invalid fee bps override (must be in 0..=10000)"
      }
    }
    val globalState = PhoenixPdas.flightGlobalState(exchange.phoenixProgram, flightProgram)
    val builderState =
      PhoenixPdas.flightBuilderState(builderAuthority, exchange.phoenixProgram, flightProgram)
    val builderTrader =
      PhoenixPdas.traderSubaccount(
        authority = builderAuthority,
        traderPdaIndex = builderPdaIndex,
        subaccountIndex = builderSubaccountIndex,
        phoenixProgram = exchange.phoenixProgram,
      )
    val accounts = buildList {
      add(ro(globalState))
      add(ro(exchange.phoenixProgram))
      add(ro(builderAuthority))
      add(w(builderTrader))
      add(ro(builderState))
      add(ro(signerAuthority))
      addAll(innerInstruction.accounts)
      if (usePositionAuthority) {
        val root =
          requireNotNull(exchange.rootAuthority) {
            "Root authority is required for position-authority Flight wraps"
          }
        val transferAuth =
          PhoenixPdas.flightCollateralTransferAuthority(exchange.phoenixProgram, flightProgram)
        val transferPerm =
          PhoenixPdas.flightAuthorizedCollateralTransferPermission(
            rootAuthority = root,
            phoenixProgram = exchange.phoenixProgram,
            flightProgram = flightProgram,
          )
        add(ro(transferAuth))
        add(w(transferPerm))
      }
    }
    val data =
      if (feeBpsOverride == null) {
        BorshWriter(8 + innerInstruction.data.size)
          .fixedBytes(PhoenixDiscriminants.FLIGHT_PROXY_INSTRUCTION)
          .fixedBytes(innerInstruction.data)
          .toByteArray()
      } else {
        BorshWriter(17 + innerInstruction.data.size)
          .fixedBytes(PhoenixDiscriminants.FLIGHT_PROXY_INSTRUCTION_WITH_FEE_OVERRIDE)
          .option(feeBpsOverride) { u64(it) }
          .fixedBytes(innerInstruction.data)
          .toByteArray()
      }
    return TransactionInstruction(
      programId = flightProgram.toPublicKey(),
      accounts = accounts,
      data = data,
    )
  }

  internal fun isFlightRoutable(data: ByteArray): Boolean =
    hasPrefix(data, PhoenixDiscriminants.PLACE_MARKET_ORDER) ||
      hasPrefix(data, PhoenixDiscriminants.PLACE_MARKET_ORDER_DELEGATED) ||
      hasPrefix(data, PhoenixDiscriminants.PLACE_LIMIT_ORDER) ||
      hasPrefix(data, PhoenixDiscriminants.PLACE_POSITION_CONDITIONAL_ORDER)

  private fun hasPrefix(data: ByteArray, prefix: ByteArray): Boolean {
    if (data.size < prefix.size) return false
    for (i in prefix.indices) if (data[i] != prefix[i]) return false
    return true
  }

  private fun BorshWriter.writeTriggerParams(params: PhoenixTriggerOrderParams) {
    u8(params.triggerDirection.wireValue)
    u8(params.tradeSide.wireValue)
    u8(params.orderKind.wireValue)
    u64(params.triggerPriceTicks)
    u64(params.executionPriceTicks)
  }

  private fun marketActionAccounts(
    exchange: PhoenixResolvedExchangeAccounts,
    market: ExchangeMarketSnapshot,
    signerAuthority: SolanaAddress,
    traderAccount: SolanaAddress,
  ): List<AccountMeta> {
    require(exchange.globalTraderIndex.isNotEmpty()) { "globalTraderIndex cannot be empty" }
    require(exchange.activeTraderBuffer.isNotEmpty()) { "activeTraderBuffer cannot be empty" }
    return buildList {
      add(ro(exchange.phoenixProgram))
      add(ro(exchange.logAuthority))
      add(w(exchange.globalConfig))
      add(rs(signerAuthority))
      add(w(traderAccount))
      add(w(exchange.perpAssetMap))
      exchange.globalTraderIndex.forEach { add(w(it)) }
      exchange.activeTraderBuffer.forEach { add(w(it)) }
      add(w(SolanaAddress.parse(market.marketPubkey)))
      add(w(SolanaAddress.parse(market.splinePubkey)))
    }
  }

  private fun SolanaAddress.toPublicKey(): SolanaPublicKey = SolanaPublicKey(toByteArray())

  private fun ro(address: SolanaAddress): AccountMeta =
    AccountMeta(address.toPublicKey(), isSigner = false, isWritable = false)

  private fun w(address: SolanaAddress): AccountMeta =
    AccountMeta(address.toPublicKey(), isSigner = false, isWritable = true)

  private fun rs(address: SolanaAddress): AccountMeta =
    AccountMeta(address.toPublicKey(), isSigner = true, isWritable = false)

  private fun ws(address: SolanaAddress): AccountMeta =
    AccountMeta(address.toPublicKey(), isSigner = true, isWritable = true)
}
