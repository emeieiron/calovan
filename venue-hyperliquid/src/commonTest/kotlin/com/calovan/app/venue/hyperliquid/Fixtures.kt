package com.calovan.app.venue.hyperliquid

import com.calovan.app.hyperliquid.CapturedResponses

/** Real Hyperliquid responses only the venue's tests read; the shared ones are in [CapturedResponses]. */
internal object Fixtures : CapturedResponses() {
  /**
   * `frontendOpenOrders`: a BTC long's exits as Manage position sets them, for the whole position.
   */
  const val FRONTEND_OPEN_ORDERS_POSITION_EXITS =
    """[{"coin":"BTC","side":"A","limitPx":"31500.0","sz":"0.0","oid":62543148090,"timestamp":1791841352197,"triggerCondition":"Price below 35000","isTrigger":true,"triggerPx":"35000.0","children":[],"isPositionTpsl":true,"reduceOnly":true,"orderType":"Stop Market","origSz":"0.0","tif":null,"cloid":null},{"coin":"BTC","side":"A","limitPx":"117000.0","sz":"0.0","oid":62543148089,"timestamp":1791841352197,"triggerCondition":"Price above 130000","isTrigger":true,"triggerPx":"130000.0","children":[],"isPositionTpsl":true,"reduceOnly":true,"orderType":"Take Profit Market","origSz":"0.0","tif":null,"cloid":"0x202dfe39969ef3ec8e174b5ad04f57c3"}]"""

  /**
   * `frontendOpenOrders`: the same long's exits attached to the order that opened it, once filled.
   */
  const val FRONTEND_OPEN_ORDERS_ATTACHED_EXITS =
    """[{"coin":"BTC","side":"A","limitPx":"36000.0","sz":"0.00016","oid":62543047976,"timestamp":1791841256430,"triggerCondition":"Price below 40000","isTrigger":true,"triggerPx":"40000.0","children":[],"isPositionTpsl":false,"reduceOnly":true,"orderType":"Stop Market","origSz":"0.00016","tif":null,"cloid":null},{"coin":"BTC","side":"A","limitPx":"108000.0","sz":"0.00016","oid":62543047975,"timestamp":1791841256430,"triggerCondition":"Price above 120000","isTrigger":true,"triggerPx":"120000.0","children":[],"isPositionTpsl":false,"reduceOnly":true,"orderType":"Take Profit Market","origSz":"0.00016","tif":null,"cloid":null}]"""

  /** `orderStatus` by cloid: a canceled order. */
  const val ORDER_STATUS =
    """{"status":"order","order":{"order":{"coin":"ETH","side":"B","limitPx":"2529.2","sz":"5.0","oid":62467226234,"timestamp":1791768486999,"triggerCondition":"N/A","isTrigger":false,"triggerPx":"0.0","children":[],"isPositionTpsl":false,"reduceOnly":false,"orderType":"Limit","origSz":"5.0","tif":"Alo","cloid":"0x0123456789abcdef0123456789abcdef"},"status":"canceled","statusTimestamp":1791768491623}}"""

  /** `subAccounts` of USER: two of a mainnet master's, addresses replaced. */
  const val SUB_ACCOUNTS =
    """[{"name":"Grid","subAccountUser":"0x100000000000000000000000000000000000000d","master":"0x1000000000000000000000000000000000000001","clearinghouseState":{"marginSummary":{"accountValue":"0.0","totalNtlPos":"0.0","totalRawUsd":"0.0","totalMarginUsed":"0.0"},"crossMarginSummary":{"accountValue":"0.0","totalNtlPos":"0.0","totalRawUsd":"0.0","totalMarginUsed":"0.0"},"crossMaintenanceMarginUsed":"0.0","withdrawable":"0.0","assetPositions":[],"time":1791803045998},"spotState":{"balances":[{"coin":"USDC","token":0,"total":"0.007334","hold":"0.0","entryNtl":"0.0"}]}},{"name":"Hedge","subAccountUser":"0x100000000000000000000000000000000000000e","master":"0x1000000000000000000000000000000000000001","clearinghouseState":{"marginSummary":{"accountValue":"13342.724297","totalNtlPos":"0.0","totalRawUsd":"13342.724297","totalMarginUsed":"0.0"},"crossMarginSummary":{"accountValue":"13342.724297","totalNtlPos":"0.0","totalRawUsd":"13342.724297","totalMarginUsed":"0.0"},"crossMaintenanceMarginUsed":"0.0","withdrawable":"13342.724297","assetPositions":[],"time":1791803045998},"spotState":{"balances":[{"coin":"USDC","token":0,"total":"0.008994","hold":"0.0","entryNtl":"0.0"}]}}]"""

  /**
   * `referral` of USER, from SDK fixture's account with a code of its own and a referrer added in
   * the shapes Hyperliquid's app reads (`referredBy.code`, `referrerState.data.code`).
   */
  const val REFERRAL =
    """{"referredBy":{"referrer":"0x1000000000000000000000000000000000000007","code":"FRIEND"},"cumVlm":"125674407.5799999982","unclaimedRewards":"0.015443","claimedRewards":"1.5","builderRewards":"0.015443","referrerState":{"stage":"ready","data":{"code":"FLARE","nReferrals":0,"referralStates":[]}},"rewardHistory":[],"tokenToState":[]}"""
}
