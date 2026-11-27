package xyz.mcxross.flare.venue.decibel

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.mcxross.flare.aptos.transaction.AptosSimulationIdentity
import xyz.mcxross.flare.aptos.transaction.AptosTransactionExecutor
import xyz.mcxross.flare.data.OrderFeeReview
import xyz.mcxross.flare.data.SessionRepository
import xyz.mcxross.flare.decibel.DecibelClient
import xyz.mcxross.flare.decibel.api.DecibelCommand
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.WalletVaultException
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.venue.model.NetworkFee
import xyz.mcxross.flare.venue.model.TradeAction
import xyz.mcxross.kaptos.Aptos
import xyz.mcxross.kaptos.account.Account
import xyz.mcxross.kaptos.account.AccountAsset
import xyz.mcxross.kaptos.account.TransactionSigner
import xyz.mcxross.kaptos.core.crypto.PublicKey
import xyz.mcxross.kaptos.core.crypto.Signature
import xyz.mcxross.kaptos.model.AccountAddress
import xyz.mcxross.kaptos.model.AptosError
import xyz.mcxross.kaptos.model.AptosResult
import xyz.mcxross.kaptos.model.ReplayProtection
import xyz.mcxross.kaptos.model.TransactionOptions
import xyz.mcxross.kaptos.model.UnsignedTransaction
import xyz.mcxross.kaptos.transaction.authenticator.AccountAuthenticator
import xyz.mcxross.kaptos.util.APTOS_COIN

/** A fee payer in simulation, which needs only its address and public key; it never signs. */
private class SimulatedFeePayer(identity: AptosSimulationIdentity) : TransactionSigner {
  override val accountAddress: AccountAddress = identity.address
  override val publicKey: PublicKey = identity.publicKey

  private fun refused() =
    AptosResult.Failure(AptosError.Validation("A simulated fee payer can't sign"))

  override suspend fun signBytes(message: ByteArray): AptosResult<Signature> = refused()

  override suspend fun signText(message: String): AptosResult<Signature> = refused()

  override suspend fun signTransaction(
    transaction: UnsignedTransaction,
  ): AptosResult<AccountAuthenticator> = refused()

  override fun verifySignature(message: ByteArray, signature: Signature): Boolean = false
}

/** One reviewed order may contain a configuration transaction followed by its entry. */
internal class ConfirmedOrderFees(
  val review: OrderFeeReview,
  val commands: List<DecibelCommand>,
  val profileId: String,
  val subaccount: String,
  val generation: Long,
  val options: TransactionOptions,
  val firstPhaseOptions: TransactionOptions,
  val allowSelfPay: Boolean,
  val localFeePayer: Account? = null,
) : AbstractCoroutineContextElement(ConfirmedOrderFees) {
  var nextCommand = 0
  var completedCommands = 0
  val phaseFees = mutableMapOf<Int, NetworkFee>()
  val committedFees = mutableMapOf<Int, Pair<ULong, ULong>?>()

  fun totalFee(): NetworkFee {
    val covered = phaseFees.values.all { it.covered }
    val charged = if (covered) phaseFees.values else phaseFees.values.filterNot { it.covered }
    val paidPhases = phaseFees.filterValues { !it.covered }.keys
    var charges = 0uL
    var refunds = 0uL
    var verified = true
    for (phase in paidPhases) {
      val actual = committedFees[phase]
      if (
        actual == null ||
          charges > ULong.MAX_VALUE - actual.first ||
          refunds > ULong.MAX_VALUE - actual.second
      ) {
        verified = false
        break
      }
      charges += actual.first
      refunds += actual.second
    }
    val actual =
      if (verified && completedCommands == commands.size) {
        if (charges > refunds) charges - refunds else 0uL
      } else null
    return NetworkFee(
      charged.fold(0uL) { total, fee -> total + fee.estimate },
      charged.fold(0uL) { total, fee -> total + fee.maximum },
      covered,
      actual,
    )
  }

  fun reservedMaximum(): ULong = phaseFees.values.fold(0uL) { total, fee -> total + fee.maximum }

  companion object Key : CoroutineContext.Key<ConfirmedOrderFees>
}

internal class WalletFee(
  val address: String,
  val ownerPays: Boolean,
  val options: TransactionOptions,
)

internal class DecibelOrderFeeEstimator(
  private val client: DecibelClient,
  private val aptos: Aptos,
  private val wallets: AptosSigningWallet,
  private val sessions: SessionRepository,
  private val gasSponsorship: GasSponsorshipRepository,
  private val preferences: AppPreferences,
  private val feeMetadata: FundingFeeMetadata,
) {
  /** Reviews awaiting confirmation, by id: each is consumed once, and only the latest few stay. */
  private val orderFeeReviews = LinkedHashMap<String, ConfirmedOrderFees>()
  private val orderFeeReviewMutex = Mutex()
  private var orderFeeReviewCounter = 0L

  private data class FeeContext(
    val profileId: String,
    val owner: String,
    val account: String?,
    val generation: Long,
  )

  private val feeIdentityMutex = Mutex()
  private var feeIdentity: Pair<FeeContext, AptosSimulationIdentity>? = null
  private val feeExecutor = AptosTransactionExecutor(aptos)

  suspend fun prepareOrderFees(actions: suspend () -> List<TradeAction>): OrderFeeReview? {
    val selected = preferences.values.first()
    val api = selected.apiWalletAddress ?: return null
    val subaccount = selected.selectedSubaccount ?: return null
    val generation = wallets.authorizationGeneration
    wallets.requireAuthorization(generation)
    val prompt =
      VaultPrompt("Review network fees", "Confirm your identity", requireFreshAuthorization = false)
    val apiAddress = AccountAddress.fromString(api)
    // Every read runs at once, and each simulation starts as soon as its own inputs are in.
    val reviewed: List<TradeAction>
    val commands: List<DecibelCommand>
    val owner: String?
    val price: ULong
    val options: TransactionOptions
    val sponsorshipAvailable: Boolean?
    val apiBalance: ULong?
    val ownerBalance: ULong?
    val first: NetworkFee
    val entry: NetworkFee?
    val ownerQuote: Pair<NetworkFee, TransactionOptions>?
    val apiQuote: Pair<NetworkFee, TransactionOptions>?
    coroutineScope {
      // The order may still be reading its price bound while the account is read.
      val pending = async {
        actions().also {
          require(
            it.size in 1..2 &&
              it.last() is TradeAction.PlaceOrder &&
              it.dropLast(1).all { action -> action is TradeAction.ConfigureMarket },
          ) {
            "Review one order and its optional leverage change"
          }
        }
      }
      val pendingCommands = async {
        pending
          .await()
          .map { it.toDecibelCommand(client.config.deployment.usdcMetadataAddress) }
          .also {
            require(
              it.all { command ->
                command.requiredSigner() == TradingSigner.API &&
                  command.subaccountAddress()?.sameAptosAddress(subaccount) == true
              },
            ) {
              "The reviewed order does not match the selected account"
            }
          }
      }
      val apiIdentity = async {
        wallets.withApiAccount(prompt) { account ->
          check(account.accountAddress.toString().sameAptosAddress(api)) {
            "The trading key changed"
          }
          AptosSimulationIdentity(account.accountAddress, account.publicKey)
        }
      }
      // Simulating the owner as fee payer needs only its public key, which stays cached.
      val ownerIdentity = async {
        selected.ownerAddress?.let { address ->
          try {
            simulationIdentity(
              FeeContext(selected.activeProfileId, address, subaccount, generation),
            )
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: WalletVaultException.Unavailable) {
            null
          }
        }
      }
      val gasPrice = async { feeMetadata.price(apiAddress) }
      val nextSequence = async {
        when (val result = aptos.accounts.get(apiAddress)) {
          is AptosResult.Success -> result.value.sequenceNumber
          is AptosResult.Failure -> null
        }
      }
      val sponsorship = async { gasSponsorship.tradingSponsorshipAvailable() }
      val apiFunds = async { feeBalance(api) }
      val ownerFunds = async { selected.ownerAddress?.let { feeBalance(it) } }
      val reviewOptions = async {
        TransactionOptions(
          maxGasAmount = 50_000uL,
          gasUnitPrice = gasPrice.await(),
          expirationTimestampSecs = Clock.System.now().epochSeconds.toULong() + 120uL,
        )
      }
      // Simulations reuse the sequence just read; signing reads its own.
      val simulated = async {
        reviewOptions
          .await()
          .copy(replayProtection = nextSequence.await()?.let(ReplayProtection::SequenceNumber))
      }
      // Estimate through the unsigned zero-placeholder fee payer, so a temporary 50k gas probe
      // does not demand 0.05 APT before a much smaller signed reserve can be calculated.
      val firstFee = async {
        orderCommandFee(apiIdentity.await(), pendingCommands.await().first(), simulated.await())
      }
      val entryFee = async {
        val phases = pendingCommands.await()
        if (phases.size > 1)
          entryFeeBeforeSetup(apiIdentity.await(), phases.last(), simulated.await())
        else null
      }
      val ownerFee = async {
        ownerIdentity.await()?.let { key ->
          localOrderQuote(
            apiIdentity.await(),
            pendingCommands.await().first(),
            simulated.await(),
            ownerFunds.await(),
            SimulatedFeePayer(key),
          )
        }
      }
      // The trading key pays only when the owner can't; an unfunded key costs no request.
      val apiFee = async {
        localOrderQuote(
          apiIdentity.await(),
          pendingCommands.await().first(),
          simulated.await(),
          apiFunds.await(),
          null,
        )
      }
      reviewed = pending.await()
      commands = pendingCommands.await()
      owner = ownerIdentity.await()?.let { selected.ownerAddress }
      price = gasPrice.await()
      options = reviewOptions.await()
      sponsorshipAvailable = sponsorship.await()
      apiBalance = apiFunds.await()
      ownerBalance = ownerFunds.await()
      first = firstFee.await()
      entry = entryFee.await()
      ownerQuote = ownerFee.await()
      apiQuote = if (ownerQuote == null) apiFee.await() else null.also { apiFee.cancel() }
    }
    val ownerPays = ownerQuote != null || (apiQuote == null && owner != null)
    val localQuote = ownerQuote ?: apiQuote
    val firstOptions =
      localQuote?.second?.copy(replayProtection = null) ?: bufferedOrderOptions(options, first)
    val reserve = localQuote?.second?.maxGasAmount?.times(price)
    val payer = if (ownerPays) checkNotNull(owner) else api
    val payerBalance = if (ownerPays) ownerBalance else apiBalance
    wallets.requireAuthorization(generation)
    val current = preferences.values.first()
    check(
      current.activeProfileId == selected.activeProfileId &&
        current.selectedSubaccount == subaccount &&
        current.apiWalletAddress == api &&
        current.ownerAddress == selected.ownerAddress,
    ) {
      "The selected account changed. Review the order again."
    }
    val maximum = 50_000uL * price
    val review =
      OrderFeeReview(
        reviewId = "order-fees:${++orderFeeReviewCounter}",
        actions = reviewed.toList(),
        maximumPerTransaction = maximum,
        maximumTotal = maximum * commands.size.toULong(),
        tradingKeyBalance = apiBalance,
        tradingKeyAddress = api,
        sponsorshipAvailable = sponsorshipAvailable,
        estimatedFee =
          (localQuote?.first?.estimate ?: first.estimate.takeIf { sponsorshipAvailable != false })
            ?.let { if (commands.size == 1) it else entry?.estimate?.plus(it) },
        feePayerAddress = payer,
        feePayerBalance = payerBalance,
        ownerPaysFees = ownerPays,
        requiredReserve = reserve,
        localFeeReady = localQuote != null,
      )
    val plan =
      ConfirmedOrderFees(
        review,
        commands,
        selected.activeProfileId,
        subaccount,
        generation,
        options,
        firstOptions,
        false,
      )
    orderFeeReviewMutex.withLock {
      orderFeeReviews[review.reviewId] = plan
      while (orderFeeReviews.size > PENDING_FEE_REVIEWS) {
        orderFeeReviews.remove(orderFeeReviews.keys.first())
      }
    }
    return review
  }

  suspend fun feeBalance(address: String): ULong? =
    when (
      val result =
        aptos.accounts.getBalance(
          AccountAddress.fromString(address),
          AccountAsset.coin(APTOS_COIN),
        )
    ) {
      is AptosResult.Success -> result.value
      is AptosResult.Failure -> null
    }

  suspend fun orderCommandFee(
    identity: AptosSimulationIdentity,
    command: DecibelCommand,
    options: TransactionOptions,
    localFeePayer: TransactionSigner? = null,
    externalFeePayer: Boolean = true,
  ): NetworkFee {
    val payload =
      when (val result = client.trading.payload(command)) {
        is AptosResult.Success -> result.value
        is AptosResult.Failure -> error(result.error.toString())
      }
    return when (
      val result =
        feeExecutor.prepare(
          identity,
          payload,
          feePayer = localFeePayer,
          externalFeePayer = externalFeePayer,
          options = options,
        )
    ) {
      is AptosResult.Success ->
        NetworkFee(result.value.estimatedGasCostOctas, result.value.maximumGasCostOctas)
      is AptosResult.Failure -> error(result.error.toString())
    }
  }

  /**
   * The entry's gas does not depend on the pending leverage, so simulating it against current state
   * prices it closely. Display only: the signed entry is simulated again after setup.
   */
  private suspend fun entryFeeBeforeSetup(
    identity: AptosSimulationIdentity,
    command: DecibelCommand,
    options: TransactionOptions,
  ): NetworkFee? =
    try {
      orderCommandFee(identity, command, options)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      null
    }

  /**
   * Who pays when Flare can't: the owner's wallet, else the trading key, each only within a budget
   * its exact transaction simulates under.
   */
  suspend fun walletFeeFor(
    signer: Account,
    command: DecibelCommand,
    owner: String?,
    prompt: VaultPrompt,
  ): WalletFee? {
    val identity = AptosSimulationIdentity(signer.accountAddress, signer.publicKey)
    val options =
      TransactionOptions(
        maxGasAmount = 50_000uL,
        gasUnitPrice = feeMetadata.price(identity.address),
        expirationTimestampSecs = Clock.System.now().epochSeconds.toULong() + 120uL,
      )
    if (owner != null) {
      val selected = preferences.values.first()
      val context =
        FeeContext(selected.activeProfileId, owner, owner, wallets.authorizationGeneration)
      val quote =
        try {
          val feePayer = SimulatedFeePayer(simulationIdentity(context))
          localOrderQuote(identity, command, options, feeBalance(owner), feePayer)
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: WalletVaultException.Unavailable) {
          null
        }
      if (quote != null) return WalletFee(owner, ownerPays = true, quote.second)
    }
    val api = signer.accountAddress.toString()
    return localOrderQuote(identity, command, options, feeBalance(api), null)?.let {
      WalletFee(api, ownerPays = false, it.second)
    }
  }

  suspend fun localOrderQuote(
    identity: AptosSimulationIdentity,
    command: DecibelCommand,
    options: TransactionOptions,
    balance: ULong?,
    owner: TransactionSigner?,
  ): Pair<NetworkFee, TransactionOptions>? {
    val price = checkNotNull(options.gasUnitPrice)
    val affordable =
      balance
        ?.div(price)
        ?.let { minOf(it, checkNotNull(options.maxGasAmount)) }
        ?.takeIf { it >= SDK_MIN_GAS_AMOUNT } ?: return null
    return try {
      val probe = options.copy(maxGasAmount = affordable)
      val fee = orderCommandFee(identity, command, probe, owner, externalFeePayer = false)
      // A lower gas limit leaves the same execution, and signing simulates the exact transaction.
      val tight = bufferedOrderOptions(probe, fee)
      NetworkFee(fee.estimate, checkNotNull(tight.maxGasAmount) * price) to tight
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      null
    }
  }

  fun bufferedOrderOptions(
    options: TransactionOptions,
    fee: NetworkFee,
  ): TransactionOptions {
    val price = checkNotNull(options.gasUnitPrice)
    val used = fee.estimate / price
    val limit = minOf(checkNotNull(options.maxGasAmount), maxOf(SDK_MIN_GAS_AMOUNT, used * 2uL))
    return options.copy(maxGasAmount = limit)
  }

  suspend fun <T> confirmedOrderFees(
    review: OrderFeeReview,
    allowSelfPay: Boolean,
    prompt: VaultPrompt,
    block: suspend () -> T,
  ): T {
    // A reviewed permission can be consumed only once.
    val plan = orderFeeReviewMutex.withLock { orderFeeReviews.remove(review.reviewId) }
    check(plan != null && plan.review == review) {
      "Review network fees again before confirming the order"
    }
    verifyOrderFees(plan)
    check(review.sponsorshipAvailable != false || allowSelfPay) {
      "Trading sponsorship is unavailable. Review and allow the APT network fee before confirming."
    }
    if (allowSelfPay)
      check(review.canSelfPay) {
        "The fee-paying wallet does not have enough APT for this transaction"
      }
    suspend fun runConfirmed(owner: Account?): T {
      val confirmed =
        ConfirmedOrderFees(
          review,
          plan.commands,
          plan.profileId,
          plan.subaccount,
          plan.generation,
          plan.options,
          plan.firstPhaseOptions,
          allowSelfPay,
          owner,
        )
      verifyOrderFees(confirmed)
      return withContext(confirmed) { block() }
    }
    return confirmedTradingAction(preferences, wallets, prompt) {
      if (review.ownerPaysFees)
        wallets.withOwnerAccount(prompt.copy(requireFreshAuthorization = false)) { owner ->
          check(owner.accountAddress.toString().sameAptosAddress(review.feePayerAddress)) {
            "The fee-paying wallet changed"
          }
          runConfirmed(owner)
        }
      else runConfirmed(null)
    }
  }

  suspend fun verifyOrderFees(plan: ConfirmedOrderFees) {
    wallets.requireAuthorization(plan.generation)
    val selected = preferences.values.first()
    check(
      selected.activeProfileId == plan.profileId &&
        selected.selectedSubaccount == plan.subaccount &&
        selected.apiWalletAddress == plan.review.tradingKeyAddress &&
        (!plan.review.ownerPaysFees || selected.ownerAddress == plan.review.feePayerAddress),
    ) {
      "The selected account changed. Review the order again."
    }
    check(
      Clock.System.now().epochSeconds.toULong() <
        checkNotNull(plan.options.expirationTimestampSecs),
    ) {
      "The network fee review expired. Review the order again."
    }
  }

  private suspend fun simulationIdentity(context: FeeContext): AptosSimulationIdentity =
    feeIdentityMutex.withLock {
      wallets.requireAuthorization(context.generation)
      feeIdentity?.takeIf { it.first == context }?.second
        ?: preferences.values.first().ownerPublicKey?.let(::decodeAptosPublicKey)?.let { cachedKey
          ->
          AptosSimulationIdentity(AccountAddress.fromString(context.owner), cachedKey).also {
            feeIdentity = context to it
          }
        }
        ?: wallets.withOwnerAccount(
          VaultPrompt("Transfer", "Confirm your identity"),
        ) { account ->
          check(account.accountAddress.toString().sameAptosAddress(context.owner))
          AptosSimulationIdentity(account.accountAddress, account.publicKey).also {
            feeIdentity = context to it
          }
        }
    }

  suspend fun warmFundingFees() {
    val selected = preferences.values.first()
    val owner = selected.ownerAddress ?: return
    val account = selected.selectedSubaccount ?: return
    val context =
      FeeContext(selected.activeProfileId, owner, account, wallets.authorizationGeneration)
    wallets.requireAuthorization(context.generation)
    val session = sessions.ensureOwner(account, VaultPrompt("Transfer", "Confirm your identity"))
    sessions
      .bind(
        session,
        flow {
          coroutineScope {
            val identity = async { simulationIdentity(context) }
            val payload = async {
              client.trading.payload(
                DecibelCommand.Deposit(account, client.config.deployment.usdcMetadataAddress, 1uL),
              )
            }
            val price = async { feeMetadata.price(AccountAddress.fromString(owner)) }
            identity.await()
            payload.await()
            price.await()
          }
          wallets.requireAuthorization(context.generation)
          emit(Unit)
        },
      )
      .first()
  }

  suspend fun estimateCommandFee(command: DecibelCommand): NetworkFee? {
    require(command.isFundingTransfer())
    val selected = preferences.values.first()
    val owner = selected.ownerAddress ?: return null
    val generation = wallets.authorizationGeneration
    wallets.requireAuthorization(generation)
    val session =
      sessions.ensureOwner(
        command.subaccountAddress(),
        VaultPrompt("Transfer", "Confirm your identity"),
      )
    val context =
      FeeContext(selected.activeProfileId, owner, selected.selectedSubaccount, generation)
    return sessions
      .bind(
        session,
        flow {
          val fee = coroutineScope {
            val identity = async { simulationIdentity(context) }
            val payload = async { client.trading.payload(command) }
            val options = async { feeMetadata.options(AccountAddress.fromString(owner)) }
            val data =
              when (val result = payload.await()) {
                is AptosResult.Success -> result.value
                is AptosResult.Failure -> return@coroutineScope null
              }
            when (
              val result =
                feeExecutor.prepare(
                  identity.await(),
                  data,
                  externalFeePayer = true,
                  options = options.await(),
                )
            ) {
              is AptosResult.Success ->
                NetworkFee(result.value.estimatedGasCostOctas, result.value.maximumGasCostOctas)
              is AptosResult.Failure -> null
            }
          }
          wallets.requireAuthorization(generation)
          val current = preferences.values.first()
          check(
            current.activeProfileId == selected.activeProfileId &&
              current.selectedSubaccount == selected.selectedSubaccount,
          )
          emit(fee)
        },
      )
      .first()
  }

  private companion object {
    // Kaptos 1.0.1 rejects smaller explicit limits; preserve its supported transaction API.
    const val SDK_MIN_GAS_AMOUNT = 2_000uL
    // An order's and a close's reviews, prepared ahead on different screens, both stay usable.
    const val PENDING_FEE_REVIEWS = 4
  }
}
