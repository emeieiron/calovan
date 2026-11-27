package xyz.mcxross.flare.venue.decibel

import kotlin.time.Clock
import kotlinx.coroutines.flow.first
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.data.ReconciliationResult
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.TransactionJournalDao
import xyz.mcxross.flare.store.profileId
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.kaptos.Aptos
import xyz.mcxross.kaptos.model.AptosResult
import xyz.mcxross.kaptos.model.UserTransactionResponse
import xyz.mcxross.kaptos.model.WaitForTransactionOptions

internal class DecibelTransactionReconciler(
  private val journal: TransactionJournalDao,
  private val aptos: Aptos,
  private val gasSponsorship: GasSponsorshipRepository,
  private val runtime: FlareRuntimeConfig,
  private val preferences: AppPreferences,
) {
  suspend fun transactionStatus(reference: String): ActionState {
    val hash =
      if (reference.startsWith(SPONSOR_REFERENCE_PREFIX)) {
        when (
          val result = gasSponsorship.resolve(reference.removePrefix(SPONSOR_REFERENCE_PREFIX))
        ) {
          is AptosResult.Success -> result.value ?: return ActionState.Pending(reference)
          is AptosResult.Failure -> return ActionState.Pending(reference)
        }
      } else reference
    return when (
      val result =
        aptos.transactions.waitForTransaction(
          hash,
          WaitForTransactionOptions(timeoutSecs = 10, checkSuccess = false),
        )
    ) {
      is AptosResult.Failure -> ActionState.Pending(reference)
      is AptosResult.Success -> {
        val response = result.value as? UserTransactionResponse
        if (response == null || !response.hash.equals(hash, true)) ActionState.Pending(reference)
        else {
          journal.remove(reference)
          if (hash != reference) journal.remove(hash)
          if (response.success) ActionState.Committed(hash)
          else
            ActionState.Failed(translateDecibelFailure(response.vmStatus), hash, committed = true)
        }
      }
    }
  }

  suspend fun reconcilePending(): ReconciliationResult {
    var finalized = 0
    var unresolved = 0
    journal.pending().forEach { entry ->
      if (
        entry.network != runtime.network.name ||
          entry.profileId != preferences.values.first().activeProfileId
      )
        return@forEach
      val transactionHash =
        if (entry.hash.startsWith(SPONSOR_REFERENCE_PREFIX)) {
          when (
            val resolved = gasSponsorship.resolve(entry.hash.removePrefix(SPONSOR_REFERENCE_PREFIX))
          ) {
            is AptosResult.Failure -> null
            is AptosResult.Success -> resolved.value
          }?.takeIf { hash ->
            journal.replaceHash(
              oldHash = entry.hash,
              newHash = hash,
              state = JournalState.RECONCILING,
              updatedAtMs = Clock.System.now().toEpochMilliseconds(),
            ) == 1
          }
        } else {
          entry.hash
        }
      if (transactionHash == null) {
        journal.updateState(entry.hash, JournalState.RECONCILE_REQUIRED)
        unresolved += 1
        return@forEach
      }
      journal.updateState(transactionHash, JournalState.RECONCILING)
      when (
        val result =
          aptos.transactions.waitForTransaction(
            transactionHash,
            WaitForTransactionOptions(timeoutSecs = 10, checkSuccess = false),
          )
      ) {
        is AptosResult.Success -> {
          val response = result.value
          if (
            response is UserTransactionResponse &&
              response.hash.equals(transactionHash, ignoreCase = true)
          ) {
            journal.remove(transactionHash)
            finalized += 1
          } else {
            journal.updateState(transactionHash, JournalState.RECONCILE_REQUIRED)
            unresolved += 1
          }
        }
        is AptosResult.Failure -> {
          journal.updateState(transactionHash, JournalState.RECONCILE_REQUIRED)
          unresolved += 1
        }
      }
    }
    return ReconciliationResult(finalized = finalized, unresolved = unresolved)
  }

  private companion object {
    const val SPONSOR_REFERENCE_PREFIX = "sponsor:"
  }
}
