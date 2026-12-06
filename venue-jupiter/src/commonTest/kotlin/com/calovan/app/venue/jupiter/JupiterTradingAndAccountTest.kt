package com.calovan.app.venue.jupiter

import com.calovan.app.jupiter.JupiterClient
import com.calovan.app.jupiter.JupiterConfig
import com.calovan.app.security.ForegroundWalletVault
import com.calovan.app.security.VaultPrompt
import com.calovan.app.security.VenueWalletVault
import com.calovan.app.solana.SolanaProgramIds
import com.calovan.app.store.AccountProfile
import com.calovan.app.store.AppPreferences
import com.calovan.app.store.PendingTransactionEntity
import com.calovan.app.testing.MemoryPreferences
import com.calovan.app.testing.MemoryTransactionJournalDao
import com.calovan.app.testing.MemoryWalletVault
import com.calovan.app.testing.testMarket
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.OrderRequest
import com.calovan.app.venue.model.OrderSide
import com.calovan.app.venue.model.OrderType
import com.calovan.app.venue.model.TradeAction
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest

class JupiterTradingAndAccountTest {
  private val ownerAddress = SolanaProgramIds.SOL_MINT
  private val prompt = VaultPrompt("Confirm", "Sign on Solana")

  @Test
  fun rejectsUnsupportedActionsAndInvalidOrderSizesBeforeSigning() = runTest {
    val (trading, _) = createFixture { "{}" }

    val depositStates = trading.execute(TradeAction.Deposit(ownerAddress, "10"), prompt).toList()
    assertIs<ActionState.Failed>(depositStates.last())
    assertTrue((depositStates.last() as ActionState.Failed).definitelyNotSubmitted)

    val vaultStates =
      trading.execute(TradeAction.VaultDeposit(ownerAddress, "v1", "10"), prompt).toList()
    assertIs<ActionState.Failed>(vaultStates.last())

    val topUpStates = trading.topUpTradingKey(1_000uL, prompt).toList()
    assertIs<ActionState.Failed>(topUpStates.single())

    val badOrder =
      TradeAction.PlaceOrder(
        account = ownerAddress,
        market = testMarket(symbol = "SOL", id = "SOL-PERP"),
        order = OrderRequest("SOL-PERP", OrderSide.BUY, OrderType.MARKET, size = "0"),
      )
    val orderStates = trading.execute(badOrder, prompt).toList()
    assertIs<ActionState.Failed>(orderStates.last())
    assertTrue((orderStates.last() as ActionState.Failed).message.contains("valid order size"))
  }

  @Test
  fun reconcilesJournaledSignaturesAndMapsTransactionStatusesFromSolanaRpc() = runTest {
    val journal = MemoryTransactionJournalDao()
    journal.upsert(
      PendingTransactionEntity("sig-final", "mainnet", "profile1", "order", "PENDING", 1L, 1L),
    )
    journal.upsert(
      PendingTransactionEntity("sig-inflight", "mainnet", "profile1", "order", "PENDING", 2L, 2L),
    )
    journal.upsert(
      PendingTransactionEntity("sig-err", "mainnet", "profile1", "order", "PENDING", 3L, 3L),
    )

    var rpcCalls = 0
    val (trading, _) =
      createFixture(journal = journal) {
        rpcCalls++
        when (rpcCalls) {
          1 ->
            """{"jsonrpc":"2.0","id":1,"result":{"value":[
              {"slot":10,"confirmations":null,"err":null,"confirmationStatus":"finalized"},
              {"slot":11,"confirmations":0,"err":null,"confirmationStatus":"processed"},
              {"slot":12,"confirmations":null,"err":{"InstructionError":[0,"Custom"]},"confirmationStatus":"confirmed"}
            ]}}"""
          2 ->
            """{"jsonrpc":"2.0","id":1,"result":{"value":[
              {"slot":15,"confirmations":null,"err":null,"confirmationStatus":"confirmed"}
            ]}}"""
          3 ->
            """{"jsonrpc":"2.0","id":1,"result":{"value":[
              {"slot":16,"confirmations":null,"err":{"Custom":1},"confirmationStatus":"confirmed"}
            ]}}"""
          else -> """{"jsonrpc":"2.0","id":1,"result":{"value":[null]}}"""
        }
      }

    val reconciled = trading.reconcilePending()
    assertEquals(2, reconciled.finalized)
    assertEquals(1, reconciled.unresolved)
    assertEquals(listOf("sig-inflight"), journal.pending().map { it.hash })

    assertIs<ActionState.Committed>(trading.transactionStatus("sig-ok"))
    assertIs<ActionState.Failed>(trading.transactionStatus("sig-bad"))
    assertIs<ActionState.Pending>(trading.transactionStatus("sig-missing"))
  }

  @Test
  fun accountRepositoryReportsMissingWalletTracksLeverageAndReadsOwnerFeeBalance() = runTest {
    val prefs = AppPreferences(MemoryPreferences())
    val (trading, accounts) =
      createFixture(preferences = prefs) { path ->
        when {
          path.contains("/rpc") || path == "/" ->
            """{"jsonrpc":"2.0","id":1,"result":{"value":2500000000}}"""
          else -> """{"dataList":[],"orders":[]}"""
        }
      }

    // Empty wallet fails cleanly without throwing.
    accounts.refresh()
    assertTrue(accounts.snapshot.value.error?.contains("Solana wallet") == true)
    assertEquals(0uL, trading.ownerFeeBalance())

    // Leverage defaults and per-market overrides persist in memory.
    assertEquals(5, accounts.marketLeverage("SOL-PERP"))
    accounts.setMarketLeverage("SOL-PERP", 25)
    assertEquals(25, accounts.marketLeverage("SOL-PERP"))

    // Once wallet is registered, ownerFeeBalance reads lamports from RPC.
    prefs.registerProfile(AccountProfile("jup1", ownerAddress = ownerAddress))
    accounts.refresh()
    assertEquals(2_500_000_000uL, trading.ownerFeeBalance())
    assertEquals(2_500_000_000uL, trading.tradingKeyFeeBalance())
  }

  private fun createFixture(
    preferences: AppPreferences = AppPreferences(MemoryPreferences()),
    journal: MemoryTransactionJournalDao = MemoryTransactionJournalDao(),
    respondJson: (path: String) -> String,
  ): Pair<JupiterTradingRepository, JupiterAccountRepository> {
    val http =
      HttpClient(
        MockEngine { request ->
          respond(
            content = respondJson(request.url.encodedPath),
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        },
      )
    val client = JupiterClient(JupiterConfig.withWorker(), http)
    val wallets =
      JupiterWalletRepository(
        VenueWalletVault(ForegroundWalletVault(MemoryWalletVault())),
        preferences,
      )
    val executor = JupiterSolanaExecutor(client, wallets)
    val accounts = JupiterAccountRepository(client, executor, preferences)
    val trading = JupiterTradingRepository(client, executor, accounts, journal, preferences)
    return trading to accounts
  }
}
