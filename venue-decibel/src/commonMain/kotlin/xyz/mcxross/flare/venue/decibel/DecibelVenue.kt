package xyz.mcxross.flare.venue.decibel

import io.ktor.client.HttpClient
import io.ktor.http.HttpHeaders
import org.koin.core.module.Module
import org.koin.core.module.dsl.bind
import org.koin.core.module.dsl.singleOf
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.dsl.onClose
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.ChartRepository
import xyz.mcxross.flare.data.CredentialParser
import xyz.mcxross.flare.data.MarketDetailsRepository
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.data.RewardsRepository
import xyz.mcxross.flare.data.SessionRepository
import xyz.mcxross.flare.data.TradingRepository
import xyz.mcxross.flare.data.VaultsRepository
import xyz.mcxross.flare.data.WalletBalanceRepository
import xyz.mcxross.flare.data.WalletRepository
import xyz.mcxross.flare.decibel.DecibelClient
import xyz.mcxross.flare.decibel.DecibelConfig
import xyz.mcxross.flare.decibel.DecibelDeployment
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.strategies.StrategyMarketFeed
import xyz.mcxross.flare.venue.BuilderFeeConfig
import xyz.mcxross.flare.venue.FeePolicy
import xyz.mcxross.flare.venue.Network
import xyz.mcxross.flare.venue.ProtocolVaultTerms
import xyz.mcxross.flare.venue.ReceiveInstructions
import xyz.mcxross.flare.venue.StakeUnit
import xyz.mcxross.flare.venue.VaultMinimums
import xyz.mcxross.flare.venue.VaultPolicy
import xyz.mcxross.flare.venue.Venue
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.VenueChain
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.VenueExplorer
import xyz.mcxross.kaptos.Aptos
import xyz.mcxross.kaptos.AptosConfig
import xyz.mcxross.kaptos.AptosEndpointConfig
import xyz.mcxross.kaptos.AptosEndpoints
import xyz.mcxross.kaptos.model.Network as AptosNetwork
import xyz.mcxross.kaptos.transport.ktor.asAptosTransport

/**
 * Decibel, on Aptos, reached through the Flare Worker: it holds the node and gas credentials and
 * authenticates the app's session.
 */
class DecibelVenue(private val config: DecibelRuntimeConfig = DecibelRuntimeConfig()) : Venue {
  override val descriptor: VenueDescriptor =
    VenueDescriptor(
      id = "decibel",
      displayName = "Decibel",
      network = Network.MAINNET,
      chain =
        VenueChain(
          name = "Aptos",
          feeToken = "APT",
          feeTokenDecimals = 8,
          depositAssets = listOf("USDC", "APT"),
        ),
      capabilities = Capabilities,
      explorer =
        VenueExplorer(
          name = "Aptos Explorer",
          transactionUrlTemplate =
            "https://explorer.aptoslabs.com/txn/${VenueExplorer.REFERENCE}?network=mainnet",
        ),
      feePolicy = FeePolicy.SponsoredWithFallback,
      proxyUrl = config.workerBaseUrl,
      receive = Receive,
      builderFee =
        config.defaultBuilderAddress.takeIf(String::isNotBlank)?.let {
          BuilderFeeConfig(
            address = it,
            defaultBps = config.defaultBuilderFeeBps.toInt(),
            maxBps = 10,
            separateSpotApproval = true,
            offeredInSetup = true,
          )
        },
      rewardPointsName = "Amps",
      referralGate = "Your code appears once you have traded $25,000 all time.",
      vaults =
        VaultPolicy(
          stakeUnit = StakeUnit.SHARES,
          protocolVault =
            ProtocolVaultTerms(
              summary =
                "Decibel's own vault. It quotes both sides of every market and backstops liquidations.",
              risk =
                "As the backstop it absorbs liquidated positions the order book can't take, and " +
                  "shares can be burned to cover them. Contributions are locked for 72 hours.",
            ),
          collateralRisk =
            "Pledged shares count toward your margin at a discount and still move with the " +
              "vault. If your account is liquidated they are burned through the vault rather " +
              "than sold, and you cannot redeem them while they back a position.",
          minimums = VaultMinimums(deposit = 10.0, redemptionShares = 5.0, vaults = "DLP vaults"),
        ),
    )

  override fun module(): Module = decibelModule(config)

  companion object {
    /** Everything the app does on Decibel today. Perpetuals and spot share one margin. */
    val Capabilities =
      VenueCapabilities(
        spot = true,
        twap = true,
        subaccounts = true,
        inAppDeposit = true,
        perpSpotTransfer = false,
      )

    val Receive =
      ReceiveInstructions(
        summary =
          "Send USDC or APT on the Aptos network to your main wallet, then transfer USDC into " +
            "your Decibel trading account to trade.",
        warning =
          "Only send Aptos-native USDC or APT to this main wallet address. Do not send funds " +
            "directly to a trading subaccount address — assets sent from other networks can be " +
            "lost for good.",
      )
  }
}

/**
 * Decibel's repositories: markets, charts, market details, accounts, trading, the wallet, the
 * Worker session and gas sponsorship. They read the common bindings from `flareModule`: the
 * [HttpClient], [FlareRuntimeConfig], storage and the wallet vault.
 */
private fun decibelModule(config: DecibelRuntimeConfig) = module {
  includes(decibelReferralsModule())
  single { config }
  single<CredentialParser> { DecibelCredentialParser }
  // One wallet and one session, each seen through the neutral and the Decibel interface.
  single<DefaultWalletRepository> { DefaultWalletRepository(get<VenueWalletVault>(), get()) }
  single<WalletRepository> { get<DefaultWalletRepository>() }
  single<AptosSigningWallet> { get<DefaultWalletRepository>() }
  singleOf(::WorkerSessionRepository) {
    bind<SessionRepository>()
    bind<AptosSessionRepository>()
  }
  single {
    val runtime = get<FlareRuntimeConfig>()
    val sessionRepository = get<SessionRepository>()
    Aptos(
      AptosConfig(
        network = AptosNetwork.MAINNET,
        transactionDefaults = config.transactionDefaults,
        endpoints = AptosEndpoints(fullNode = config.aptosFullnodeUrl),
        fullNode =
          AptosEndpointConfig(
            requestHeaders = {
              mapOf(
                HttpHeaders.Authorization to "Bearer ${sessionRepository.accessToken()}",
                HttpHeaders.Origin to runtime.appOrigin,
              )
            },
          ),
        transport = get<HttpClient>().asAptosTransport(),
      ),
    )
  } onClose { it?.close() }
  single {
    val runtime = get<FlareRuntimeConfig>()
    val sessionRepository = get<SessionRepository>()
    DecibelClient(
        httpClient = get(),
        aptosClient = get(),
        config =
          DecibelConfig(
            deployment = DecibelDeployment.Mainnet,
            restBaseUrl = config.decibelRestUrl,
            webSocketUrl = config.decibelWebSocketUrl,
            accessToken = { sessionRepository.accessToken() },
          ),
        wsHttpClient = get(named("ws")),
      )
      .also { it.stream.setEnabled(false) }
  } onClose { it?.close() }
  single { FundingFeeMetadata(get()) }
  singleOf(::DefaultMarketsRepository) { bind<MarketsRepository>() }
  single<WalletBalanceRepository> {
    AptosWalletBalanceRepository(get(), get<DecibelClient>().config.deployment)
  }
  single<StrategyMarketFeed> { DecibelStrategyMarketFeed(get(), get()) }
  singleOf(::DefaultChartRepository) { bind<ChartRepository>() }
  singleOf(::DefaultMarketDetailsRepository) { bind<MarketDetailsRepository>() }
  singleOf(::WorkerGasSponsorshipRepository) { bind<GasSponsorshipRepository>() }
  singleOf(::AptosSubmissionGate)
  single { xyz.mcxross.flare.aptos.transaction.AptosTransactionExecutor(get()) }
  single<xyz.mcxross.flare.aptos.swap.SwapProvider> {
    val sessions = get<SessionRepository>()
    xyz.mcxross.flare.aptos.swap.PanoraSwapProvider(
      get(),
      get(),
      config.workerBaseUrl,
      { sessions.accessToken() },
      get<FlareRuntimeConfig>().appOrigin,
    )
  }
  single<xyz.mcxross.flare.data.SwapRepository> {
    AptosSwapRepository(
      provider = get(),
      executor = get(),
      aptos = get(),
      wallets = get(),
      sessions = get(),
      gas = get(),
      trading = get(),
      preferences = get(),
      store = get(),
      journal = get(),
      gate = get(),
      runtime = get(),
      feeMetadata = get(),
    )
  }
  singleOf(::DefaultTradingRepository) {
    bind<TradingRepository>()
    bind<DecibelTrading>()
  }
  single { DefaultAccountRepository(get(), get(), get(), get(), get(), getOrNull()) } onClose
    {
      it?.close()
    }
  single<AccountRepository> { get<DefaultAccountRepository>() }
  single<VaultsRepository> { get<DefaultAccountRepository>() }
  single<RewardsRepository> { get<DefaultAccountRepository>() }
}
