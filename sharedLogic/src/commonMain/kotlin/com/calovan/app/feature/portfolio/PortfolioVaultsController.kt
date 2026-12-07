package com.calovan.app.feature.portfolio

import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.VaultsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class PortfolioVaultsController(
  private val vaultsRepository: VaultsRepository?,
  private val scope: CoroutineScope,
  private val local: MutableStateFlow<PortfolioUiState>,
) {
  private var vaultsJob: Job? = null

  fun onSubaccountChanged() {
    refreshVaults()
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
}
