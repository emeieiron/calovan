package xyz.mcxross.flare.feature.portfolio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.VaultsRepository
import xyz.mcxross.flare.data.formatBalance
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.data.formatTokenBalance
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.venue.VaultMinimums
import xyz.mcxross.flare.venue.VaultTerms
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.VaultSummary

internal class PortfolioVaultsController(
  private val accounts: AccountRepository,
  private val vaultsRepository: VaultsRepository?,
  private val vaultMinimums: VaultMinimums?,
  private val vaultTerms: VaultTerms,
  private val scope: CoroutineScope,
  private val local: MutableStateFlow<PortfolioUiState>,
  private val launchAction: (String, suspend () -> Unit) -> Unit,
) {
  private var vaultsJob: Job? = null
  private var collateralKey: Pair<String, String?>? = null

  fun onSubaccountChanged() {
    refreshVaults()
    val inspected = local.value.vaultCollateralAddress
    local.update { it.copy(vaultCollateralAddress = null, vaultCollateral = null) }
    inspected?.let { inspectVaultCollateral(it) }
  }

  fun openVaultAction(vault: VaultSummary, mode: VaultActionMode) {
    local.update {
      it.copy(
        selectedVault = vault,
        vaultAction = mode,
        vaultAmountInput = "",
        vaultTransaction = null,
        actionError = null,
      )
    }
  }

  fun changeVaultAmount(value: String) {
    local.update {
      it.copy(
        vaultAmountInput = decimalCharacters(value),
        vaultTransaction = null,
        actionError = null,
      )
    }
  }

  fun dismissVaultAction() {
    local.update {
      it.copy(
        selectedVault = null,
        vaultAction = null,
        vaultAmountInput = "",
        vaultTransaction = null,
        actionError = null,
      )
    }
  }

  /** A venue that doesn't take vault shares as margin simply answers null and shows nothing. */
  fun inspectVaultCollateral(vaultAddress: String) {
    val repository = vaultsRepository ?: return
    val key = vaultAddress to accounts.snapshot.value.account
    collateralKey = key
    // Another vault's balances must never stand in for this one's; a repeat read swaps in place.
    if (local.value.vaultCollateralAddress != vaultAddress)
      local.update { it.copy(vaultCollateralAddress = vaultAddress, vaultCollateral = null) }
    scope.launch {
      val collateral = runSuspendCatching { repository.collateral(vaultAddress) }.getOrNull()
      if (collateralKey == key) local.update { it.copy(vaultCollateral = collateral) }
    }
  }

  fun refreshVaults() {
    val repository = vaultsRepository ?: return
    if (vaultsJob?.isActive == true) return
    vaultsJob = scope.launch {
      local.update { it.copy(vaultsLoading = true) }
      runSuspendCatching {
        val vaults = repository.vaults()
        val positions = repository.vaultPositions()
        local.update {
          it.copy(
            vaults = vaults,
            accountVaults = positions,
            vaultsLoaded = true,
            vaultsError = null,
          )
        }
      }
        .onFailure {
          local.update {
            it.copy(vaultsError = "Vaults are temporarily unavailable. Reconnecting automatically.")
          }
        }
      local.update { it.copy(vaultsLoading = false) }
    }
  }

  fun refreshIfErrored() {
    if (local.value.vaultsError != null && vaultsJob?.isActive != true) refreshVaults()
  }

  fun submitVaultAction() {
    val state = local.value
    val vault = state.selectedVault ?: return
    val mode = state.vaultAction ?: return
    val amount = state.vaultAmountInput.trim()
    val parsedAmount = amount.toDoubleOrNull() ?: 0.0
    if (amount.isBlank() || parsedAmount <= 0.0) {
      local.update { it.copy(actionError = "Enter a valid positive amount") }
      return
    }
    val minimums = vaultMinimums
    if (mode == VaultActionMode.DEPOSIT && minimums != null && parsedAmount < minimums.deposit) {
      local.update {
        it.copy(
          actionError =
            "The minimum deposit for ${minimums.vaults} is ${formatQuantity(minimums.deposit, 2)} USDC.",
        )
      }
      return
    }
    if (mode == VaultActionMode.REDEEM) {
      val position = state.accountVaults.firstOrNull { it.vault.address == vault.address }
      val maxShares = position?.shares ?: 0.0
      if (minimums != null && parsedAmount < minimums.redemptionShares) {
        local.update {
          it.copy(
            actionError =
              "The minimum redemption for ${minimums.vaults} is " +
                "${formatQuantity(minimums.redemptionShares, 4)} shares.",
          )
        }
        return
      }
      if (maxShares > 0.0 && parsedAmount > maxShares) {
        local.update {
          it.copy(
            actionError =
              if (vaultTerms.stakeInUsdc) "You can redeem up to ${formatBalance(maxShares)}."
              else
                "You cannot redeem more than your balance of ${formatTokenBalance(maxShares)} shares.",
          )
        }
        return
      }
    }
    // Pledging and releasing are bounded by what the venue says is movable right now.
    val collateral = state.collateralFor(vault.address)
    if (
      mode == VaultActionMode.PLEDGE && collateral != null && parsedAmount > collateral.pledgeable
    ) {
      local.update {
        it.copy(
          actionError =
            "You can pledge up to ${formatTokenBalance(collateral.pledgeable)} shares. " +
              "Shares still inside the vault's lockup cannot be used as margin.",
        )
      }
      return
    }
    if (
      mode == VaultActionMode.RELEASE && collateral != null && parsedAmount > collateral.pledged
    ) {
      local.update {
        it.copy(actionError = "You have ${formatTokenBalance(collateral.pledged)} shares pledged.")
      }
      return
    }
    val repository = vaultsRepository ?: return
    launchAction(
      when (mode) {
        VaultActionMode.DEPOSIT -> "Vault deposit failed."
        VaultActionMode.REDEEM -> "Vault redemption failed."
        VaultActionMode.PLEDGE -> "Using the shares as margin failed."
        VaultActionMode.RELEASE -> "Releasing the shares failed."
      },
    ) {
      val prompt =
        VaultPrompt(
          title =
            when (mode) {
              VaultActionMode.DEPOSIT -> "Contribute to ${vault.name}"
              VaultActionMode.REDEEM -> "Redeem from ${vault.name}"
              VaultActionMode.PLEDGE -> "Use ${vault.name} shares as margin"
              VaultActionMode.RELEASE -> "Release ${vault.name} shares"
            },
          subtitle = "Confirm with owner wallet",
        )
      val flow =
        when (mode) {
          VaultActionMode.DEPOSIT -> repository.contribute(vault.address, amount, prompt)
          VaultActionMode.REDEEM -> repository.redeem(vault.address, amount, prompt)
          VaultActionMode.PLEDGE ->
            repository.setCollateral(vault.address, amount, pledge = true, prompt = prompt)
          VaultActionMode.RELEASE ->
            repository.setCollateral(vault.address, amount, pledge = false, prompt = prompt)
        }
      flow.collect { transaction ->
        local.update { it.copy(vaultTransaction = transaction) }
      }
      when (val terminal = local.value.vaultTransaction) {
        is ActionState.Committed -> {
          refreshVaults()
          inspectVaultCollateral(vault.address)
          accounts.refresh()
          // Keep the committed action visible until the receipt is dismissed.
        }
        is ActionState.Failed -> error(terminal.message)
        else -> Unit
      }
    }
  }
}
