package xyz.mcxross.flare.feature.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.CredentialParser
import xyz.mcxross.flare.data.SessionRepository
import xyz.mcxross.flare.data.WalletRepository
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.accountNameError
import xyz.mcxross.flare.store.tradingAccountDisplayName
import xyz.mcxross.flare.store.tradingAccountNickname
import xyz.mcxross.flare.store.walletDisplayName
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.TradingAccount

internal class SettingsAccountsController(
  private val preferences: AppPreferences,
  private val wallets: WalletRepository,
  private val accounts: AccountRepository,
  private val sessions: SessionRepository?,
  private val credentials: CredentialParser,
  private val capabilities: VenueCapabilities,
  private val builderController: SettingsBuilderFeeController,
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

  fun selectProfile(id: String) =
    launchAction("That account couldn’t be opened.") {
      hideSecret()
      preferences.activateProfile(id)
      accounts.restoreTrading()
      loadSubaccounts()
    }

  fun selectSubaccount(profileId: String, subaccountAddress: String) =
    launchAction("Selecting trading subaccount failed.") {
      val current = preferences.values.first()
      if (current.activeProfileId != profileId) {
        preferences.activateProfile(profileId)
      }
      val prompt = VaultPrompt("Select trading subaccount", "Confirm your identity")
      accounts.selectTradingAccount(subaccountAddress, prompt)
      runSuspendCatching { accounts.prepareTradingWallet(prompt) }
      if (preferences.values.first().ownerAddress != null) {
        runSuspendCatching { accounts.refreshBuilderApprovals() }
        builderController.approveBuilderSupport(prompt)
      }
      loadSubaccounts()
    }

  fun createSubaccountForActiveProfile() =
    launchAction("Creating trading subaccount failed.") {
      val current = preferences.values.first()
      val owner =
        current.ownerAddress ?: error("An owner wallet is required to create a subaccount")
      local.update { it.copy(creatingSubaccount = true) }
      try {
        val before = runSuspendCatching {
          accounts.subaccounts(owner)
        }
          .getOrDefault(emptyList())
          .map { it.address }
          .toSet()
        val prompt = VaultPrompt("Create trading subaccount", "Confirm your identity")
        // One confirmation covers opening the account, enabling trading and builder support.
        accounts.confirmedSetup(prompt) {
          val result = accounts.createSubaccount(prompt)
          check(result is ActionState.Committed) {
            (result as? ActionState.Failed)?.message ?: "Subaccount transaction failed. Try again."
          }
          val created = accounts.createdSubaccount(result) ?: awaitNewSubaccount(owner, before)
          showOpenedSubaccount(owner, created)
          accounts.selectTradingAccount(created, prompt)
          accounts.prepareTradingWallet(prompt)
          builderController.approveBuilderSupport(prompt)
        }
        loadSubaccounts()
      } finally {
        local.update { it.copy(creatingSubaccount = false) }
      }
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

  /** Polls the exchange's listing for the account that wasn't there [before]. */
  private suspend fun awaitNewSubaccount(owner: String, before: Set<String>): String {
    repeat(NEW_ACCOUNT_CHECKS) {
      delay(NEW_ACCOUNT_CHECK_MS)
      runSuspendCatching { accounts.subaccounts(owner) }
        .getOrNull()
        ?.firstOrNull { it.address !in before }
        ?.let {
          return it.address
        }
    }
    error("Your trading account is open but isn’t showing yet. Select it once it appears.")
  }

  fun changeAccountName(name: String) {
    local.update { state ->
      state.copy(
        nameEditor =
          state.nameEditor?.let {
            if (it.saving) it
            else
              it.copy(
                name = name,
                useDefault = it.useDefault && name == it.defaultName,
                error = accountNameError(name),
              )
          },
      )
    }
  }

  fun useDefaultAccountName() {
    local.update { state ->
      state.copy(
        nameEditor =
          state.nameEditor?.let {
            if (it.saving || !it.hasCustomName) it
            else it.copy(name = it.defaultName, useDefault = true, error = null)
          },
      )
    }
  }

  fun dismissAccountName() {
    local.update { if (it.nameEditor?.saving == true) it else it.copy(nameEditor = null) }
  }

  fun openNameEditor(profileId: String, address: String? = null) {
    if (local.value.nameEditor?.saving == true) return
    scope.launch {
      val profiles = preferences.values.first().profiles
      val profile = profiles.firstOrNull { it.id == profileId } ?: return@launch
      val subaccounts = profile.ownerAddress?.let { local.value.subaccountsByOwner[it] }.orEmpty()
      val position =
        if (address == null) -1
        else subaccounts.indexOfFirst { credentials.sameAddress(it.address, address) }
      val label =
        if (address == null) profile.walletDisplayName(profiles.indexOf(profile))
        else
          profile.tradingAccountDisplayName(
            address,
            subaccounts.getOrNull(position)?.label,
            position.coerceAtLeast(0),
          )
      val defaultName =
        if (address == null) "Wallet ${profiles.indexOf(profile) + 1}"
        else
          subaccounts.getOrNull(position)?.label?.takeIf(String::isNotBlank)
            ?: "Trading account ${position.coerceAtLeast(0) + 1}"
      local.update {
        it.copy(
          nameEditor =
            AccountNameEditor(
              profileId = profileId,
              address = address ?: (profile.ownerAddress ?: profile.apiWalletAddress).orEmpty(),
              tradingAccount = address != null,
              originalName = label,
              defaultName = defaultName,
              hasCustomName =
                if (address == null) profile.walletName != null
                else profile.tradingAccountNickname(address) != null,
            ),
        )
      }
    }
  }

  fun saveAccountName() {
    val editor = local.value.nameEditor ?: return
    if (!editor.canSave) return
    local.update { it.copy(nameEditor = editor.copy(saving = true, error = null)) }
    scope.launch {
      runSuspendCatching {
        if (editor.useDefault) {
          if (editor.tradingAccount)
            preferences.resetTradingAccountName(editor.profileId, editor.address)
          else preferences.resetWalletName(editor.profileId)
        } else if (editor.tradingAccount)
          preferences.renameTradingAccount(editor.profileId, editor.address, editor.name)
        else preferences.renameWallet(editor.profileId, editor.name)
      }
        .onSuccess { local.update { it.copy(nameEditor = null) } }
        .onFailure {
          local.update {
            it.copy(nameEditor = editor.copy(error = "The name couldn’t be saved. Try again."))
          }
        }
    }
  }

  fun loadSubaccounts() {
    // Venues without trading accounts show the selected account alone.
    if (!capabilities.subaccounts) return
    scope.launch {
      val owners = preferences.values.first().profiles.mapNotNull { it.ownerAddress }.distinct()
      val read = owners.associateWith {
        runSuspendCatching { accounts.subaccounts(it) }.getOrNull()
      }
      local.update { state ->
        val shown = state.subaccountsByOwner.toMutableMap()
        for ((owner, listed) in read) {
          // A read that failed leaves the list as it was rather than emptying it.
          listed ?: continue
          val unlisted =
            shown[owner].orEmpty().filter { account ->
              state.openedSubaccounts.any { credentials.sameAddress(it, account.address) } &&
                listed.none { credentials.sameAddress(it.address, account.address) }
            }
          shown[owner] = listed + unlisted
        }
        state.copy(subaccountsByOwner = shown, subaccountsLoaded = true)
      }
    }
  }

  /** Shows an account the moment it's opened, with the others, before the exchange lists it. */
  private fun showOpenedSubaccount(owner: String, address: String) = local.update { state ->
    val shown = state.subaccountsByOwner[owner].orEmpty()
    if (shown.any { credentials.sameAddress(it.address, address) }) return@update state
    state.copy(
      subaccountsByOwner =
        state.subaccountsByOwner + (owner to shown + TradingAccount(address, owner)),
      openedSubaccounts = state.openedSubaccounts + address,
    )
  }

  private companion object {
    const val SECRET_REVEAL_MS = 60_000L
    const val NEW_ACCOUNT_CHECKS = 10
    const val NEW_ACCOUNT_CHECK_MS = 1_500L
  }
}
