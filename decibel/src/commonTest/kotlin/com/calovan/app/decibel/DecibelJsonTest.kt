package com.calovan.app.decibel

import com.calovan.app.decibel.model.Delegation
import com.calovan.app.decibel.model.FundingPayment
import com.calovan.app.decibel.model.Page
import com.calovan.app.decibel.model.Position
import com.calovan.app.decibel.model.Subaccount
import com.calovan.app.decibel.model.TwapOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.decodeFromString

class DecibelJsonTest {
  @Test
  fun preservesPositionSizeDecimalText() {
    val position =
      DecibelClient.DefaultJson.decodeFromString<Position>(
        """{"market":"0x1","user":"0x2","size":-0.000000001,"user_leverage":10,"entry_price":100.0,"is_isolated":false,"is_deleted":false,"unrealized_funding":0.0,"estimated_liquidation_price":50.0,"transaction_version":1,"has_fixed_sized_tpsls":false}""",
      )

    assertEquals("-0.000000001", position.size)
  }

  @Test
  fun decodesDocumentedFundingHistoryPage() {
    val page =
      DecibelClient.DefaultJson.decodeFromString<Page<FundingPayment>>(
        """{"items":[{"market":"0x1","action":"Close Long","size":1.0,"realized_funding_amount":-15.5,"is_rebate":false,"fee_amount":0.01,"transaction_unix_ms":1735758000000}],"total_count":7}""",
      )

    assertEquals(7, page.totalCount)
    assertEquals(-15.5, page.items.single().realizedFundingAmount)
  }

  @Test
  fun decodesCurrentSubaccountShapeWithoutLosingAddress() {
    val subaccount =
      DecibelClient.DefaultJson.decodeFromString<Subaccount>(
        """{"subaccount_address":"0x11","primary_account_address":"0x22","custom_label":null,"is_primary":true,"is_active":true}""",
      )

    assertEquals("0x11", subaccount.address)
    assertEquals("0x22", subaccount.owner)
    assertEquals("", subaccount.name)
    assertEquals(true, subaccount.isPrimary)
  }

  @Test
  fun decodesCurrentDelegationPermissionAndExpiry() {
    val delegation =
      DecibelClient.DefaultJson.decodeFromString<Delegation>(
        """{"delegated_account":"0x33","expiration_time_s":1736326800,"permission_type":"TradePerpsAllMarkets","permission_market":null}""",
      )

    assertEquals("0x33", delegation.delegate)
    assertEquals(1_736_326_800L, delegation.expirationTimeSeconds)
    assertEquals(true, delegation.canTradeAllPerpMarkets)
  }

  @Test
  fun decodesTwapShapeWithSideScheduleAndProgress() {
    val twaps =
      DecibelClient.DefaultJson.decodeFromString<Page<TwapOrder>>(
        """{"items":[{"market":"0x5d","is_buy":false,"order_id":"340282366920938463463374607431768211455",""" +
          """"is_reduce_only":true,"start_unix_ms":1760335200000,"frequency_s":60,"duration_s":600,""" +
          """"orig_size":0.02,"remaining_size":0.014,"status":"Activated","client_order_id":"",""" +
          """"transaction_unix_ms":1760335200123,"transaction_version":6912345678}]}""",
      )

    val twap = twaps.items.single()
    assertEquals("340282366920938463463374607431768211455", twap.twapId)
    assertEquals(false, twap.isBuy)
    assertEquals(true, twap.isReduceOnly)
    assertEquals(60L, twap.frequencySeconds)
    assertEquals(600L, twap.durationSeconds)
    assertEquals(0.02, twap.originalSize)
    assertEquals(0.006, twap.executedSize, 1e-12)
    assertEquals("Activated", twap.status)
  }
}
