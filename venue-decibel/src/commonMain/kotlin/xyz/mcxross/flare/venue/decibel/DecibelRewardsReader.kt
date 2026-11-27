package xyz.mcxross.flare.venue.decibel

import kotlinx.coroutines.flow.first
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.decibel.DecibelClient
import xyz.mcxross.flare.decibel.model.AmpsBreakdown
import xyz.mcxross.flare.decibel.model.TierInfo
import xyz.mcxross.flare.decibel.model.TradingStreak as DecibelTradingStreak
import xyz.mcxross.flare.decibel.model.UserCampaigns
import xyz.mcxross.flare.feature.referrals.ReferralEligibility
import xyz.mcxross.flare.feature.referrals.ReferralRepository
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.venue.model.ReferralSummary
import xyz.mcxross.flare.venue.model.Rewards
import xyz.mcxross.flare.venue.model.SeriesPoint
import xyz.mcxross.flare.venue.model.TradingFees

internal class DecibelRewardsReader(
  private val client: DecibelClient,
  private val preferences: AppPreferences,
  private val referrals: ReferralRepository?,
  private val readSession: DecibelReadSession,
) {
  suspend fun fees(): TradingFees? {
    val account = preferences.values.first().selectedSubaccount ?: return null
    return readSession.readAccount(account) { client.accounts.fees(account) }?.toTradingFees()
  }

  suspend fun rewards(): Rewards {
    val streak = runSuspendCatching { tradingStreak() }
    val amps = runSuspendCatching { ampsBreakdown() }
    val tier = runSuspendCatching { tierInfo() }
    val campaigns = runSuspendCatching { accountCampaigns() }
    val referral = runSuspendCatching { referralSummary() }
    // Public season totals; a failure here only costs the rank its context.
    val global = runSuspendCatching { client.accounts.globalPoints() }.getOrNull()
    return decibelRewards(streak, amps, tier, campaigns, referral, global = global)
  }

  suspend fun pointsHistory(): List<SeriesPoint> =
    readSession.readOwner { client.accounts.dailyAmps(it).toPointsHistory() }.orEmpty()

  private suspend fun accountCampaigns(): UserCampaigns? {
    val account = preferences.values.first().selectedSubaccount ?: return null
    return readSession.readAccount(account) { client.accounts.campaigns(account) }
  }

  private suspend fun tradingStreak(): DecibelTradingStreak? = readSession.readOwner {
    client.accounts.streak(it)
  }

  private suspend fun ampsBreakdown(): AmpsBreakdown? = readSession.readOwner {
    client.accounts.amps(it)
  }

  private suspend fun tierInfo(): TierInfo? = readSession.readOwner { client.accounts.tier(it) }

  private suspend fun referralSummary(): ReferralSummary? = readSession.readOwner {
    decibelReferral(client.accounts.referrerStats(it), client.accounts.accountReferral(it))
  }

  suspend fun redeemReferralCode(code: String): Boolean {
    val owner = preferences.values.first().ownerAddress ?: return false
    val repository = referrals ?: return false
    return repository
      .apply(
        owner,
        code,
        VaultPrompt(
          "Apply referral code",
          "Confirm your identity",
          requireFreshAuthorization = true,
        ),
      )
      .eligibility == ReferralEligibility.BOUND
  }
}
