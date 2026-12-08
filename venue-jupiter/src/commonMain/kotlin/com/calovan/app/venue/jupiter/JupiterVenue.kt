package com.calovan.app.venue.jupiter

import com.calovan.app.data.AccountRepository
import com.calovan.app.data.ChartRepository
import com.calovan.app.data.CredentialParser
import com.calovan.app.data.MarketDetailsRepository
import com.calovan.app.data.MarketsRepository
import com.calovan.app.data.PredictionsRepository
import com.calovan.app.data.TradingRepository
import com.calovan.app.data.WalletRepository
import com.calovan.app.jupiter.JupiterClient
import com.calovan.app.jupiter.JupiterConfig
import com.calovan.app.security.VenueWalletVault
import com.calovan.app.store.CalovanDatabase
import com.calovan.app.strategies.StrategyMarketFeed
import com.calovan.app.venue.FeePolicy
import com.calovan.app.venue.Network
import com.calovan.app.venue.ReceiveInstructions
import com.calovan.app.venue.Venue
import com.calovan.app.venue.VenueCapabilities
import com.calovan.app.venue.VenueChain
import com.calovan.app.venue.VenueDescriptor
import com.calovan.app.venue.VenueExplorer
import com.calovan.app.venue.VenueSetup
import org.koin.core.module.Module
import org.koin.core.module.dsl.bind
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module
import org.koin.dsl.onClose

/**
 * Jupiter on Solana mainnet: Perpetuals, Spot Swaps/Limits, and Prediction Markets routed through
 * the Flare Worker proxy (and optional direct RPC override).
 */
class JupiterVenue(
  private val workerBaseUrl: String = JupiterConfig.DEFAULT_WORKER_URL,
  private val rpcOverrideUrl: String = "",
  private val referralAccount: String = "",
) : Venue {
  override val descriptor: VenueDescriptor =
    VenueDescriptor(
      id = "jupiter",
      displayName = "Jupiter",
      network = Network.MAINNET,
      chain = VenueChain(name = "Solana", feeToken = "SOL", feeTokenDecimals = 9),
      capabilities = Capabilities,
      explorer = Explorer,
      feePolicy = FeePolicy.NativeGas,
      setup =
        VenueSetup(
          tradingAccounts = false,
          openTradingAccount = false,
          enableTrading = false,
        ),
      receive = Receive,
      perpCategories = listOf("crypto", "equity"),
    )

  override fun module(): Module =
    jupiterModule(
      workerBaseUrl = workerBaseUrl.trim().ifEmpty { JupiterConfig.DEFAULT_WORKER_URL },
      rpcOverrideUrls = listOfNotNull(rpcOverrideUrl.trim().takeIf { it.isNotEmpty() }),
      referralAccount = referralAccount.trim().takeIf { it.isNotEmpty() },
    )

  companion object {
    val Capabilities =
      VenueCapabilities(
        spot = true,
        twap = false,
        subaccounts = false,
        inAppDeposit = false,
        perpSpotTransfer = false,
        createSubaccounts = false,
        predictions = true,
      )

    val Receive =
      ReceiveInstructions(
        summary =
          "Send SOL or SPL tokens (such as USDC on Solana) directly to this address. Keep a small " +
            "amount of SOL in your wallet to cover Solana network fees and account rent.",
        warning =
          "Only send Solana SPL assets to this address. Ethereum, Arbitrum, or Aptos transfers " +
            "cannot be recovered here.",
      )

    val Explorer =
      VenueExplorer(
        name = "Solscan",
        transactionUrlTemplate = "https://solscan.io/tx/${VenueExplorer.REFERENCE}",
        transactionReference = Regex("[1-9A-HJ-NP-Za-km-z]{64,90}"),
      )
  }
}

private fun jupiterModule(
  workerBaseUrl: String,
  rpcOverrideUrls: List<String>,
  referralAccount: String?,
): Module = module {
  single {
    JupiterClient(
      config =
        JupiterConfig.withWorker(
          workerBaseUrl = workerBaseUrl,
          directRpcOverrideUrls = rpcOverrideUrls,
          referralAccount = referralAccount,
        ),
      httpClient = get(),
    )
  } onClose { it?.close() }

  single<CredentialParser> { JupiterCredentialParser }
  single { JupiterWalletRepository(get<VenueWalletVault>(), get()) }
  single<WalletRepository> { get<JupiterWalletRepository>() }

  single { JupiterSolanaExecutor(get(), get()) }

  single {
    JupiterMarketsRepository(
      client = get(),
      preferences = get(),
      cache = get<CalovanDatabase>().marketCacheDao(),
    )
  }
  single<MarketsRepository> { get<JupiterMarketsRepository>() }
  single<StrategyMarketFeed> { JupiterStrategyMarketFeed(get(), get()) }

  single {
    JupiterChartRepository(
      client = get(),
      cache = get<CalovanDatabase>().marketCacheDao(),
    )
  }
  single<ChartRepository> { get<JupiterChartRepository>() }

  singleOf(::JupiterMarketDetailsRepository) { bind<MarketDetailsRepository>() }

  single { JupiterAccountRepository(get(), get(), get()) } onClose { it?.close() }
  single<AccountRepository> { get<JupiterAccountRepository>() }

  single<TradingRepository> {
    JupiterTradingRepository(
      client = get(),
      executor = get(),
      accounts = get(),
      journal = get<CalovanDatabase>().transactionJournalDao(),
      preferences = get(),
      capabilities = JupiterVenue.Capabilities,
    )
  }

  single<PredictionsRepository> { JupiterPredictionsRepository(get(), get(), get(), getOrNull()) }
}
