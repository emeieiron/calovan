package xyz.mcxross.flare.venue.hyperliquid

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
import xyz.mcxross.flare.data.VaultsRepository
import xyz.mcxross.flare.data.WalletRepository
import xyz.mcxross.flare.hyperliquid.HyperliquidClient
import xyz.mcxross.flare.hyperliquid.HyperliquidConfig
import xyz.mcxross.flare.hyperliquid.HyperliquidDeployment
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.store.FlareDatabase
import xyz.mcxross.flare.strategies.StrategyMarketFeed
import xyz.mcxross.flare.venue.BuilderFeeConfig
import xyz.mcxross.flare.venue.FeePolicy
import xyz.mcxross.flare.venue.Network
import xyz.mcxross.flare.venue.ProtocolVaultTerms
import xyz.mcxross.flare.venue.ReceiveInstructions
import xyz.mcxross.flare.venue.StakeUnit
import xyz.mcxross.flare.venue.VaultPolicy
import xyz.mcxross.flare.venue.Venue
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.VenueChain
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.VenueExplorer
import xyz.mcxross.flare.venue.VenueSetup
import xyz.mcxross.flare.venue.WithdrawalTerms

/**
 * Hyperliquid, reached directly: its reads need no credentials, so there is no backend session. The
 * wallet's own address is its account. Setup enables trading with an agent key on this device,
 * approved by the owner, plus Flare's builder fee at [builderAddress] if the person opts in (none
 * when it's blank).
 */
class HyperliquidVenue(builderAddress: String = "") : Venue {
  private val builder: String? =
    builderAddress.trim().takeIf(String::isNotEmpty)?.also {
      require(HyperliquidCredentialParser.isAddress(it)) {
        "The builder address must be an EVM address"
      }
    }

  override val descriptor: VenueDescriptor =
    VenueDescriptor(
      id = "hyperliquid",
      displayName = "Hyperliquid",
      network = Network.MAINNET,
      // HyperCore charges no gas; USDC arrives from another Hyperliquid address.
      chain = VenueChain(name = "Hyperliquid", feeToken = "HYPE", feeTokenDecimals = 8),
      capabilities = Capabilities,
      explorer = Explorer,
      feePolicy = FeePolicy.Gasless,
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
      withdrawal =
        WithdrawalTerms(
          network = "Arbitrum",
          feeUsdc = HyperliquidFunds.WITHDRAWAL_FEE.toWire(),
          internalTransfers = true,
        ),
      vaults =
        VaultPolicy(
          stakeUnit = StakeUnit.USDC,
          lockupPerDeposit = true,
          protocolVault =
            ProtocolVaultTerms(
              summary =
                "Hyperliquid's own vault. It market-makes across the exchange and takes over " +
                  "liquidated positions.",
              risk =
                "Taking on liquidated positions is how it earns and how it loses: a bad " +
                  "liquidation is borne by depositors. Deposits are locked for 4 days.",
            ),
        ),
      // Hyperliquid files its markets under no asset class, so they're all crypto.
      perpCategories = listOf("crypto"),
    )

  override fun module(): Module = hyperliquidModule(builder)

  companion object {
    /** The builder fee setup turns on when the person opts in: 0.05%, under the 0.1% approved. */
    const val BUILDER_FEE_BPS = 5

    /**
     * What the Hyperliquid build shows: spot, TWAPs (a slice every 30 s, so no interval to choose),
     * vaults, existing sub-accounts (created in Hyperliquid's app), moving USDC between perps and
     * spot, and the fee tier and referral standing as its rewards.
     */
    val Capabilities =
      VenueCapabilities(
        spot = true,
        twap = true,
        subaccounts = true,
        inAppDeposit = false,
        perpSpotTransfer = true,
        twapInterval = false,
        createSubaccounts = false,
      )

    /**
     * USDC arrives as a transfer on Hyperliquid itself. The Arbitrum bridge credits whichever
     * address sent the deposit, so USDC sent to this address on Arbitrum never reaches the account.
     */
    val Receive =
      ReceiveInstructions(
        summary =
          "Send USDC to this address on Hyperliquid, from another Hyperliquid account. USDC " +
            "bridged in from Arbitrum lands in the account of the wallet that bridged it, so " +
            "bridge with that wallet first, then send the USDC here.",
        warning =
          "USDC sent to this address on Arbitrum or any other chain doesn’t reach your " +
            "Hyperliquid account. Bridge deposits under 5 USDC are never credited and are lost.",
      )

    val Explorer =
      VenueExplorer(
        name = "Hyperliquid Explorer",
        transactionUrlTemplate =
          "https://app.hyperliquid.xyz/explorer/tx/${VenueExplorer.REFERENCE}",
        // Only L1 transaction hashes have explorer pages; order ids and nonces don't.
        transactionReference = Regex("0x[0-9a-fA-F]{64}"),
      )
  }
}

/** Hyperliquid's repositories, on the common bindings from `flareModule`. */
private fun hyperliquidModule(builder: String?) = module {
  single {
    HyperliquidClient(
        httpClient = get(),
        config = HyperliquidConfig(HyperliquidDeployment.Mainnet),
        wsHttpClient = get(named("ws")),
      )
      .also { it.stream.setEnabled(false) }
  } onClose { it?.close() }
  single<CredentialParser> { HyperliquidCredentialParser }
  single<HyperliquidWalletRepository> {
    HyperliquidWalletRepository(get<VenueWalletVault>(), get())
  }
  single<WalletRepository> { get<HyperliquidWalletRepository>() }
  single<HyperliquidSigningWallet> { get<HyperliquidWalletRepository>() }
  single<HyperliquidSubmitter> { ClientSubmitter(get()) }
  single { HyperliquidNonces(get()) }
  single {
    HyperliquidActions(
      journal = get<FlareDatabase>().transactionJournalDao(),
      preferences = get(),
      wallets = get(),
      client = get(),
      submitter = get(),
      nonces = get(),
    )
  }
  single { HyperliquidSetup(get(), get(), get(), get(), get()) }
  singleOf(::HyperliquidMarketsRepository) { bind<MarketsRepository>() }
  single<StrategyMarketFeed> { HyperliquidStrategyMarketFeed(get(), get()) }
  singleOf(::HyperliquidChartRepository) { bind<ChartRepository>() }
  singleOf(::HyperliquidMarketDetailsRepository) { bind<MarketDetailsRepository>() }
  single { HyperliquidFunds(get(), get(), get()) }
  single { HyperliquidAccountRepository(get(), get(), get(), get(), builder) } onClose
    {
      it?.close()
    }
  single<AccountRepository> { get<HyperliquidAccountRepository>() }
  single<VaultsRepository> { get<HyperliquidAccountRepository>() }
  single<RewardsRepository> { get<HyperliquidAccountRepository>() }
  single { HyperliquidAssets(get()) }
  single<TradingRepository> {
    HyperliquidTradingRepository(
      client = get(),
      actions = get(),
      setup = get(),
      funds = get(),
      assets = get(),
    )
  }
}
