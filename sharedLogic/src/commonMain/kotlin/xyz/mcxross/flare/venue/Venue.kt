package xyz.mcxross.flare.venue

import org.koin.core.module.Module
import xyz.mcxross.flare.core.toDecimalString
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.venue.model.ActionKind

/**
 * The exchange a Flare build trades on. Each build links one or more venue modules
 * (`:venue-decibel`, `:venue-hyperliquid`, …) and hands its [Venue] to `App`; the screens,
 * ViewModels and storage in `:shared` stay the same for every exchange.
 */
interface Venue {
  /** What the app shows about the exchange, and which of its features it supports. */
  val descriptor: VenueDescriptor

  /**
   * Binds the exchange's repositories (markets, charts, account, trading, wallet and session) on
   * top of the common bindings in `di/FlareModule.kt`.
   */
  fun module(): Module
}

/** How network fees are paid when acting on a venue. */
sealed interface FeePolicy {
  val showsNetworkFees: Boolean
  val defaultTransferFeePayment: FeePayment

  data object Gasless : FeePolicy {
    override val showsNetworkFees: Boolean = false
    override val defaultTransferFeePayment: FeePayment = FeePayment.SPONSORED
  }

  data object SponsoredWithFallback : FeePolicy {
    override val showsNetworkFees: Boolean = true
    override val defaultTransferFeePayment: FeePayment = FeePayment.AUTOMATIC
  }

  /** Every on-chain transaction pays network fees directly in the chain's native gas token. */
  data object NativeGas : FeePolicy {
    override val showsNetworkFees: Boolean = true
    override val defaultTransferFeePayment: FeePayment = FeePayment.SELF_PAY
  }
}

/** Builder fee configuration for venues that support optional builder fees. */
data class BuilderFeeConfig(
  val address: String,
  val defaultBps: Int,
  val maxBps: Int,
  val separateSpotApproval: Boolean = true,
  val offeredInSetup: Boolean = true,
) {
  init {
    require(address.isNotBlank()) { "Builder address is required" }
    require(maxBps > 0) { "Maximum builder fee must be positive" }
    require(defaultBps in 0..maxBps) { "Default builder fee must fit within maxBps" }
  }
}

enum class StakeUnit {
  SHARES,
  USDC,
}

/** How a venue's vaults hold a stake and express protocol minimums. */
data class VaultPolicy(
  val stakeUnit: StakeUnit = StakeUnit.SHARES,
  /** Every deposit locks the whole stake again for the vault's lockup, which deposits state. */
  val lockupPerDeposit: Boolean = false,
  /** What the venue's own vault is for; null where the venue runs none. */
  val protocolVault: ProtocolVaultTerms? = null,
  /**
   * What pledging vault shares as margin carries, in the venue's words; null where the venue
   * doesn't take them. Shown before the pledge is signed, not after.
   */
  val collateralRisk: String? = null,
  /** The least a vault deposit or redemption may be; null when the venue sets none. */
  val minimums: VaultMinimums? = null,
) {
  val stakeInUsdc: Boolean
    get() = stakeUnit == StakeUnit.USDC
}

/** Describes a venue to the app. */
data class VenueDescriptor(
  /** Stable lowercase identifier, such as `decibel`. Matches the build flavor and iOS scheme. */
  val id: String,
  val displayName: String,
  val network: Network,
  val chain: VenueChain,
  val capabilities: VenueCapabilities,
  val explorer: VenueExplorer,
  val feePolicy: FeePolicy = FeePolicy.Gasless,
  /** The backend the app reaches the venue through; null when it has none. */
  val proxyUrl: String? = null,
  /** Flare's builder fee configuration on the venue; null when builder fees are not configured. */
  val builderFee: BuilderFeeConfig? = null,
  /** What the venue calls its reward points; null when it has none. */
  val rewardPointsName: String? = null,
  /** What unlocks a referral code here; null where a venue gates nothing. */
  val referralGate: String? = null,
  /** The steps account setup takes once the wallet exists. */
  val setup: VenueSetup = VenueSetup(),
  /** What the receive screen tells someone funding the account; null for the chain's defaults. */
  val receive: ReceiveInstructions? = null,
  /** Where withdrawals arrive when that's not the venue's own chain; null when it is. */
  val withdrawal: WithdrawalTerms? = null,
  val vaults: VaultPolicy = VaultPolicy(),
  /** The asset classes its perpetuals are filed under, each a filter on the markets screen. */
  val perpCategories: List<String> = DefaultPerpCategories,
) {
  val builderAddress: String?
    get() = builderFee?.address

  val builderFeeBps: Int
    get() = builderFee?.defaultBps ?: 0

  val maxBuilderFeeBps: Int
    get() = builderFee?.maxBps ?: 0

  /** Distinct network/chain subtitle avoiding redundant labels like "Hyperliquid Hyperliquid". */
  val chainSubtitle: String
    get() =
      if (
        id.equals("hyperliquid", ignoreCase = true) &&
          chain.name.equals(displayName, ignoreCase = true)
      ) {
        "HyperCore"
      } else {
        chain.name
      }
}

val DefaultPerpCategories = listOf("commodity", "crypto", "equity")

/** Withdrawals that leave the venue for another network. */
data class WithdrawalTerms(
  /** The network a withdrawal arrives on, as in "an Arbitrum address". */
  val network: String,
  /** What the venue keeps from each withdrawal, in USDC as decimal text; null when nothing. */
  val feeUsdc: String? = null,
  /** USDC can also go to another account on the venue itself, without leaving it. */
  val internalTransfers: Boolean = false,
)

/**
 * The venue's own vault, in the venue's words. It is a different product from a user's vault, so
 * the screens set it apart and say what being in it carries.
 */
data class ProtocolVaultTerms(
  /** What it does for the exchange, as in "Provides the venue's liquidity". */
  val summary: String,
  /** What a depositor takes on that a user vault wouldn't. */
  val risk: String,
)

/** How to fund an account on the venue, in the venue's words. */
data class ReceiveInstructions(
  /** Where the funds come from, shown above the address. */
  val summary: String,
  /** What can lose the funds for good. */
  val warning: String,
)

/** The chain a venue settles on, as the app names it and counts its network fees. */
data class VenueChain(
  /** As in "an Aptos address" or "the Aptos network". */
  val name: String,
  /** The token network fees are paid in. Fee amounts count its smallest unit. */
  val feeToken: String,
  val feeTokenDecimals: Int,
  /** The assets the receive screen asks for. */
  val depositAssets: List<String> = listOf("USDC"),
) {
  /** [units] of the fee token at full precision, as in "0.00012 APT". */
  fun feeAmount(units: ULong): String = "${units.toDecimalString(feeTokenDecimals)} $feeToken"
}

data class VaultMinimums(
  /** In USDC. */
  val deposit: Double,
  val redemptionShares: Double,
  /** The vaults they apply to. */
  val vaults: String,
)

/**
 * The venue's account setup after the wallet exists. Enabling trading on the device is always a
 * step; the others depend on how the exchange organizes accounts.
 */
data class VenueSetup(
  /** An owner trades from one of several trading accounts, picked or created during setup. */
  val tradingAccounts: Boolean = true,
  /** A wallet made in the app opens its trading account on chain before it can trade. */
  val openTradingAccount: Boolean = true,
  /**
   * Setup ends by enabling trading with a device trading key. Without it, setup ends once the
   * wallet exists and its own address is the account.
   */
  val enableTrading: Boolean = true,
)

/** The features an exchange supports. The app hides what a venue can't do. */
data class VenueCapabilities(
  val spot: Boolean,
  val twap: Boolean,
  val subaccounts: Boolean,
  /** Deposits made from inside the app, rather than sent to an address shown in it. */
  val inAppDeposit: Boolean,
  /** Moving USDC between perpetuals and spot margin, where the exchange keeps them apart. */
  val perpSpotTransfer: Boolean = false,
  /** A TWAP's slice interval is the person's to choose, rather than fixed by the exchange. */
  val twapInterval: Boolean = true,
  /** Creating trading accounts (subaccounts) from the app, beyond selecting existing ones. */
  val createSubaccounts: Boolean = subaccounts,
  /** Prediction / binary outcome markets supported on this venue. */
  val predictions: Boolean = false,
  /**
   * The kinds of action the app can't send on the venue yet, each with the reason shown in its
   * place. The screens still show the account, and disable just those actions.
   */
  val unavailableActions: Map<ActionKind, String> = emptyMap(),
) {
  /** Why actions of [kind] can't be sent; null when they can. */
  fun unavailableReason(kind: ActionKind): String? = unavailableActions[kind]

  companion object {
    /** Every feature on: the starting state of screens before a venue's flags arrive. */
    val All =
      VenueCapabilities(
        spot = true,
        twap = true,
        subaccounts = true,
        inAppDeposit = true,
        perpSpotTransfer = true,
      )
  }
}

/** Where the app links to see an action on chain. */
data class VenueExplorer(
  /** Shown on links, as in "View on [name]". */
  val name: String,
  /** A transaction page URL, with [REFERENCE] where the hash or action reference goes. */
  val transactionUrlTemplate: String,
  /**
   * The references the explorer has a page for; null when it has one for every reference. Others,
   * such as an exchange's order ids, get no link.
   */
  val transactionReference: Regex? = null,
) {
  init {
    require(transactionUrlTemplate.startsWith("https://")) { "Explorer links must use HTTPS" }
    require(REFERENCE in transactionUrlTemplate) { "The transaction URL needs a $REFERENCE slot" }
  }

  /** Null when the explorer has no page for [reference]. */
  fun transactionUrl(reference: String): String? =
    if (transactionReference?.matches(reference) == false) null
    else transactionUrlTemplate.replace(REFERENCE, reference)

  companion object {
    const val REFERENCE = "{reference}"
  }
}
