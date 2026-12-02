package xyz.mcxross.flare.feature.onboarding

import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import xyz.mcxross.flare.data.OwnerBackup
import xyz.mcxross.flare.data.WalletRepository
import xyz.mcxross.flare.di.ReusablePhraseProvider
import xyz.mcxross.flare.di.ReusablePhraseSource
import xyz.mcxross.flare.di.isLikelyRecoveryPhrase
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AccountProfile
import xyz.mcxross.flare.venue.VenueSetup

internal class OnboardingBackupController(
  private val wallets: WalletRepository,
  private val setup: VenueSetup,
  private val local: MutableStateFlow<OnboardingUiState>,
  private val chooseTradingAccount: suspend (Boolean) -> Unit,
  private val activeProfile: suspend () -> AccountProfile?,
  private val onCreatedProfile: (String) -> Unit,
  private val launchAction: (String, suspend () -> Unit) -> Unit,
  private val reusablePhrases: ReusablePhraseProvider? = null,
  private val venueId: String = "",
  private val venueDisplayName: String = "",
  private val isWalletOnly: () -> Boolean = { false },
  private val onFinishWalletOnly: suspend () -> Unit = {},
) {
  fun createOwner() =
    launchAction("Your account wasn’t created.") {
      val backup =
        wallets.createOwner(
          VaultPrompt(title = "Create account", subtitle = "Confirm your identity"),
        )
      onCreatedProfile("owner_${backup.address}")
      showBackup(backup)
    }

  fun importOwner() =
    launchAction("That recovery phrase wasn’t imported.") {
      val rawCredential = local.value.input.trim()
      val address =
        wallets.importOwner(
          phrase = rawCredential,
          prompt = VaultPrompt(title = "Import account", subtitle = "Confirm your identity"),
        )
      onCreatedProfile("owner_$address")
      val failedSiblings =
        if (isLikelyRecoveryPhrase(rawCredential)) {
          reusablePhrases
            ?.provisionSiblingVenues(
              sourceVenueId = venueId,
              phrase = rawCredential,
              createdInApp = false,
            )
            .orEmpty()
        } else {
          emptyList()
        }
      local.value = local.value.copy(input = "", failedSiblingVenues = failedSiblings)
      if (isWalletOnly()) {
        onFinishWalletOnly()
      } else {
        chooseTradingAccount(true)
      }
    }

  /**
   * Derives this venue's native chain account from a BIP-39 recovery phrase already backed up on
   * another venue, then runs this venue's full trading-account / delegation / deposit setup.
   */
  fun reuseExistingPhrase(source: ReusablePhraseSource) =
    launchAction("Your recovery phrase couldn’t be reused here.") {
      val provider =
        checkNotNull(reusablePhrases) { "Recovery phrase reuse is unavailable on this build." }
      val phrase =
        provider.readPhrase(
          source = source,
          prompt =
            VaultPrompt(
              title = "Reuse recovery phrase",
              subtitle = "Use your ${source.venueDisplayName} phrase for $venueDisplayName",
            ),
        )
      val address =
        wallets.importOwner(
          phrase = phrase,
          prompt =
            VaultPrompt(
              title = "Set up $venueDisplayName",
              subtitle = "Confirm your identity",
              requireFreshAuthorization = false,
            ),
        )
      onCreatedProfile("owner_$address")
      local.value = local.value.copy(input = "")
      chooseTradingAccount(true)
    }

  fun confirmBackup() =
    launchAction("Your backup wasn’t confirmed.") {
      val state = local.value
      val matches =
        state.confirmationIndices.all { index ->
          state.confirmations[index]?.trim()?.lowercase() == state.backupWords[index].lowercase()
        }
      require(matches) { "The confirmation words do not match the recovery phrase" }
      val phrase = state.backupWords.joinToString(" ")
      wallets.confirmOwnerBackup()
      val failedSiblings =
        reusablePhrases
          ?.provisionSiblingVenues(
            sourceVenueId = venueId,
            phrase = phrase,
            createdInApp = true,
          )
          .orEmpty()
      val cleared =
        state.copy(
          backupWords = emptyList(),
          confirmationIndices = emptyList(),
          confirmationOptions = emptyMap(),
          confirmations = emptyMap(),
          failedSiblingVenues = failedSiblings,
        )
      if (isWalletOnly()) {
        local.value = cleared
        onFinishWalletOnly()
      } else if (activeProfile()?.createdInApp == true && setup.openTradingAccount) {
        // A wallet made here has nothing to look up: it goes straight to opening its trading
        // account.
        local.value = cleared.copy(step = OnboardingStep.OPEN_ACCOUNT, accountOpened = false)
      } else {
        local.value = cleared
        chooseTradingAccount(true)
      }
    }

  fun changeConfirmation(index: Int, value: String) {
    val state = local.value
    val word = state.backupWords.getOrNull(index)
    local.value =
      if (word == null || value.trim().equals(word, ignoreCase = true)) {
        state.copy(
          confirmations = state.confirmations + (index to value),
          error = null,
        )
      } else {
        state.copy(error = "That’s not word ${index + 1}. Try another.")
      }
  }

  /**
   * Uncovers the recovery phrase. Once setup has been away from the screen the words are no longer
   * held, so they're read back from the vault, which asks the person to confirm it's them.
   */
  fun revealBackup() {
    if (local.value.backupWords.isNotEmpty()) {
      local.value = local.value.copy(backupRevealed = true)
      return
    }
    launchAction("Your recovery phrase couldn’t be shown.") {
      val owner = checkNotNull(wallets.profile.first().ownerAddress) { "No account to back up" }
      val phrase =
        wallets.exportOwnerMnemonic(VaultPrompt("Show recovery phrase", "Confirm your identity"))
      showBackup(OwnerBackup(owner, phrase.split(' ')), revealed = true)
    }
  }

  private fun showBackup(backup: OwnerBackup, revealed: Boolean = false) {
    val indices = backup.words.indices.shuffled(Random.Default).take(3).sorted()
    local.value =
      local.value.copy(
        step = OnboardingStep.SHOW_BACKUP,
        input = "",
        backupWords = backup.words,
        backupRevealed = revealed,
        confirmationIndices = indices,
        confirmationOptions = indices.associateWith { choicesFor(it, backup.words) },
        confirmations = emptyMap(),
      )
  }

  /** The word at [index] and two other words from the same phrase, in random order. */
  private fun choicesFor(index: Int, words: List<String>): List<String> {
    val word = words[index]
    val others = words.filterIndexed { i, other -> i != index && other != word }.distinct()
    return (others.shuffled(Random.Default).take(2) + word).shuffled(Random.Default)
  }

  /**
   * Drops anything secret when setup leaves the screen, but keeps the person's place: an import
   * keeps its step without the pasted key, and a backup is covered again, to be read back when
   * revealed.
   */
  fun clearSecrets() {
    val state = local.value
    local.value =
      when (state.step) {
        OnboardingStep.IMPORT -> state.copy(input = "", error = null)
        OnboardingStep.SHOW_BACKUP,
        OnboardingStep.CONFIRM_BACKUP ->
          state.copy(
            step = OnboardingStep.SHOW_BACKUP,
            backupWords = emptyList(),
            backupRevealed = false,
            confirmationIndices = emptyList(),
            confirmationOptions = emptyMap(),
            confirmations = emptyMap(),
            error = null,
          )
        else -> state
      }
  }
}
