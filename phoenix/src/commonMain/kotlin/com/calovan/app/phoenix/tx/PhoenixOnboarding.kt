package com.calovan.app.phoenix.tx

import com.calovan.app.phoenix.PhoenixProgramIds
import com.calovan.app.phoenix.api.PhoenixHttpService
import com.calovan.app.phoenix.model.ActivateReferralTxRequest
import com.calovan.app.phoenix.model.ActivateReferralTxResponse
import com.calovan.app.phoenix.model.BuildRegisterIxsRequest
import com.calovan.app.phoenix.model.ExchangeStateSnapshot
import com.calovan.app.phoenix.model.PhoenixTraderHeader
import com.calovan.app.phoenix.model.SendRegisterIxsRequest
import com.calovan.app.phoenix.model.SendRegisterIxsResponse
import com.calovan.app.solana.SolanaAddress
import com.calovan.app.solana.SolanaRpcClient
import com.calovan.app.solana.SolanaSigner
import com.calovan.app.solana.SolanaTransactionCodec
import com.calovan.app.solana.SolanaTransactionInspector
import com.calovan.app.solana.TxInspectionPolicy

enum class PhoenixTraderActivationStatus {
  MISSING,
  REGISTERED,
  ACTIVATED,
}

data class PhoenixTraderOnChainInspection(
  val status: PhoenixTraderActivationStatus,
  val traderPda: SolanaAddress,
  val header: PhoenixTraderHeader? = null,
)

/**
 * High-level Phoenix trader inspection, referral-code activation (`/v1/referral/activate-tx`), and
 * open onboarding (`/v1/exchange/build-register-ixs` + `/v1/exchange/send-register-ixs`) helpers.
 */
object PhoenixOnboarding {
  suspend fun inspectTraderOnChain(
    rpc: SolanaRpcClient,
    traderAuthority: SolanaAddress,
    phoenixProgram: SolanaAddress = SolanaAddress.parse(PhoenixProgramIds.PHOENIX_PROGRAM),
    traderPdaIndex: Int = 0,
    subaccountIndex: Int = 0,
  ): PhoenixTraderOnChainInspection {
    val traderPda =
      PhoenixPdas.traderSubaccount(
        authority = traderAuthority,
        traderPdaIndex = traderPdaIndex,
        subaccountIndex = subaccountIndex,
        phoenixProgram = phoenixProgram,
      )
    val info = rpc.getAccountInfo(traderPda)
    if (info == null || info.dataBase64.isBlank()) {
      return PhoenixTraderOnChainInspection(
        status = PhoenixTraderActivationStatus.MISSING,
        traderPda = traderPda,
      )
    }
    val header = PhoenixTraderAccountCodec.decodeHeaderBase64(info.dataBase64)
    return PhoenixTraderOnChainInspection(
      status =
        if (header.canDeposit) PhoenixTraderActivationStatus.ACTIVATED
        else PhoenixTraderActivationStatus.REGISTERED,
      traderPda = traderPda,
      header = header,
    )
  }

  /**
   * Activates a trader account via a referral code using `POST /v1/referral/activate-tx`:
   * 1. Inspects on-chain Trader PDA (`missing` -> prepend `RegisterTrader`).
   * 2. Fetches Phoenix's referral activation onboarder + permission account.
   * 3. Builds a v0 transaction partially signed by [signer], leaving the Phoenix onboarder slot
   *    unsigned for the API to co-sign and broadcast.
   */
  suspend fun activateWithReferralCode(
    api: PhoenixHttpService,
    rpc: SolanaRpcClient,
    signer: SolanaSigner,
    referralCode: String,
    exchange: ExchangeStateSnapshot,
    traderPdaIndex: Int = 0,
    subaccountIndex: Int = 0,
    maxPositions: Int = 128,
  ): ActivateReferralTxResponse {
    val cleanCode = referralCode.trim()
    require(cleanCode.isNotEmpty()) { "Referral code is required" }
    val resolvedExchange = PhoenixResolvedExchangeAccounts.fromSnapshot(exchange)
    val traderAuthority = signer.address
    val inspection =
      inspectTraderOnChain(
        rpc = rpc,
        traderAuthority = traderAuthority,
        phoenixProgram = resolvedExchange.phoenixProgram,
        traderPdaIndex = traderPdaIndex,
        subaccountIndex = subaccountIndex,
      )
    if (inspection.status == PhoenixTraderActivationStatus.ACTIVATED) {
      return ActivateReferralTxResponse(
        signature = null,
        traderPda = inspection.traderPda.base58,
        referralCode = cleanCode,
        status = "already_activated",
      )
    }

    val permission = api.getReferralActivationPermission()
    val blockhash = rpc.getLatestBlockhash(commitment = "finalized")
    val instructions = buildList {
      if (inspection.status == PhoenixTraderActivationStatus.MISSING) {
        add(
          PhoenixInstructions.buildRegisterTraderIx(
            exchange = resolvedExchange,
            payer = traderAuthority,
            traderAuthority = traderAuthority,
            traderAccount = inspection.traderPda,
            maxPositions = maxPositions,
            traderPdaIndex = traderPdaIndex,
            subaccountIndex = subaccountIndex,
          ),
        )
      }
      add(
        PhoenixInstructions.buildOnboardTraderDelegatedIx(
          exchange = resolvedExchange,
          onboarderAuthority = SolanaAddress.parse(permission.traderOnboarder),
          permissionAccount = SolanaAddress.parse(permission.permissionAccount),
          traderAccount = inspection.traderPda,
        ),
      )
    }

    val partiallySigned =
      SolanaTransactionCodec.buildAndSignInstructions(
        signer = signer,
        instructions = instructions,
        recentBlockhash = blockhash.blockhash,
        feePayer = traderAuthority,
        asVersionedV0 = true,
      )
    SolanaTransactionInspector.inspect(
      partiallySigned,
      TxInspectionPolicy(
        expectedSigner = traderAuthority,
        allowedProgramIds =
          PhoenixProgramIds.ALLOWED_PROGRAMS + resolvedExchange.phoenixProgram.base58,
      ),
    )

    return api.activateReferralTx(
      ActivateReferralTxRequest(
        referralCode = cleanCode,
        traderAuthority = traderAuthority.base58,
        traderPdaIndex = traderPdaIndex,
        traderSubaccountIndex = subaccountIndex,
        recentBlockhash = blockhash.blockhash,
        transaction = SolanaTransactionCodec.encodeBase64(partiallySigned),
      ),
    )
  }

  /**
   * Registers and onboards a trader without a referral code via `/v1/exchange/build-register-ixs` +
   * `/v1/exchange/send-register-ixs` (when exchange allows permissionless onboarding).
   */
  suspend fun registerAndOnboard(
    api: PhoenixHttpService,
    rpc: SolanaRpcClient,
    signer: SolanaSigner,
    maxPositions: Int = 128,
    allowedExtraProgramIds: Set<String> = emptySet(),
  ): SendRegisterIxsResponse {
    val traderAuthority = signer.address
    val built =
      api.buildRegisterIxs(
        BuildRegisterIxsRequest(
          traderAuthority = traderAuthority.base58,
          txFeePayer = traderAuthority.base58,
          maxPositions = maxPositions,
        ),
      )
    val instructions = built.instructions.map { PhoenixInstructions.fromApiInstruction(it) }
    val blockhash = rpc.getLatestBlockhash(commitment = "finalized")
    val partiallySigned =
      SolanaTransactionCodec.buildAndSignInstructions(
        signer = signer,
        instructions = instructions,
        recentBlockhash = blockhash.blockhash,
        feePayer = traderAuthority,
        asVersionedV0 = true,
      )
    SolanaTransactionInspector.inspect(
      partiallySigned,
      TxInspectionPolicy(
        expectedSigner = traderAuthority,
        allowedProgramIds = PhoenixProgramIds.ALLOWED_PROGRAMS + allowedExtraProgramIds,
      ),
    )
    return api.sendRegisterIxs(
      SendRegisterIxsRequest(
        transaction = SolanaTransactionCodec.encodeBase64(partiallySigned),
        traderAuthority = traderAuthority.base58,
        txFeePayer = traderAuthority.base58,
        maxPositions = built.maxPositions,
        traderPdaIndex = 0,
        traderSubaccountIndex = 0,
      ),
    )
  }
}
