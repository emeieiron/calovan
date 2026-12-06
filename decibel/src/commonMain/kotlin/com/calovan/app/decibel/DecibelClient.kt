package com.calovan.app.decibel

import com.calovan.app.decibel.api.AccountDataService
import com.calovan.app.decibel.api.DecibelApi
import com.calovan.app.decibel.api.DecibelStreamService
import com.calovan.app.decibel.api.DecibelTradingService
import com.calovan.app.decibel.api.DefaultAccountDataService
import com.calovan.app.decibel.api.DefaultDecibelStreamService
import com.calovan.app.decibel.api.DefaultDecibelTradingService
import com.calovan.app.decibel.api.DefaultMarketDataService
import com.calovan.app.decibel.api.DefaultSubaccountService
import com.calovan.app.decibel.api.DefaultVaultCollateralService
import com.calovan.app.decibel.api.MarketDataService
import com.calovan.app.decibel.api.SubaccountService
import com.calovan.app.decibel.api.VaultCollateralService
import io.ktor.client.HttpClient
import kotlinx.serialization.json.Json
import xyz.mcxross.kaptos.Aptos

class DecibelClient(
  httpClient: HttpClient,
  aptosClient: Aptos,
  val config: DecibelConfig = DecibelConfig(),
  json: Json = DefaultJson,
  wsHttpClient: HttpClient = httpClient,
) {
  private val api = DecibelApi(httpClient, config, json)

  val markets: MarketDataService = DefaultMarketDataService(api)
  val accounts: AccountDataService = DefaultAccountDataService(api)
  val stream: DecibelStreamService = DefaultDecibelStreamService(wsHttpClient, config, json)
  val trading: DecibelTradingService = DefaultDecibelTradingService(aptosClient, config.deployment)
  val subaccounts: SubaccountService = DefaultSubaccountService(aptosClient, config.deployment)
  val vaultCollateral: VaultCollateralService =
    DefaultVaultCollateralService(aptosClient, config.deployment)

  fun close() = stream.close()

  companion object {
    val DefaultJson = Json {
      ignoreUnknownKeys = true
      explicitNulls = false
      isLenient = false
    }
  }
}
