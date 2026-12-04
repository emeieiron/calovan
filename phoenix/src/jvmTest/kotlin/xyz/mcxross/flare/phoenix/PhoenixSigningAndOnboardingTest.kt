package xyz.mcxross.flare.phoenix

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import xyz.mcxross.flare.phoenix.api.PhoenixHttpService
import xyz.mcxross.flare.phoenix.model.ExchangeMarketSnapshot
import xyz.mcxross.flare.phoenix.model.ExchangeStateSnapshot
import xyz.mcxross.flare.phoenix.model.PhoenixSide
import xyz.mcxross.flare.phoenix.tx.PhoenixInstructions
import xyz.mcxross.flare.phoenix.tx.PhoenixLimitOrderPacket
import xyz.mcxross.flare.phoenix.tx.PhoenixOnboarding
import xyz.mcxross.flare.phoenix.tx.PhoenixPdas
import xyz.mcxross.flare.phoenix.tx.PhoenixResolvedExchangeAccounts
import xyz.mcxross.flare.solana.FastKryptoSolanaSigner
import xyz.mcxross.flare.solana.SolanaAddress
import xyz.mcxross.flare.solana.SolanaKeys
import xyz.mcxross.flare.solana.SolanaRpcClient
import xyz.mcxross.flare.solana.SolanaTransactionCodec
import xyz.mcxross.flare.solana.SolanaTransactionInspector
import xyz.mcxross.flare.solana.TxInspectionPolicy

class PhoenixSigningAndOnboardingTest {
  private fun sha256Prefix8(label: String): ByteArray =
    MessageDigest.getInstance("SHA-256").digest(label.toByteArray()).copyOfRange(0, 8)

  @Test
  fun verifiesEveryHardcodedDiscriminantMatchesSha256() {
    val expected =
      listOf(
        "global:place_market_order" to PhoenixDiscriminants.PLACE_MARKET_ORDER,
        "global:place_market_order_delegated" to PhoenixDiscriminants.PLACE_MARKET_ORDER_DELEGATED,
        "global:place_limit_order" to PhoenixDiscriminants.PLACE_LIMIT_ORDER,
        "global:cancel_orders_by_id" to PhoenixDiscriminants.CANCEL_ORDERS_BY_ID,
        "global:cancel_all" to PhoenixDiscriminants.CANCEL_ALL,
        "global:cancel_up_to" to PhoenixDiscriminants.CANCEL_UP_TO,
        "global:deposit_funds" to PhoenixDiscriminants.DEPOSIT_FUNDS,
        "global:withdraw_funds" to PhoenixDiscriminants.WITHDRAW_FUNDS,
        "global:register_trader" to PhoenixDiscriminants.REGISTER_TRADER,
        "global:delegate_trader" to PhoenixDiscriminants.DELEGATE_TRADER,
        "global:set_trader_capabilities_delegated" to
          PhoenixDiscriminants.SET_TRADER_CAPABILITIES_DELEGATED,
        "global:create_conditional_orders_account" to
          PhoenixDiscriminants.CREATE_CONDITIONAL_ORDERS_ACCOUNT,
        "global:place_position_conditional_order" to
          PhoenixDiscriminants.PLACE_POSITION_CONDITIONAL_ORDER,
        "global:cancel_conditional_order" to PhoenixDiscriminants.CANCEL_CONDITIONAL_ORDER,
        "global:deposit" to PhoenixDiscriminants.EMBER_DEPOSIT,
        "global:withdraw" to PhoenixDiscriminants.EMBER_WITHDRAW,
        "global:proxy_instruction" to PhoenixDiscriminants.FLIGHT_PROXY_INSTRUCTION,
        "global:proxy_instruction_with_fee_override" to
          PhoenixDiscriminants.FLIGHT_PROXY_INSTRUCTION_WITH_FEE_OVERRIDE,
        "account:trader" to PhoenixDiscriminants.ACCOUNT_TRADER,
      )
    for ((label, actual) in expected) {
      assertContentEquals(sha256Prefix8(label), actual, "Discriminant mismatch for $label")
    }
  }

  @Test
  fun signsReadOnlySignerLimitOrderWithExplicitFeePayerAndPassesInspector() = runTest {
    val (traderAddr, traderSecret) = SolanaKeys.generateKeypairBase58()
    val exchange =
      PhoenixResolvedExchangeAccounts(
        phoenixProgram = SolanaAddress.parse(PhoenixProgramIds.PHOENIX_PROGRAM),
        logAuthority = SolanaAddress.parse(PhoenixProgramIds.PHOENIX_LOG_AUTHORITY),
        globalConfig = SolanaAddress.parse(PhoenixProgramIds.PHOENIX_GLOBAL_CONFIG),
        canonicalMint = SolanaAddress.parse(PhoenixProgramIds.USDC_MINT),
        usdcMint = SolanaAddress.parse(PhoenixProgramIds.USDC_MINT),
        globalVault = SolanaAddress.fromBytes(ByteArray(32) { 1 }),
        perpAssetMap = SolanaAddress.fromBytes(ByteArray(32) { 2 }),
        globalTraderIndex = listOf(SolanaAddress.fromBytes(ByteArray(32) { 3 })),
        activeTraderBuffer = listOf(SolanaAddress.fromBytes(ByteArray(32) { 4 })),
        withdrawQueue = SolanaAddress.fromBytes(ByteArray(32) { 5 }),
        rootAuthority = SolanaAddress.fromBytes(ByteArray(32) { 6 }),
      )
    val market =
      ExchangeMarketSnapshot(
        symbol = "SOL-PERP",
        assetId = 0,
        marketPubkey = SolanaAddress.fromBytes(ByteArray(32) { 7 }).base58,
        splinePubkey = SolanaAddress.fromBytes(ByteArray(32) { 8 }).base58,
        tickSize = 100L,
        baseLotsDecimals = 2,
      )
    val traderPda = PhoenixPdas.traderSubaccount(traderAddr)
    val ix =
      PhoenixInstructions.buildPlaceLimitOrderIx(
        exchange = exchange,
        market = market,
        signerAuthority = traderAddr,
        traderAccount = traderPda,
        packet =
          PhoenixLimitOrderPacket(
            side = PhoenixSide.Bid,
            priceInTicks = 15_000L,
            numBaseLots = 10L,
          ),
      )

    FastKryptoSolanaSigner.fromPrivateKey(traderSecret).use { signer ->
      val signed =
        SolanaTransactionCodec.buildAndSignInstructions(
          signer = signer,
          instructions = listOf(ix),
          recentBlockhash = PhoenixProgramIds.USDC_MINT,
          computeUnitLimit = 250_000,
          priorityMicroLamports = 10_000L,
        )
      val inspected =
        SolanaTransactionInspector.inspect(
          signed,
          TxInspectionPolicy(
            expectedSigner = traderAddr,
            allowedProgramIds = PhoenixProgramIds.ALLOWED_PROGRAMS,
          ),
        )
      assertEquals(traderAddr, inspected.feePayer)
      assertEquals(listOf(traderAddr), inspected.requiredSigners)
      assertTrue(
        SolanaAddress.parse(PhoenixProgramIds.PHOENIX_PROGRAM) in inspected.invokedProgramIds,
      )
    }
  }

  @Test
  fun buildsPartiallySignedV0ReferralActivationTransactionAndSubmits() = runTest {
    val (traderAddr, traderSecret) = SolanaKeys.generateKeypairBase58()
    val (onboarderAddr, _) = SolanaKeys.generateKeypairBase58()
    val (permAddr, _) = SolanaKeys.generateKeypairBase58()
    val (riskAddr, _) = SolanaKeys.generateKeypairBase58()

    var capturedActivateBody: String? = null
    val engine = MockEngine { req: HttpRequestData ->
      val path = req.url.encodedPath
      val bodyStr = (req.body as? TextContent)?.text.orEmpty()
      val responseJson =
        when {
          path == "/rpc" && bodyStr.contains("getAccountInfo") ->
            """{"jsonrpc":"2.0","id":1,"result":{"context":{"slot":100},"value":null}}"""
          path == "/rpc" && bodyStr.contains("getLatestBlockhash") ->
            """{"jsonrpc":"2.0","id":2,"result":{"context":{"slot":100},"value":{"blockhash":"${PhoenixProgramIds.USDC_MINT}","lastValidBlockHeight":500}}}"""
          path == "/v1/referral/activation-permission" ->
            """{"trader_onboarder":"${onboarderAddr.base58}","risk_authority":"${riskAddr.base58}","permission_account":"${permAddr.base58}"}"""
          path == "/v1/referral/activate-tx" -> {
            capturedActivateBody = bodyStr
            """{"signature":"5sigPhoenix","trader_pda":"pda123","referral_code":"FLARE2026","status":"activated"}"""
          }
          else -> """{"error":"unexpected $path"}"""
        }
      respond(
        content = responseJson,
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
      )
    }

    val httpClient = HttpClient(engine)
    val api = PhoenixHttpService(httpClient, PhoenixConfig(apiBaseUrl = "https://mock.phoenix"))
    val rpc = SolanaRpcClient(httpClient, listOf("https://mock.phoenix/rpc"))
    val exchange =
      ExchangeStateSnapshot(
        programId = PhoenixProgramIds.PHOENIX_PROGRAM,
        globalConfig = PhoenixProgramIds.PHOENIX_GLOBAL_CONFIG,
        canonicalMint = PhoenixProgramIds.USDC_MINT,
        usdcMint = PhoenixProgramIds.USDC_MINT,
        globalVault = SolanaAddress.fromBytes(ByteArray(32) { 1 }).base58,
        perpAssetMap = SolanaAddress.fromBytes(ByteArray(32) { 2 }).base58,
        globalTraderIndex = listOf(SolanaAddress.fromBytes(ByteArray(32) { 3 }).base58),
        activeTraderBuffer = listOf(SolanaAddress.fromBytes(ByteArray(32) { 4 }).base58),
        withdrawQueue = SolanaAddress.fromBytes(ByteArray(32) { 5 }).base58,
      )

    FastKryptoSolanaSigner.fromPrivateKey(traderSecret).use { signer ->
      val res =
        PhoenixOnboarding.activateWithReferralCode(
          api = api,
          rpc = rpc,
          signer = signer,
          referralCode = "FLARE2026",
          exchange = exchange,
        )
      assertEquals("activated", res.status)
      assertEquals("5sigPhoenix", res.signature)

      val reqJson = Json.parseToJsonElement(capturedActivateBody!!).jsonObject
      val txB64 = reqJson["transaction"]!!.jsonPrimitive.content
      val tx = SolanaTransactionCodec.decodeBase64(txB64)
      // Must be v0 with 2 required signers: [0] trader (signed), [1] onboarder (64 zero bytes)
      assertEquals(2, tx.signatures.size)
      assertTrue(tx.signatures[0].any { it != 0.toByte() })
      assertTrue(tx.signatures[1].all { it == 0.toByte() })
    }
    httpClient.close()
  }
}
