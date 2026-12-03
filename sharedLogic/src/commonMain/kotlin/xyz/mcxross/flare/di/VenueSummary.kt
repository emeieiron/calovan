package xyz.mcxross.flare.di

import xyz.mcxross.flare.data.BIP39_WORD_COUNTS
import xyz.mcxross.flare.data.CREDENTIAL_WHITESPACE_REGEX
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.venue.VenueDescriptor

enum class VenueSetupStatus {
  /** Wallet exists and venue trading setup is complete. */
  READY,

  /** Wallet exists and setup was deferred waiting for the first deposit (e.g. Hyperliquid). */
  AWAITING_FUNDS,

  /**
   * Wallet exists but on-chain trading account / delegation still needs to finish (e.g. Decibel).
   */
  NEEDS_SETUP,

  /** No wallet configured on this venue yet; markets remain browseable. */
  NOT_CONFIGURED,
}

/** Reactive summary of one venue's readiness and cached balance for the venue switcher. */
data class VenueSummary(
  val descriptor: VenueDescriptor,
  val setupStatus: VenueSetupStatus,
  val hasWallet: Boolean,
  val hasOwnerWallet: Boolean,
  val accountValueUsd: Double? = null,
  val ownerAddress: String? = null,
  val selectedSubaccount: String? = null,
  val ownerBackupConfirmed: Boolean = true,
  val tradingAccountOpened: Boolean = false,
  val activeProfileId: String? = null,
  val createdInApp: Boolean = false,
  val ownerIsRecoveryPhrase: Boolean? = null,
) {
  val venueId: String
    get() = descriptor.id

  /**
   * True when this venue holds a locally generated wallet whose phrase hasn't been verified yet.
   */
  val backupPending: Boolean
    get() = hasOwnerWallet && !ownerBackupConfirmed
}

/**
 * Another venue on this device that holds an owner BIP-39 recovery phrase, which can derive a
 * native key for a newly activated venue without forcing the user to back up another phrase.
 */
data class ReusablePhraseSource(
  val venueId: String,
  val venueDisplayName: String,
  val profileId: String,
  val ownerAddress: String,
)

/** Cross-venue provider bound in each venue's Koin container for opt-in phrase reuse & sync. */
interface ReusablePhraseProvider {
  suspend fun sourcesFor(targetVenueId: String): List<ReusablePhraseSource>

  suspend fun readPhrase(source: ReusablePhraseSource, prompt: VaultPrompt): String

  /**
   * Provisions a newly created or imported BIP-39 recovery phrase across all unconfigured sibling
   * venues so one Flare wallet derives Aptos (Decibel), HyperCore (Hyperliquid), and Solana
   * (Jupiter) keys atomically — without running sibling on-chain activation until traded on.
   *
   * Returns the display names of any sibling venues that failed to derive so callers can surface an
   * explicit retry instead of silently leaving a venue unconfigured.
   */
  suspend fun provisionSiblingVenues(
    sourceVenueId: String,
    phrase: String,
    createdInApp: Boolean,
  ): List<String> = emptyList()
}

internal fun isLikelyRecoveryPhrase(raw: String): Boolean {
  val words = raw.trim().split(CREDENTIAL_WHITESPACE_REGEX).filter(String::isNotEmpty)
  return words.size in BIP39_WORD_COUNTS &&
    words.all { word -> word.all { it in 'a'..'z' || it in 'A'..'Z' } }
}
