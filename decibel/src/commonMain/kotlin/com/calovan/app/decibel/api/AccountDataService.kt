package com.calovan.app.decibel.api

import com.calovan.app.decibel.model.AccountOverview
import com.calovan.app.decibel.model.AccountReferralInfo
import com.calovan.app.decibel.model.AccountVaultPerformance
import com.calovan.app.decibel.model.AmpsBreakdown
import com.calovan.app.decibel.model.AssetType
import com.calovan.app.decibel.model.Delegation
import com.calovan.app.decibel.model.FundHistory
import com.calovan.app.decibel.model.FundMovement
import com.calovan.app.decibel.model.FundingPayment
import com.calovan.app.decibel.model.GlobalPointsStats
import com.calovan.app.decibel.model.MarketTrade
import com.calovan.app.decibel.model.Order
import com.calovan.app.decibel.model.OwnerAmpsDaily
import com.calovan.app.decibel.model.Page
import com.calovan.app.decibel.model.PortfolioChartPoint
import com.calovan.app.decibel.model.Position
import com.calovan.app.decibel.model.ReferralCodeInfo
import com.calovan.app.decibel.model.ReferralRedemptionRequest
import com.calovan.app.decibel.model.ReferralRedemptionResponse
import com.calovan.app.decibel.model.ReferrerStats
import com.calovan.app.decibel.model.Subaccount
import com.calovan.app.decibel.model.TierInfo
import com.calovan.app.decibel.model.TradingStreak
import com.calovan.app.decibel.model.TwapOrder
import com.calovan.app.decibel.model.UserCampaigns
import com.calovan.app.decibel.model.VaultInfo
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

interface AccountDataService {
  suspend fun fees(account: String): com.calovan.app.decibel.model.AccountFees? = null

  suspend fun overview(account: String): AccountOverview

  suspend fun positions(account: String, market: String? = null): List<Position>

  suspend fun openOrders(
    account: String,
    limit: Int = 200,
    offset: Int = 0,
    assetType: AssetType? = null,
  ): Page<Order>

  suspend fun orderHistory(
    account: String,
    limit: Int = 100,
    offset: Int = 0,
    assetType: AssetType? = null,
  ): Page<Order>

  suspend fun tradeHistory(
    account: String,
    limit: Int = 100,
    offset: Int = 0,
    assetType: AssetType? = null,
  ): Page<MarketTrade>

  suspend fun fundingHistory(
    account: String,
    limit: Int = 100,
    offset: Int = 0,
  ): Page<FundingPayment>

  suspend fun subaccounts(owner: String): List<Subaccount>

  suspend fun delegations(subaccount: String): List<Delegation>

  suspend fun portfolioChart(
    account: String,
    timeRange: String = "1D",
    metric: String = "account_value",
  ): List<PortfolioChartPoint>

  suspend fun fundHistory(
    account: String,
    limit: Int = 100,
    offset: Int = 0,
  ): Page<FundMovement>

  suspend fun streak(owner: String): TradingStreak?

  suspend fun amps(owner: String): AmpsBreakdown

  suspend fun tier(owner: String): TierInfo?

  suspend fun verifyReferralCode(code: String): ReferralCodeInfo

  suspend fun redeemReferralCode(account: String, code: String): ReferralRedemptionResponse

  suspend fun activeTwaps(account: String): List<TwapOrder>

  suspend fun twapHistory(account: String, limit: Int = 20): List<TwapOrder>

  /** Null when the account has never been a referrer. */
  suspend fun referrerStats(owner: String): ReferrerStats?

  /** Null when the account was never referred. */
  suspend fun accountReferral(owner: String): AccountReferralInfo?

  suspend fun globalPoints(): GlobalPointsStats

  suspend fun dailyAmps(owner: String): OwnerAmpsDaily

  suspend fun campaigns(account: String): UserCampaigns

  suspend fun vaults(limit: Int = 50): List<VaultInfo>

  suspend fun accountVaultPerformance(account: String): List<AccountVaultPerformance>
}

internal class DefaultAccountDataService(private val api: DecibelApi) : AccountDataService {
  override suspend fun fees(account: String): com.calovan.app.decibel.model.AccountFees =
    api.get("user_fee_rates") { parameter("account", account) }

  override suspend fun overview(account: String): AccountOverview =
    api.get("account_overviews") { parameter("account", account) }

  override suspend fun positions(account: String, market: String?): List<Position> =
    api.get("account_positions") {
      parameter("account", account)
      parameter("include_deleted", false)
      market?.let { parameter("market_address", it) }
    }

  override suspend fun openOrders(
    account: String,
    limit: Int,
    offset: Int,
    assetType: AssetType?,
  ): Page<Order> =
    api.get("open_orders") {
      parameter("account", account)
      assetType?.let { parameter("asset_type", it.name.lowercase()) }
      parameter("limit", limit.coerceIn(1, 200))
      parameter("offset", offset.coerceIn(0, 10_000))
    }

  override suspend fun orderHistory(
    account: String,
    limit: Int,
    offset: Int,
    assetType: AssetType?,
  ): Page<Order> =
    api.get("order_history") {
      parameter("account", account)
      assetType?.let { parameter("asset_type", it.name.lowercase()) }
      parameter("limit", limit.coerceIn(1, 200))
      parameter("offset", offset.coerceIn(0, 10_000))
    }

  override suspend fun tradeHistory(
    account: String,
    limit: Int,
    offset: Int,
    assetType: AssetType?,
  ): Page<MarketTrade> =
    api.get("trade_history") {
      parameter("account", account)
      assetType?.let { parameter("asset_type", it.name.lowercase()) }
      parameter("limit", limit.coerceIn(1, 200))
      parameter("offset", offset.coerceIn(0, 10_000))
    }

  override suspend fun fundingHistory(
    account: String,
    limit: Int,
    offset: Int,
  ): Page<FundingPayment> =
    api.get("funding_rate_history") {
      parameter("account", account)
      parameter("limit", limit.coerceIn(1, 200))
      parameter("offset", offset.coerceIn(0, 10_000))
    }

  override suspend fun subaccounts(owner: String): List<Subaccount> {
    val element =
      api.get<kotlinx.serialization.json.JsonElement>("subaccounts") {
        parameter("owner", owner)
      }
    return when (element) {
      is JsonArray -> api.json.decodeFromJsonElement(element)
      is JsonObject -> {
        val items = element["subaccounts"] ?: element["items"] ?: JsonArray(emptyList())
        api.json.decodeFromJsonElement(items)
      }
      else -> emptyList()
    }
  }

  override suspend fun delegations(subaccount: String): List<Delegation> =
    api.get("delegations") { parameter("subaccount", subaccount) }

  override suspend fun portfolioChart(
    account: String,
    timeRange: String,
    metric: String,
  ): List<PortfolioChartPoint> = run {
    val rangeParam =
      when (timeRange.uppercase()) {
        "1D",
        "DAY",
        "DAY_1",
        "24H" -> "24h"
        "1W",
        "WEEK",
        "WEEK_1",
        "7D" -> "7d"
        "1M",
        "MONTH",
        "MONTH_1",
        "30D" -> "30d"
        "90D",
        "3M" -> "90d"
        else -> "all"
      }
    val dataType = if (metric.contains("pnl", ignoreCase = true)) "pnl" else "account_value"
    api.get<List<PortfolioChartPoint>>("portfolio_chart") {
      parameter("account", account)
      parameter("range", rangeParam)
      parameter("data_type", dataType)
    }
  }

  override suspend fun fundHistory(
    account: String,
    limit: Int,
    offset: Int,
  ): Page<FundMovement> {
    val history =
      api.get<FundHistory>("account_fund_history") {
        parameter("account", account)
        parameter("limit", limit.coerceIn(1, 200))
        parameter("offset", offset.coerceIn(0, 10_000))
      }
    return Page(items = history.funds, totalCount = history.total)
  }

  override suspend fun streak(owner: String): TradingStreak? =
    try {
      api.get<TradingStreak>("streaks/account") { parameter("owner", owner) }
    } catch (error: DecibelApiError) {
      if (error.statusCode == 404) null else throw error
    }

  override suspend fun amps(owner: String): AmpsBreakdown =
    api.get("points/amps") { parameter("owner", owner) }

  override suspend fun tier(owner: String): TierInfo? =
    try {
      api.get<TierInfo>("points/tier") { parameter("owner", owner) }
    } catch (error: DecibelApiError) {
      if (error.statusCode == 404) null else throw error
    }

  override suspend fun verifyReferralCode(code: String): ReferralCodeInfo =
    api.get(listOf("referrals", "code", requirePathSegment(code, "referral code")))

  override suspend fun redeemReferralCode(
    account: String,
    code: String,
  ): ReferralRedemptionResponse =
    api.post("referrals/redeem") {
      setBody(ReferralRedemptionRequest(account, code))
    }

  override suspend fun activeTwaps(account: String): List<TwapOrder> =
    try {
      val element = api.get<JsonElement>("active_twaps") { parameter("account", account) }
      decodeTwaps(element)
    } catch (error: DecibelApiError) {
      if (error.statusCode == 404) emptyList() else throw error
    }

  override suspend fun twapHistory(account: String, limit: Int): List<TwapOrder> =
    try {
      val element =
        api.get<JsonElement>("twap_history") {
          parameter("account", account)
          parameter("limit", limit.coerceIn(1, 200))
        }
      decodeTwaps(element)
    } catch (error: DecibelApiError) {
      if (error.statusCode == 404) emptyList() else throw error
    }

  private fun decodeTwaps(element: JsonElement): List<TwapOrder> =
    when (element) {
      is JsonArray -> api.json.decodeFromJsonElement<List<TwapOrder>>(element)
      is JsonObject -> {
        val items = element["items"] ?: element["twaps"] ?: JsonArray(emptyList())
        api.json.decodeFromJsonElement<List<TwapOrder>>(items)
      }
      else -> emptyList()
    }

  override suspend fun referrerStats(owner: String): ReferrerStats? =
    try {
      api.get<ReferrerStats>(listOf("referrals", "stats", requirePathSegment(owner, "owner")))
    } catch (error: DecibelApiError) {
      if (error.statusCode == 404) null else throw error
    }

  override suspend fun accountReferral(owner: String): AccountReferralInfo? =
    try {
      api.get<AccountReferralInfo>(
        listOf("referrals", "account", requirePathSegment(owner, "owner")),
      )
    } catch (error: DecibelApiError) {
      if (error.statusCode == 404) null else throw error
    }

  private fun requirePathSegment(value: String, name: String): String {
    val trimmed = value.trim()
    require(trimmed.isNotEmpty() && trimmed != "." && trimmed != "..") {
      "Invalid $name path segment"
    }
    return trimmed
  }

  override suspend fun globalPoints(): GlobalPointsStats = api.get("points/global")

  override suspend fun dailyAmps(owner: String): OwnerAmpsDaily =
    api.get("points/amps/daily") { parameter("owner", owner) }

  override suspend fun campaigns(account: String): UserCampaigns =
    api.get("campaigns/account") {
      parameter("account", account)
      parameter("pagination", "true")
    }

  override suspend fun vaults(limit: Int): List<VaultInfo> = run {
    val element =
      api.get<JsonElement>("vaults") {
        parameter("limit", limit.coerceIn(1, 100))
      }
    when (element) {
      is JsonArray -> api.json.decodeFromJsonElement<List<VaultInfo>>(element)
      is JsonObject -> {
        val items = element["items"] ?: element["vaults"] ?: JsonArray(emptyList())
        api.json.decodeFromJsonElement<List<VaultInfo>>(items)
      }
      else -> emptyList()
    }
  }

  override suspend fun accountVaultPerformance(account: String): List<AccountVaultPerformance> =
    run {
      val element =
        api.get<JsonElement>("account_vault_performance") {
          parameter("account", account)
        }
      when (element) {
        is JsonArray -> api.json.decodeFromJsonElement<List<AccountVaultPerformance>>(element)
        is JsonObject -> {
          val items = element["items"] ?: element["performances"] ?: JsonArray(emptyList())
          api.json.decodeFromJsonElement<List<AccountVaultPerformance>>(items)
        }
        else -> emptyList()
      }
    }
}
