package com.calovan.app.venue.hyperliquid

import com.calovan.app.security.VaultPrompt
import com.calovan.app.store.AccountProfile
import com.calovan.app.venue.FeePolicy
import com.calovan.app.venue.Network
import com.calovan.app.venue.WithdrawalTerms
import com.calovan.app.venue.model.ActionKind
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.TradeAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest

class HyperliquidVenueTest {
  @Test
  fun describesHyperliquidMainnet() {
    val mainnet = HyperliquidVenue().descriptor

    assertEquals("hyperliquid", mainnet.id)
    assertEquals("Hyperliquid", mainnet.displayName)
    assertEquals(Network.MAINNET, mainnet.network)
    assertEquals(
      "https://app.hyperliquid.xyz/explorer/tx/$TX_HASH",
      mainnet.explorer.transactionUrl(TX_HASH),
    )
    // Order ids and nonces aren't transactions, so they get no link.
    assertNull(mainnet.explorer.transactionUrl("123456789"))
    assertNull(mainnet.explorer.transactionUrl("1784361909247"))
    assertNull(mainnet.explorer.transactionUrl("0x0123456789abcdef0123456789abcdef"))
    assertEquals(listOf("USDC"), mainnet.chain.depositAssets)
    assertEquals(0, mainnet.maxBuilderFeeBps)
    assertNull(mainnet.vaults.minimums)
    assertNull(mainnet.proxyUrl)
  }

  @Test
  fun setupEnablesTradingAndOffersTheBuilderFeeOnlyWithABuilder() {
    val bare = HyperliquidVenue().descriptor
    val withBuilder =
      HyperliquidVenue(builderAddress = "0x8c967e73e7b15087c42a10d344cff4c96d877f1d").descriptor

    assertFalse(bare.setup.tradingAccounts || bare.setup.openTradingAccount)
    assertTrue(bare.setup.enableTrading)
    assertNull(bare.builderFee)
    assertNull(bare.builderAddress)
    assertEquals(true, withBuilder.builderFee?.offeredInSetup)
    assertEquals(false, withBuilder.builderFee?.separateSpotApproval)
    assertEquals(5, withBuilder.builderFeeBps)
    assertEquals(10, withBuilder.maxBuilderFeeBps)
    assertFailsWith<IllegalArgumentException> { HyperliquidVenue(builderAddress = "0x1234") }
  }

  @Test
  fun offersOnlyWhatHyperliquidHas() {
    val capabilities = HyperliquidVenue.Capabilities

    assertTrue(capabilities.spot && capabilities.twap)
    assertTrue(capabilities.subaccounts && capabilities.perpSpotTransfer)
    // Rewards are the fee tier and referral standing: no points, streak or code entry.
    assertFalse(capabilities.createSubaccounts || capabilities.twapInterval)
    assertFalse(capabilities.inAppDeposit)
    assertEquals(FeePolicy.Gasless, HyperliquidVenue().descriptor.feePolicy)
    ActionKind.entries.forEach { assertNull(capabilities.unavailableReason(it), it.name) }
  }

  @Test
  fun withdrawalsGoToArbitrumForHyperliquidsFee() {
    val descriptor = HyperliquidVenue().descriptor

    assertEquals(WithdrawalTerms("Arbitrum", "1", internalTransfers = true), descriptor.withdrawal)
    assertTrue(descriptor.vaults.stakeInUsdc && descriptor.vaults.lockupPerDeposit)
    // HLP is set apart from the managers' vaults and says what being in it carries.
    val hlp = assertNotNull(descriptor.vaults.protocolVault)
    assertTrue("liquidated" in hlp.risk && "4 days" in hlp.risk)
    assertNull(descriptor.rewardPointsName)
  }

  @Test
  fun explainsHowToFundTheAccount() {
    val receive = HyperliquidVenue().descriptor.receive!!

    // Funds arrive on Hyperliquid itself: the Arbitrum bridge credits whoever sent the deposit.
    assertTrue("on Hyperliquid" in receive.summary && "wallet that bridged it" in receive.summary)
    assertTrue("on Arbitrum" in receive.warning && "under 5 USDC" in receive.warning)
  }

  @Test
  fun theWalletsOwnAddressIsItsAccountAndNothingIsSentWithoutTheOwnerKey() = runTest {
    val preferences = memoryPreferences()
    val client = testClient(MarketResponses + ("subAccounts" to "null"))
    val accounts = testAccounts(client, preferences)
    val owner = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266"
    preferences.registerProfile(AccountProfile("owner_$owner", ownerAddress = owner))

    accounts.selectTradingAccount(owner, VaultPrompt("Test", "Test"))

    assertEquals(owner, preferences.values.first().selectedSubaccount)
    assertEquals(owner, accounts.snapshot.value.account)
    assertEquals(listOf(owner), accounts.subaccounts(owner).map { it.address })
    val harness = SetupHarness()
    val funds = HyperliquidFunds(client, harness.actions, harness.preferences)
    val trading = HyperliquidTradingRepository(client, harness.actions, harness.setup, funds)
    val result =
      trading
        .execute(TradeAction.MovePerpSpot(owner, "5", toSpot = true), VaultPrompt("Test", "Test"))
        .toList()
        .last()
    assertTrue(assertIs<ActionState.Failed>(result).definitelyNotSubmitted)
    assertTrue(trading.pendingTransactions.first().isEmpty())
  }

  private companion object {
    const val TX_HASH = "0x99ec2abc3983011c9b650424daff7000002742a1d4861fee3db4d60ef886db07"
  }
}
