package com.calovan.app.venue.decibel

import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.AccountSnapshot
import com.calovan.app.data.FeePayment
import com.calovan.app.decibel.DecibelClient
import com.calovan.app.decibel.api.DecibelCommand
import com.calovan.app.decibel.model.DecimalInput
import com.calovan.app.decibel.model.toChainUnits
import com.calovan.app.security.VaultPrompt
import com.calovan.app.store.AppPreferences
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.VaultCollateral
import com.calovan.app.venue.model.VaultPosition
import com.calovan.app.venue.model.VaultSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import xyz.mcxross.kaptos.model.AptosResult

internal class DecibelVaultsHandler(
  private val client: DecibelClient,
  private val trading: DecibelTrading,
  private val preferences: AppPreferences,
  private val readSession: DecibelReadSession,
  private val snapshot: StateFlow<AccountSnapshot>,
  private val onRestoreTrading: suspend () -> Unit,
) {
  suspend fun vaults(limit: Int): List<VaultSummary> =
    client.accounts.vaults(limit).map { it.toVaultSummary() }

  suspend fun vaultPositions(): List<VaultPosition> {
    val account = preferences.values.first().selectedSubaccount ?: return emptyList()
    return readSession
      .readAccount(account) { client.accounts.accountVaultPerformance(account) }
      .map { it.toVaultPosition() }
  }

  fun contribute(
    vaultAddress: String,
    amount: String,
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): Flow<ActionState> = flow {
    val subaccount =
      preferences.values.first().selectedSubaccount ?: error("Select a trading account")
    val units = DecimalInput(amount).toChainUnits("Contribution amount", USDC_DECIMALS).getOrThrow()
    require(units > 0uL) { "Enter an amount greater than zero" }
    try {
      emitAll(
        trading.executeCommand(
          command =
            DecibelCommand.ContributeToVault(
              subaccount = subaccount,
              vaultAddress = vaultAddress,
              assetMetadata = client.config.deployment.usdcMetadataAddress,
              amount = units,
            ),
          prompt = prompt.copy(requireFreshAuthorization = true),
          feePayment = feePayment,
        ),
      )
    } finally {
      runSuspendCatching { onRestoreTrading() }
    }
  }

  fun redeem(
    vaultAddress: String,
    shares: String,
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): Flow<ActionState> = flow {
    val subaccount =
      preferences.values.first().selectedSubaccount ?: error("Select a trading account")
    val units = DecimalInput(shares).toChainUnits("Redemption shares", USDC_DECIMALS).getOrThrow()
    require(units > 0uL) { "Enter a share count greater than zero" }
    try {
      emitAll(
        trading.executeCommand(
          command =
            DecibelCommand.RedeemFromVault(
              subaccount = subaccount,
              vaultAddress = vaultAddress,
              shares = units,
            ),
          prompt = prompt.copy(requireFreshAuthorization = true),
          feePayment = feePayment,
        ),
      )
    } finally {
      runSuspendCatching { onRestoreTrading() }
    }
  }

  suspend fun collateral(vaultAddress: String): VaultCollateral? {
    val subaccount = preferences.values.first().selectedSubaccount ?: return null
    val shares =
      when (val result = client.vaultCollateral.shareCollateral(vaultAddress, subaccount)) {
        is AptosResult.Success -> result.value
        is AptosResult.Failure -> return null
      }
    // The credit comes from the overview, which reports it per secondary asset.
    val credit = snapshot.value.overview?.secondaryCollateral?.firstOrNull()?.creditPercent
    return VaultCollateral(
      pledgeable = shares.pledgeable.toShareAmount(),
      pledged = shares.pledged.toShareAmount(),
      creditPercent = credit,
    )
  }

  fun setCollateral(
    vaultAddress: String,
    shares: String,
    pledge: Boolean,
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): Flow<ActionState> = flow {
    val subaccount =
      preferences.values.first().selectedSubaccount ?: error("Select a trading account")
    val units = DecimalInput(shares).toChainUnits("Share amount", SHARE_DECIMALS).getOrThrow()
    require(units > 0uL) { "Enter an amount greater than zero" }
    require(units <= Long.MAX_VALUE.toULong()) { "That is more shares than the vault holds" }
    val asset =
      when (val result = client.vaultCollateral.shareCollateral(vaultAddress, subaccount)) {
        is AptosResult.Success -> result.value.assetMetadata
        is AptosResult.Failure -> error("Calovan couldn't read this vault's shares")
      }
    try {
      emitAll(
        trading.executeCommand(
          command =
            DecibelCommand.PledgeCollateral(
              subaccount = subaccount,
              assetMetadata = asset,
              // The chain takes one signed amount: positive pledges, negative releases.
              shares = units.toLong().let { if (pledge) it else -it },
            ),
          prompt = prompt.copy(requireFreshAuthorization = true),
          feePayment = feePayment,
        ),
      )
    } finally {
      runSuspendCatching { onRestoreTrading() }
    }
  }

  /** Decibel stores shares with six decimals, as the vault performance reader also assumes. */
  private fun ULong.toShareAmount(): Double = toDouble() / 1_000_000.0

  private companion object {
    const val USDC_DECIMALS = 6
    const val SHARE_DECIMALS = 6
  }
}
