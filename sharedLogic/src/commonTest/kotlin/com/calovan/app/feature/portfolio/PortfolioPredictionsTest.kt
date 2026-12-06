package com.calovan.app.feature.portfolio

import com.calovan.app.data.AccountSnapshot
import com.calovan.app.data.PredictionAccountSnapshot
import com.calovan.app.data.WalletProfile
import com.calovan.app.testVenue
import com.calovan.app.testing.FakeMarketDetailsRepository
import com.calovan.app.testing.FakeMarketsRepository
import com.calovan.app.testing.FakePredictionsRepository
import com.calovan.app.testing.SetupAccounts
import com.calovan.app.testing.SetupTrading
import com.calovan.app.testing.SetupWallets
import com.calovan.app.testing.memoryAppPreferences
import com.calovan.app.venue.VenueCapabilities
import com.calovan.app.venue.model.PredictionOrderReceipt
import com.calovan.app.venue.model.PredictionOutcomeSide
import com.calovan.app.venue.model.PredictionPosition
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class PortfolioPredictionsTest {
  private val dispatcher = UnconfinedTestDispatcher()

  @BeforeTest
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun claimsWinningPredictionPositionAndRefreshesList() = runTest {
    val claimablePos =
      PredictionPosition(
        positionId = "pos-claim-1",
        marketId = "mkt-1",
        eventId = "evt-1",
        eventTitle = "ETH ETF Inflows > $1B",
        marketTitle = "Yes",
        side = PredictionOutcomeSide.YES,
        contracts = 40.0,
        avgPriceUsd = 0.55,
        markPriceUsd = 1.0,
        costBasisUsd = 22.0,
        valueUsd = 40.0,
        pnlUsd = 18.0,
        pnlPercent = 81.8,
        claimable = true,
        claimed = false,
        payoutUsd = 40.0,
        isResolved = true,
      )
    val fakePredictions =
      FakePredictionsRepository(
          initialAccount =
            PredictionAccountSnapshot(positions = listOf(claimablePos), stale = false),
        )
        .apply {
          onClaimPosition = { positionId, _ ->
            account.value =
              PredictionAccountSnapshot(
                positions = listOf(claimablePos.copy(claimable = false, claimed = true)),
                stale = false,
              )
            PredictionOrderReceipt(
              orderId = positionId,
              marketId = "mkt-1",
              side = PredictionOutcomeSide.YES,
              isBuy = false,
              estimatedContracts = 40.0,
              orderCostUsd = 40.0,
              estimatedFeeUsd = 0.0,
              status = "claimed",
            )
          }
        }

    val vm =
      PortfolioViewModel(
        accounts = SetupAccounts(initialSnapshot = AccountSnapshot(account = "w1", stale = false)),
        wallets = SetupWallets(initialProfile = WalletProfile(ownerAddress = "w1")),
        preferences = memoryAppPreferences(),
        trading = SetupTrading,
        markets = FakeMarketsRepository(),
        marketDetails = FakeMarketDetailsRepository(),
        venue = testVenue(capabilities = VenueCapabilities.All.copy(predictions = true)),
        predictionsRepository = fakePredictions,
      )
    backgroundScope.launch { vm.uiState.collect() }

    val initial = vm.uiState.first { it.predictionPositions.isNotEmpty() }
    assertTrue(initial.predictionsAvailable)
    assertEquals("pos-claim-1", initial.predictionPositions.first().positionId)

    vm.onIntent(PortfolioIntent.ClaimPrediction("pos-claim-1"))
    val afterClaim = vm.uiState.first { it.predictionPositions.firstOrNull()?.claimed == true }
    assertEquals(listOf("pos-claim-1"), fakePredictions.claimedPositions)
    assertTrue(afterClaim.predictionPositions.first().claimed)
  }
}
