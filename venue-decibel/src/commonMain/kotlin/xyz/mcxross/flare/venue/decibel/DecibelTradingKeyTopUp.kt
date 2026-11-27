package xyz.mcxross.flare.venue.decibel

import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.core.toDecimalString
import xyz.mcxross.flare.data.ExactAssetBalance
import xyz.mcxross.flare.data.SessionRepository
import xyz.mcxross.flare.data.SessionRole
import xyz.mcxross.flare.decibel.DecibelClient
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.PendingTransactionEntity
import xyz.mcxross.flare.store.TransactionJournalDao
import xyz.mcxross.flare.store.journalOperation
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.kaptos.Aptos
import xyz.mcxross.kaptos.account.AccountAsset
import xyz.mcxross.kaptos.model.AccountAddress
import xyz.mcxross.kaptos.model.AptosResult
import xyz.mcxross.kaptos.model.SimulationOptions
import xyz.mcxross.kaptos.model.UserTransactionResponse
import xyz.mcxross.kaptos.model.WaitForTransactionOptions
import xyz.mcxross.kaptos.util.APTOS_COIN

internal class DecibelTradingKeyTopUp(
  private val journal: TransactionJournalDao,
  private val client: DecibelClient,
  private val aptos: Aptos,
  private val wallets: AptosSigningWallet,
  private val sessions: SessionRepository,
  private val runtime: FlareRuntimeConfig,
  private val preferences: AppPreferences,
  private val submissionMutex: Mutex,
) {
  suspend fun tradingKeyFeeBalance(): ULong {
    val address =
      wallets.profile.first().apiWalletAddress ?: error("This device has no trading key")
    return when (
      val result =
        aptos.accounts.getBalance(AccountAddress.fromString(address), AccountAsset.coin(APTOS_COIN))
    ) {
      is AptosResult.Success -> result.value
      is AptosResult.Failure -> error(result.error.toString())
    }
  }

  suspend fun ownerFeeBalance(): ULong {
    val address = wallets.profile.first().ownerAddress ?: error("This device has no owner key")
    return when (
      val result =
        aptos.accounts.getBalance(AccountAddress.fromString(address), AccountAsset.coin(APTOS_COIN))
    ) {
      is AptosResult.Success -> result.value
      is AptosResult.Failure -> error(result.error.toString())
    }
  }

  suspend fun assetBalanceDecimal(accountAddress: String, symbol: String): ExactAssetBalance {
    val token = symbol.substringBefore('/').trim().uppercase()
    val address = AccountAddress.fromString(accountAddress)
    val asset: AccountAsset
    val decimals: Int
    if (token == "USDC") {
      asset = AccountAsset.fungibleAsset(client.config.deployment.usdcMetadataAddress)
      decimals = 6
    } else {
      val context =
        client.markets.spotAssetContexts().firstOrNull {
          it.name.substringBefore('/').trim().equals(token, ignoreCase = true)
        } ?: error("Balance information for $token is unavailable")
      asset = AccountAsset.fungibleAsset(context.baseAssetAddress)
      decimals = context.baseDecimals
    }
    require(decimals in 0..18) { "Unsupported asset precision" }
    val amount =
      when (val result = aptos.accounts.getBalance(address, asset)) {
        is AptosResult.Success -> result.value.toDecimalString(decimals)
        is AptosResult.Failure -> error("Couldn’t update your $token balance")
      }
    return ExactAssetBalance(amount, amount)
  }

  fun topUpTradingKey(amount: ULong, prompt: VaultPrompt): Flow<ActionState> = flow {
    require(amount > 0uL) { "APT top-up amount must be greater than zero" }
    val session =
      sessions.authenticateOwner(
        preferences.values.first().selectedSubaccount,
        prompt.copy(requireFreshAuthorization = true),
      )
    if (session.role != SessionRole.OWNER) {
      emit(ActionState.Failed("Confirm your identity to send APT from your wallet"))
      return@flow
    }
    if (!submissionMutex.tryLock()) {
      emit(ActionState.Failed("Another transaction is already being authorized"))
      return@flow
    }

    var preparedHash: String? = null
    try {
      val recipient =
        wallets.profile.first().apiWalletAddress ?: error("This device has no trading key")
      wallets.withOwnerAccount(prompt.copy(requireFreshAuthorization = false)) { owner ->
        check(
          session.walletAddress?.equals(owner.accountAddress.toString(), ignoreCase = true) == true,
        ) {
          "The owner session does not match the owner signing wallet"
        }
        emit(ActionState.Simulating)
        val transaction =
          when (
            val result =
              aptos.coins.buildTransfer(
                sender = owner.accountAddress,
                recipient = AccountAddress.fromString(recipient),
                amount = amount,
              )
          ) {
            is AptosResult.Success -> result.value
            is AptosResult.Failure -> {
              emit(ActionState.Failed(result.error.toString()))
              return@withOwnerAccount
            }
          }
        when (
          val result =
            aptos.transactions.simulate(
              transaction = transaction,
              senderPublicKey = owner.publicKey,
              options = SimulationOptions(estimateGasUnitPrice = true),
            )
        ) {
          is AptosResult.Failure -> {
            emit(ActionState.Failed(result.error.toString()))
            return@withOwnerAccount
          }
          is AptosResult.Success -> {
            if (result.value.size != 1) {
              emit(ActionState.Failed("Expected exactly one transaction simulation result"))
              return@withOwnerAccount
            }
            val failed = result.value.firstOrNull { !it.success }
            if (failed != null) {
              emit(ActionState.Failed(failed.vmStatus))
              return@withOwnerAccount
            }
          }
        }

        emit(ActionState.AwaitingAuthorization)
        val authenticator =
          when (val result = aptos.transactions.sign(owner, transaction)) {
            is AptosResult.Success -> result.value
            is AptosResult.Failure -> {
              emit(ActionState.Failed(result.error.toString()))
              return@withOwnerAccount
            }
          }
        val hash =
          when (
            val result =
              aptos.transactions.userTransactionHash(
                transaction = transaction,
                senderAuthenticator = authenticator,
              )
          ) {
            is AptosResult.Success -> result.value
            is AptosResult.Failure -> {
              emit(ActionState.Failed(result.error.toString()))
              return@withOwnerAccount
            }
          }
        val now = Clock.System.now().toEpochMilliseconds()
        check(journal.find(hash) == null) { "This transfer is already pending reconciliation" }
        journal.upsert(
          PendingTransactionEntity(
            hash = hash,
            network = runtime.network.name,
            operation =
              journalOperation("TOP_UP_API_WALLET", preferences.values.first().activeProfileId),
            state = JournalState.PREPARED,
            createdAtMs = now,
            updatedAtMs = now,
          ),
        )
        preparedHash = hash

        emit(ActionState.Submitting)
        journal.updateState(hash, JournalState.SUBMITTING)
        val pending =
          when (
            val result =
              aptos.transactions.submit(
                transaction = transaction,
                senderAuthenticator = authenticator,
              )
          ) {
            is AptosResult.Success -> result.value
            is AptosResult.Failure -> {
              journal.updateState(hash, JournalState.RECONCILE_REQUIRED)
              emit(ActionState.Failed(result.error.toString(), reference = hash))
              return@withOwnerAccount
            }
          }
        if (!pending.hash.equals(hash, ignoreCase = true)) {
          journal.updateState(hash, JournalState.RECONCILE_REQUIRED)
          emit(
            ActionState.Failed("Aptos returned a mismatched top-up transaction hash", hash),
          )
          return@withOwnerAccount
        }
        journal.updateState(hash, JournalState.PENDING)
        emit(ActionState.Pending(hash))
        when (
          val result =
            aptos.transactions.waitForTransaction(
              hash,
              WaitForTransactionOptions(checkSuccess = false),
            )
        ) {
          is AptosResult.Failure -> {
            journal.updateState(hash, JournalState.RECONCILE_REQUIRED)
            emit(ActionState.Failed(result.error.toString(), reference = hash))
          }
          is AptosResult.Success -> {
            val response = result.value as? UserTransactionResponse
            if (response == null || !response.hash.equals(hash, ignoreCase = true)) {
              journal.updateState(hash, JournalState.RECONCILE_REQUIRED)
              emit(ActionState.Failed("Unexpected top-up transaction response", reference = hash))
            } else {
              journal.remove(hash)
              if (response.success) {
                emit(ActionState.Committed(hash))
              } else {
                emit(
                  ActionState.Failed(
                    message = response.vmStatus,
                    reference = hash,
                    committed = true,
                  ),
                )
              }
            }
          }
        }
      }
    } catch (cancelled: CancellationException) {
      preparedHash?.let { journal.updateState(it, JournalState.RECONCILE_REQUIRED) }
      throw cancelled
    } catch (error: Throwable) {
      preparedHash?.let { journal.updateState(it, JournalState.RECONCILE_REQUIRED) }
      emit(
        ActionState.Failed(
          error.message ?: "The network-fee top-up failed",
          reference = preparedHash,
        ),
      )
    } finally {
      submissionMutex.unlock()
    }
  }
}
