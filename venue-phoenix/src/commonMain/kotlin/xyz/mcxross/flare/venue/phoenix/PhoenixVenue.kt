package xyz.mcxross.flare.venue.phoenix

import org.koin.core.module.Module
import org.koin.core.module.dsl.bind
import org.koin.core.module.dsl.singleOf
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.dsl.onClose
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.ChartRepository
import xyz.mcxross.flare.data.CredentialParser
import xyz.mcxross.flare.data.MarketDetailsRepository
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.data.RewardsRepository
import xyz.mcxross.flare.data.TradingRepository
import xyz.mcxross.flare.data.WalletRepository
import xyz.mcxross.flare.feature.referrals.ReferralRepository
import xyz.mcxross.flare.feature.referrals.referralStorageModule
import xyz.mcxross.flare.phoenix.PhoenixClient
import xyz.mcxross.flare.phoenix.PhoenixConfig
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.solana.SolanaAddress
import xyz.mcxross.flare.solana.SolanaTransactionExecutor
import xyz.mcxross.flare.store.FlareDatabase
import xyz.mcxross.flare.strategies.StrategyMarketFeed
import xyz.mcxross.flare.venue.BuilderFeeConfig
import xyz.mcxross.flare.venue.FeePolicy
import xyz.mcxross.flare.venue.Network
import xyz.mcxross.flare.venue.ReceiveInstructions
import xyz.mcxross.flare.venue.Venue
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.VenueChain
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.VenueExplorer
import xyz.mcxross.flare.venue.VenueSetup

/**
 * Phoenix Perpetuals on Solana mainnet: on-chain orderbook perpetuals by Ellipsis Labs with direct
 * owner signing, optional delegated device trading keys (`DelegateTrader`), referral-code
 * activation, USDC margin deposits/withdrawals via Ember (displaying full multi-collateral equity),
 * and opt-in Flight builder fee routing when [builderAddress] is configured.
 */
class PhoenixVenue(
  private val apiBaseUrl: String = PhoenixConfig.DEFAULT_API_BASE_URL,
  private val rpcOverrideUrl: String = "",
  builderAddress: String = "",
) : Venue {
  private val builder: String? =
    builderAddress.trim().takeIf(String::isNotEmpty)?.also {
      require(SolanaAddress.isValid(it)) {
        "The Phoenix Flight builder authority must be a valid Solana address"
      }
    }

  override val descriptor: VenueDescriptor =
    VenueDescriptor(
      id = "phoenix",
      displayName = "Phoenix",
      network = Network.MAINNET,
      chain =
        VenueChain(
          name = "Solana",
          feeToken = "SOL",
          feeTokenDecimals = 9,
          depositAssets = listOf("USDC", "SOL"),
        ),
      capabilities = Capabilities,
      explorer = Explorer,
      feePolicy = FeePolicy.NativeGas,
      builderFee =
        builder?.let {
          BuilderFeeConfig(
            address = it,
            defaultBps = BUILDER_FEE_BPS,
            maxBps = 10,
            separateSpotApproval = false,
            offeredInSetup = true,
          )
        },
      setup =
        VenueSetup(
          tradingAccounts = false,
          openTradingAccount = false,
          enableTrading = true,
        ),
      receive = Receive,
      perpCategories = listOf("crypto", "equity", "commodity"),
    )

  override fun module(): Module {
    val cleanApi = apiBaseUrl.trim().ifEmpty { PhoenixConfig.DEFAULT_API_BASE_URL }
    val rpcList = buildList {
      rpcOverrideUrl.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
      addAll(PhoenixConfig.DEFAULT_RPC_ENDPOINTS)
    }
      .distinct()
    val config =
      PhoenixConfig(
        apiBaseUrl = cleanApi,
        wsUrl = PhoenixConfig.toWebSocketUrl(cleanApi),
        rpcEndpoints = rpcList,
        builderAuthority = builder,
        builderFeeBps = builder?.let { BUILDER_FEE_BPS.toLong() },
      )
    return phoenixModule(config, descriptor)
  }

  companion object {
    const val BUILDER_FEE_BPS: Int = 5

    val Capabilities =
      VenueCapabilities(
        spot = false,
        twap = false,
        subaccounts = false,
        inAppDeposit = true,
        perpSpotTransfer = false,
        createSubaccounts = false,
        predictions = false,
      )

    val Receive =
      ReceiveInstructions(
        summary =
          "Send USDC and a small amount of SOL on Solana to this address, then deposit USDC into " +
            "Phoenix margin from Portfolio. SOL covers Solana transaction fees.",
        warning =
          "Only send Solana SPL assets (USDC, SOL) to this address. Transfers from Ethereum, " +
            "Arbitrum, or Aptos cannot be recovered here.",
      )

    val Explorer =
      VenueExplorer(
        name = "Solscan",
        transactionUrlTemplate = "https://solscan.io/tx/${VenueExplorer.REFERENCE}",
        transactionReference = Regex("[1-9A-HJ-NP-Za-km-z]{64,90}"),
      )
  }
}

private fun phoenixModule(config: PhoenixConfig, descriptor: VenueDescriptor): Module = module {
  includes(referralStorageModule())

  single {
    val wsClient = getOrNull<io.ktor.client.HttpClient>(named("ws")) ?: get()
    PhoenixClient(config = config, httpClient = wsClient).also { it.setLiveDataEnabled(false) }
  } onClose { it?.close() }

  single<CredentialParser> { PhoenixCredentialParser }
  single { PhoenixWalletRepository(get<VenueWalletVault>(), get()) }
  single<WalletRepository> { get<PhoenixWalletRepository>() }

  single { SolanaTransactionExecutor(get<PhoenixClient>().rpc) }
  single { PhoenixExchangeStore(get()) }
  single { PhoenixReferrals(get(), get(), get(), get()) }
  single<ReferralRepository> { get<PhoenixReferrals>() }

  single {
    PhoenixMarketsRepository(
      client = get(),
      exchangeStore = get(),
      preferences = get(),
      cache = get<FlareDatabase>().marketCacheDao(),
    )
  }
  single<MarketsRepository> { get<PhoenixMarketsRepository>() }
  single<StrategyMarketFeed> { PhoenixStrategyMarketFeed(get(), get(), descriptor) }

  single {
    PhoenixChartRepository(
      client = get(),
      cache = get<FlareDatabase>().marketCacheDao(),
    )
  }
  single<ChartRepository> { get<PhoenixChartRepository>() }

  singleOf(::PhoenixMarketDetailsRepository) { bind<MarketDetailsRepository>() }

  single { PhoenixAccountRepository(get(), get(), get(), get(), get(), get()) } onClose
    {
      it?.close()
    }
  single<AccountRepository> { get<PhoenixAccountRepository>() }
  single<RewardsRepository> { get<PhoenixAccountRepository>() }

  single<TradingRepository> {
    PhoenixTradingRepository(
      client = get(),
      exchangeStore = get(),
      wallets = get(),
      accounts = get(),
      executor = get(),
      journal = get<FlareDatabase>().transactionJournalDao(),
      preferences = get(),
      capabilities = PhoenixVenue.Capabilities,
    )
  }
}
