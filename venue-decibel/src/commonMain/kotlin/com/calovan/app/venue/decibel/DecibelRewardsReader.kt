package com.calovan.app.venue.decibel

import com.calovan.app.core.runSuspendCatching
import com.calovan.app.decibel.DecibelClient
import com.calovan.app.decibel.model.AmpsBreakdown
import com.calovan.app.decibel.model.TierInfo
import com.calovan.app.decibel.model.TradingStreak as DecibelTradingStreak
import com.calovan.app.decibel.model.UserCampaigns
import com.calovan.app.feature.referrals.ReferralEligibility
import com.calovan.app.feature.referrals.ReferralRepository
import com.calovan.app.security.VaultPrompt
import com.calovan.app.store.AppPreferences
import com.calovan.app.venue.model.ReferralSummary
import com.calovan.app.venue.model.Rewards
import com.calovan.app.venue.model.SeriesPoint
import com.calovan.app.venue.model.TradingFees
import kotlinx.coroutines.flow.first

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
