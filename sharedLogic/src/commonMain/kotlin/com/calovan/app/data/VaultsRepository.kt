package com.calovan.app.data

import com.calovan.app.security.VaultPrompt
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.VaultCollateral
import com.calovan.app.venue.model.VaultPosition
import com.calovan.app.venue.model.VaultSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * The venue's vaults and the selected account's stakes in them, in the neutral models of
 * `com.calovan.app.venue.model`. Only venues with vaults bind it; where nothing is bound the
 * screens leave vaults out.
 */
interface VaultsRepository {
  suspend fun vaults(limit: Int = 50): List<VaultSummary>

  /** The selected account's stakes in vaults. */
  suspend fun vaultPositions(): List<VaultPosition>

  fun contribute(
    vaultAddress: String,
    amount: String,
    prompt: VaultPrompt,
    feePayment: FeePayment = FeePayment.SPONSORED,
  ): Flow<ActionState>

  fun redeem(
    vaultAddress: String,
    shares: String,
    prompt: VaultPrompt,
    feePayment: FeePayment = FeePayment.SPONSORED,
  ): Flow<ActionState>

  /**
   * How much of this vault's shares the account may pledge as margin and already has, or null where
   * the venue doesn't take vault shares as collateral.
   */
  suspend fun collateral(vaultAddress: String): VaultCollateral? = null

  /**
   * Pledges [shares] of the vault as margin, or releases them when [pledge] is false. Only venues
   * whose [collateral] answers offer it.
   */
  fun setCollateral(
    vaultAddress: String,
    shares: String,
    pledge: Boolean,
    prompt: VaultPrompt,
    feePayment: FeePayment = FeePayment.SPONSORED,
  ): Flow<ActionState> =
    flowOf(
      ActionState.Failed("Vault shares aren't collateral here", definitelyNotSubmitted = true),
    )
}
