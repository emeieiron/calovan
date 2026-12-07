package com.calovan.app.hyperliquid

/** Real Hyperliquid responses only the SDK's tests read; the shared ones are in [CapturedResponses]. */
internal object Fixtures : CapturedResponses() {
  /** `meta`: the first 18 perps, positions (asset ids) unchanged. */
  const val META =
    """{"universe":[{"szDecimals":2,"name":"SOL","maxLeverage":10,"marginTableId":10},{"szDecimals":2,"name":"APT","maxLeverage":3,"marginTableId":3},{"szDecimals":2,"name":"ATOM","maxLeverage":10,"marginTableId":55},{"szDecimals":5,"name":"BTC","maxLeverage":40,"marginTableId":54},{"szDecimals":4,"name":"ETH","maxLeverage":25,"marginTableId":53},{"szDecimals":1,"name":"MATIC","maxLeverage":50,"marginTableId":50,"isDelisted":true},{"szDecimals":3,"name":"BNB","maxLeverage":10,"marginTableId":10},{"szDecimals":2,"name":"AVAX","maxLeverage":10,"marginTableId":55},{"szDecimals":0,"name":"GMT","maxLeverage":2,"marginTableId":2},{"szDecimals":1,"name":"DYDX","maxLeverage":20,"marginTableId":20},{"szDecimals":1,"name":"APE","maxLeverage":5,"marginTableId":5},{"szDecimals":1,"name":"OP","maxLeverage":50,"marginTableId":50},{"szDecimals":0,"name":"kPEPE","maxLeverage":10,"marginTableId":10},{"szDecimals":1,"name":"ARB","maxLeverage":10,"marginTableId":55},{"szDecimals":0,"name":"RLB","maxLeverage":50,"marginTableId":50,"isDelisted":true},{"szDecimals":1,"name":"WLD","maxLeverage":10,"marginTableId":10},{"szDecimals":0,"name":"HPOS","maxLeverage":50,"marginTableId":50,"isDelisted":true},{"szDecimals":2,"name":"UNIBOT","maxLeverage":2,"marginTableId":2,"onlyIsolated":true,"isDelisted":true,"marginMode":"strictIsolated"}],"marginTables":[[50,{"description":"","marginTiers":[{"lowerBound":"0.0","maxLeverage":50}]}],[51,{"description":"test 50x","marginTiers":[{"lowerBound":"0.0","maxLeverage":50},{"lowerBound":"10000.0","maxLeverage":20},{"lowerBound":"100000.0","maxLeverage":5}]}]],"collateralToken":0}"""

  /** `spotMeta`: six pairs (incl. `@5` at position 4 and HYPE/USDC `@1035`). */
  const val SPOT_META =
    """{"universe":[{"tokens":[1,0],"name":"PURR/USDC","index":0,"isCanonical":true},{"tokens":[2,0],"name":"@1","index":1,"isCanonical":false},{"tokens":[3,0],"name":"@2","index":2,"isCanonical":false},{"tokens":[4,0],"name":"@3","index":3,"isCanonical":false},{"tokens":[6,0],"name":"@5","index":5,"isCanonical":false},{"tokens":[1105,0],"name":"@1035","index":1035,"isCanonical":false}],"tokens":[{"name":"USDC","szDecimals":8,"weiDecimals":8,"index":0,"tokenId":"0xeb62eee3685fc4c43992febcd9e75443","isCanonical":true,"evmContract":{"address":"0x1000000000000000000000000000000000000003","evm_extra_wei_decimals":-2},"fullName":null,"deployerTradingFeeShare":"0.0"},{"name":"PURR","szDecimals":0,"weiDecimals":5,"index":1,"tokenId":"0xc4bf3f870c0e9465323c0b6ed28096c2","isCanonical":true,"evmContract":{"address":"0x1000000000000000000000000000000000000004","evm_extra_wei_decimals":13},"fullName":"Hypurr","deployerTradingFeeShare":"0.0"},{"name":"TEST","szDecimals":1,"weiDecimals":8,"index":2,"tokenId":"0x98b101daf4ff26697646131261c100bf","isCanonical":false,"evmContract":null,"fullName":null,"deployerTradingFeeShare":"0.0"},{"name":"JPL ","szDecimals":3,"weiDecimals":5,"index":3,"tokenId":"0x68046c075c2c34873fd465c76804ef90","isCanonical":false,"evmContract":null,"fullName":null,"deployerTradingFeeShare":"0.0"},{"name":"BREAD","szDecimals":1,"weiDecimals":1,"index":4,"tokenId":"0x88dd6a0b7c51fb87d26f5a77084122dc","isCanonical":false,"evmContract":null,"fullName":null,"deployerTradingFeeShare":"0.0"},{"name":"KOGU","szDecimals":1,"weiDecimals":1,"index":6,"tokenId":"0x656a0c76e43d33f0f0896e8e64655806","isCanonical":false,"evmContract":null,"fullName":null,"deployerTradingFeeShare":"0.0"},{"name":"HYPE","szDecimals":2,"weiDecimals":8,"index":1105,"tokenId":"0x7317beb7cceed72ef0b346074cc8e7ab","isCanonical":false,"evmContract":{"address":"0x1000000000000000000000000000000000000005","evm_extra_wei_decimals":10},"fullName":"Hyperliquid","deployerTradingFeeShare":"0.0"}]}"""

  /** `allMids`, with `#…` and `@…` keys. */
  const val ALL_MIDS =
    """{"#102170":"0.5","#102171":"0.5","@1":"1.0936","@1035":"39.141","BTC":"83108.5","ETH":"2529.0","PURR/USDC":"4.60235","SOL":"111.23"}"""

  /** `frontendOpenOrders` of UNIFIED_USER. */
  const val FRONTEND_OPEN_ORDERS_EMPTY = """[]"""

  /** `orderStatus` by oid: a canceled order. */
  const val ORDER_STATUS =
    """{"status":"order","order":{"order":{"coin":"ETH","side":"B","limitPx":"2529.2","sz":"5.0","oid":62467226234,"timestamp":1791768486999,"triggerCondition":"N/A","isTrigger":false,"triggerPx":"0.0","children":[],"isPositionTpsl":false,"reduceOnly":false,"orderType":"Limit","origSz":"5.0","tif":"Alo","cloid":null},"status":"canceled","statusTimestamp":1791768491623}}"""

  /** `orderStatus` for an unknown oid or cloid. */
  /** `activeAssetData` of the HLP vault on ETH. */
  const val ACTIVE_ASSET_DATA =
    """{"user":"0xdfc24b077bc1425ad1dea75bcb6f8158e10df303","coin":"ETH","leverage":{"type":"cross","value":20},"maxTradeSzs":["7.8146","7.8146"],"availableToTrade":["13692157.5423300005","13692157.5423300005"],"markPx":"2559.3"}"""

  const val ORDER_STATUS_UNKNOWN = """{"status":"unknownOid"}"""

  /** `userRole` of USER. */
  const val USER_ROLE = """{"role":"user"}"""

  /** `userRole` of an address that never received funds. */
  const val USER_ROLE_MISSING = """{"role":"missing"}"""

  /** `maxBuilderFee` with no approval. */
  const val MAX_BUILDER_FEE = """0"""

  /** `userVaultEquities` of USER. */
  const val USER_VAULT_EQUITIES_EMPTY = """[]"""

  /** `twapHistory` of USER. */
  const val TWAP_HISTORY = """[]"""

  /** `subAccounts` of an account without any: `null`. */
  const val SUB_ACCOUNTS = """null"""

  /** `referral` of USER. */
  const val REFERRAL =
    """{"referredBy":null,"cumVlm":"125674407.5799999982","unclaimedRewards":"0.015443","claimedRewards":"0.0","builderRewards":"0.015443","referrerState":{"stage":"needToCreateCode"},"rewardHistory":[],"tokenToState":[[0,{"cumVlm":"125674407.5799999982","unclaimedRewards":"0.015443","claimedRewards":"0.0","builderRewards":"0.015443"}]]}"""

  /** The acknowledgement of an `l2Book` subscription. */
  const val WS_SUBSCRIPTION_RESPONSE =
    """{"channel":"subscriptionResponse","data":{"method":"subscribe","subscription":{"type":"l2Book","coin":"BTC","nSigFigs":null,"mantissa":null,"fast":false}}}"""

  /** `allMids`. */
  const val WS_ALL_MIDS =
    """{"channel":"allMids","data":{"mids":{"#102170":"0.5","#102171":"0.5","@1":"1.0936","@1035":"39.141","BTC":"83108.5","ETH":"2527.95","PURR/USDC":"4.60235","SOL":"111.165"}}}"""

  /** `l2Book`. */
  const val WS_L2_BOOK =
    """{"channel":"l2Book","data":{"coin":"BTC","time":1791768591766,"levels":[[{"px":"83108.0","sz":"0.00003","n":1},{"px":"83107.0","sz":"0.00025","n":1},{"px":"83096.0","sz":"0.00018","n":1}],[{"px":"83109.0","sz":"0.3","n":1},{"px":"83121.0","sz":"0.00018","n":1},{"px":"83123.0","sz":"0.00014","n":1}]]}}"""

  /** `trades`. */
  const val WS_TRADES =
    """{"channel":"trades","data":[{"coin":"BTC","side":"B","px":"83101.0","sz":"0.0002","time":1791767954490,"hash":"0x7a54226a00db7a847bcd042b799b620103003a4f9bde99561e1ccdbcbfdf546f","tid":901060856429885,"users":["0x1000000000000000000000000000000000000002","0x1000000000000000000000000000000000000001"]},{"coin":"BTC","side":"B","px":"83096.0","sz":"0.00025","time":1791767978798,"hash":"0x616dfcde74a0d80062e7042b799ce301030014c40fa3f6d20536a83133a4b1eb","tid":828032942506360,"users":["0x1000000000000000000000000000000000000014","0x1000000000000000000000000000000000000015"]}]}"""

  /** `candle`. */
  const val WS_CANDLE =
    """{"channel":"candle","data":{"t":1791768600000,"T":1791768659999,"s":"BTC","i":"1m","o":"83108.0","c":"83079.0","h":"83108.0","l":"83079.0","v":"0.00163","n":5}}"""

  /** `activeAssetCtx` for BTC. */
  const val WS_ACTIVE_ASSET_CTX =
    """{"channel":"activeAssetCtx","data":{"coin":"BTC","ctx":{"funding":"-0.0010614898","openInterest":"48.75536","prevDayPx":"82498.0","dayNtlVlm":"1030016.8018599993","premium":"-0.0078243863","oraclePx":"83802.1","markPx":"83109.0","midPx":"83108.5","impactPxs":["82947.6","83146.4"],"dayBaseVlm":"12.47997"}}}"""

  /** `activeSpotAssetCtx` for PURR/USDC. */
  const val WS_ACTIVE_SPOT_ASSET_CTX =
    """{"channel":"activeSpotAssetCtx","data":{"coin":"PURR/USDC","ctx":{"prevDayPx":"4.5795","dayNtlVlm":"2547.8644","markPx":"4.6252","midPx":"4.60235","circulatingSupply":"198729033.7196399868","coin":"PURR/USDC","totalSupply":"198731931.760589987","dayBaseVlm":"553.0"}}}"""

  /** `activeAssetData` for USER on BTC. */
  const val WS_ACTIVE_ASSET_DATA =
    """{"channel":"activeAssetData","data":{"user":"0x1000000000000000000000000000000000000001","coin":"BTC","leverage":{"type":"cross","value":5},"maxTradeSzs":["4.71793","6.6984"],"availableToTrade":["78321.223626","111198.530784"],"markPx":"83003.8"}}"""

  /** `clearinghouseState` for USER. */
  const val WS_CLEARINGHOUSE_STATE =
    """{"channel":"clearinghouseState","data":{"dex":"","user":"0x1000000000000000000000000000000000000001","clearinghouseState":{"marginSummary":{"accountValue":"104966.305173","totalNtlPos":"95716.30063","totalRawUsd":"9250.004543","totalMarginUsed":"19143.260125"},"crossMarginSummary":{"accountValue":"104966.305173","totalNtlPos":"95716.30063","totalRawUsd":"9250.004543","totalMarginUsed":"19143.260125"},"crossMaintenanceMarginUsed":"2610.815031","withdrawable":"78321.245048","assetPositions":[{"type":"oneWay","position":{"coin":"BTC","szi":"0.76429","leverage":{"type":"cross","value":5},"entryPx":"82756.7","positionValue":"63438.974302","unrealizedPnl":"188.844393","returnOnEquity":"0.0149283799","liquidationPx":null,"marginUsed":"12687.79486","maxLeverage":10,"cumFunding":{"allTime":"-15056.939406","sinceOpen":"-2265.322785","sinceChange":"0.0"}}},{"type":"oneWay","position":{"coin":"ETH","szi":"12.7746","leverage":{"type":"cross","value":5},"entryPx":"2524.97","positionValue":"32277.326328","unrealizedPnl":"21.792752","returnOnEquity":"0.0033781416","liquidationPx":null,"marginUsed":"6455.465265","maxLeverage":10,"cumFunding":{"allTime":"-87174.99358","sinceOpen":"-1897.941221","sinceChange":"0.0"}}}],"time":1791768676961}}}"""

  /** `openOrders` for USER. */
  const val WS_OPEN_ORDERS =
    """{"channel":"openOrders","data":{"dex":"","user":"0x1000000000000000000000000000000000000001","orders":[{"coin":"BTC","side":"B","limitPx":"82930.0","sz":"0.3","oid":62467426601,"timestamp":1791768675115,"triggerCondition":"N/A","isTrigger":false,"triggerPx":"0.0","children":[],"isPositionTpsl":false,"reduceOnly":false,"orderType":"Limit","origSz":"0.3","tif":"Alo","cloid":null},{"coin":"ETH","side":"A","limitPx":"2526.4","sz":"5.0","oid":62467426084,"timestamp":1791768674654,"triggerCondition":"N/A","isTrigger":false,"triggerPx":"0.0","children":[],"isPositionTpsl":false,"reduceOnly":false,"orderType":"Limit","origSz":"5.0","tif":"Alo","cloid":null}]}}"""

  /** `spotState` for USER. */
  const val WS_SPOT_STATE =
    """{"channel":"spotState","data":{"user":"0x1000000000000000000000000000000000000001","spotState":{"balances":[{"coin":"USDC","token":0,"total":"0.00825041","hold":"0.0","entryNtl":"0.0"},{"coin":"HYPE","token":1105,"total":"0.02164464","hold":"0.0","entryNtl":"0.20338644"}]}}}"""

  /** `twapStates` for USER. */
  const val WS_TWAP_STATES =
    """{"channel":"twapStates","data":{"dex":"","user":"0x1000000000000000000000000000000000000001","states":[]}}"""

  /** `orderUpdates`. */
  const val WS_ORDER_UPDATES =
    """{"channel":"orderUpdates","data":[{"order":{"coin":"ETH","side":"B","limitPx":"2527.0","sz":"5.0","oid":62467344389,"timestamp":1791768603663,"origSz":"5.0"},"status":"open","statusTimestamp":1791768603663},{"order":{"coin":"ETH","side":"B","limitPx":"2527.5","sz":"5.0","oid":62467321057,"timestamp":1791768579580,"origSz":"5.0"},"status":"canceled","statusTimestamp":1791768603663}]}"""

  /** `userFills`: the snapshot. */
  const val WS_USER_FILLS_SNAPSHOT =
    """{"channel":"userFills","data":{"isSnapshot":true,"user":"0x1000000000000000000000000000000000000001","fills":[{"coin":"ETH","px":"2530.1","sz":"0.2635","side":"A","time":1791768286239,"startPosition":"12.9081","dir":"Close Long","closedPnl":"1.362295","hash":"0x980a9665773f2f599984042b79af8c010700ae4b12324e2b3bd341b836330944","oid":62467021707,"crossed":false,"fee":"-0.02","tid":425345513435807,"feeToken":"USDC","twapId":null},{"coin":"BTC","px":"83109.0","sz":"0.0002","side":"A","time":1791768305353,"startPosition":"0.76853","dir":"Close Long","closedPnl":"0.07046","hash":"0x2b62c6c7db6015b02cdc042b79b0b2010400dead76633482cf2b721a9a63ef9a","oid":62467032131,"crossed":false,"fee":"-0.000498","tid":740567840848032,"feeToken":"USDC","twapId":null}]}}"""

  /** `userFills`: a live fill. */
  const val WS_USER_FILLS =
    """{"channel":"userFills","data":{"user":"0x1000000000000000000000000000000000000001","fills":[{"coin":"ETH","px":"2528.0","sz":"0.0605","side":"A","time":1791768607843,"startPosition":"12.627","dir":"Close Long","closedPnl":"0.184525","hash":"0x8b1ef5e357b4c7318c98042b79c3750102000dc8f2b7e6032ee7a13616b8a11c","oid":62467320706,"crossed":false,"fee":"-0.004588","tid":418362594532975,"feeToken":"USDC","twapId":null}]}}"""

  /** `user` (from `userEvents`): a fill. */
  const val WS_USER_EVENTS =
    """{"channel":"user","data":{"fills":[{"coin":"ETH","px":"2528.0","sz":"0.0605","side":"A","time":1791768607843,"startPosition":"12.627","dir":"Close Long","closedPnl":"0.184525","hash":"0x8b1ef5e357b4c7318c98042b79c3750102000dc8f2b7e6032ee7a13616b8a11c","oid":62467320706,"crossed":false,"fee":"-0.004588","tid":418362594532975,"feeToken":"USDC","twapId":null}]}}"""

  /** `userFundings`: the snapshot. */
  const val WS_USER_FUNDINGS =
    """{"channel":"userFundings","data":{"isSnapshot":true,"user":"0x1000000000000000000000000000000000000001","fundings":[{"time":1791590400017,"coin":"BTC","usdc":"26.785405","szi":"0.46991","fundingRate":"-0.0006898442","nSamples":null},{"time":1791590400017,"coin":"ETH","usdc":"20.464794","szi":"13.4993","fundingRate":"-0.0006093768","nSamples":null}]}}"""

  /** `userNonFundingLedgerUpdates`: the snapshot. */
  const val WS_LEDGER_UPDATES =
    """{"channel":"userNonFundingLedgerUpdates","data":{"isSnapshot":true,"user":"0x1000000000000000000000000000000000000001","nonFundingLedgerUpdates":[{"time":1784319920245,"hash":"0x54a51c1d83f4bf0a561e0424d235a30000e034031ef7dddcf86dc77042f898f4","delta":{"type":"internalTransfer","usdc":"1000.0","user":"0x1000000000000000000000000000000000000007","destination":"0x1000000000000000000000000000000000000001","fee":"1.0"}},{"time":1784361921651,"hash":"0x99ec2abc3983011c9b650424daff7000002742a1d4861fee3db4d60ef886db07","delta":{"type":"send","user":"0x1000000000000000000000000000000000000008","destination":"0x1000000000000000000000000000000000000001","sourceDex":"spot","destinationDex":"spot","token":"USDC","amount":"999.0","usdcValue":"999.0","fee":"0.0","nativeTokenFee":"0.0","nonce":1784361909247,"feeToken":""}}]}}"""

  /** `notification`, a channel the SDK does not decode. */
  const val WS_NOTIFICATION =
    """{"channel":"notification","data":{"notification":"Resting order filled: Sold 0.0002 BTC at ${'$'}82995"}}"""

  /** The answer to an unknown subscription type. */
  const val WS_ERROR =
    """{"channel":"error","data":"Error parsing JSON into valid websocket request: {\"method\": \"subscribe\", \"subscription\": {\"type\": \"bogus\"}}"}"""

  /** The answer to a ping. */
  const val WS_PONG = """{"channel":"pong"}"""
}
