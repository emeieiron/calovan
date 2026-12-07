package com.calovan.app.feature.settings

import com.calovan.app.data.AccountRepository
import com.calovan.app.data.SessionRepository
import com.calovan.app.data.WalletRepository
import com.calovan.app.security.VaultPrompt
import com.calovan.app.venue.model.ActionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class SettingsAccountsController(
  private val wallets: WalletRepository,
  private val accounts: AccountRepository,
  private val sessions: SessionRepository?,
  private val scope: CoroutineScope,
  private val local: MutableStateFlow<SettingsUiState>,
  private val launchAction: (String, suspend () -> Unit) -> Unit,
) {
  private var secretClearJob: Job? = null

  fun loadDelegations() =
    launchAction("Authorized keys couldn’t be loaded.") {
      local.update { it.copy(delegations = emptyList(), delegationsLoaded = false) }
      val delegates = accounts.delegations()
      local.update { it.copy(delegations = delegates, delegationsLoaded = true) }
    }

  fun revokeDelegate(address: String) =
    launchAction("Trading access is unchanged.") {
      val result =
        accounts.revokeDelegation(
          address,
          VaultPrompt("Revoke trading access", "Confirm your identity"),
        )
      check(result is ActionState.Committed) { "Revoking access failed. Try again." }
      val delegates = accounts.delegations()
      local.update { it.copy(delegations = delegates) }
    }

  fun exportOwner() =
    reveal("Recovery phrase") {
      wallets.exportOwnerMnemonic(VaultPrompt("Show recovery phrase", "Confirm your identity"))
    }

  fun exportApi() =
    reveal("Trading key") {
      wallets.exportApiWallet(VaultPrompt("Show trading key", "Confirm your identity"))
    }

  fun removeOwner() =
    launchAction("The owner key is still on this device.") {
      wallets.removeOwner(VaultPrompt("Remove owner key", "Confirm your identity"))
      sessions?.invalidate()
      accounts.restoreTrading()
    }

  fun removeApi() =
    launchAction("The trading key is still on this device.") {
      wallets.removeApiWallet(VaultPrompt("Remove trading key", "Confirm your identity"))
      sessions?.invalidate()
      accounts.restoreTrading()
    }

  private fun reveal(label: String, read: suspend () -> String) =
    launchAction("That secret couldn’t be shown.") {
      val value = read()
      local.update { it.copy(revealedSecretLabel = label, revealedSecret = value) }
      secretClearJob?.cancel()
      secretClearJob = scope.launch {
        delay(SECRET_REVEAL_MS)
        hideSecret()
      }
    }

  fun hideSecret() {
    secretClearJob?.cancel()
    local.update { it.copy(revealedSecretLabel = null, revealedSecret = null) }
  }

  private companion object {
    const val SECRET_REVEAL_MS = 60_000L
  }
}
