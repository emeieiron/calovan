package xyz.mcxross.flare.solana

import kotlinx.coroutines.CancellationException

data class ExecutedSolanaTx(
  val signature: String,
  val confirmed: Boolean,
  val confirmationNote: String? = null,
)

/**
 * Fail-closed Solana transaction execution pipeline shared across Solana venues:
 *
 * `inspect(policy) -> simulateTransaction -> verifyPreExecutionSimulation -> sign -> single-shot
 * send -> awaitConfirmation`
 */
class SolanaTransactionExecutor(
  private val rpc: SolanaRpcClient,
) {
  suspend fun inspectSimulateSignAndSend(
    txBase64: String,
    expectedSigner: SolanaAddress,
    allowedProgramIds: Set<String>,
    withSigner: suspend (suspend (SolanaSigner) -> String) -> String,
    allowAlternativeFeePayer: Boolean = false,
    allowUnknownPrograms: Boolean = false,
    maxSystemTransferLamports: Long? = null,
    maxSolLamportsDrop: Long? = null,
    awaitConfirm: Boolean = true,
    customSubmit: (suspend (signedTxBase64: String) -> String)? = null,
  ): ExecutedSolanaTx {
    val decoded = SolanaTransactionCodec.decodeBase64(txBase64)
    val policy =
      TxInspectionPolicy(
        expectedSigner = expectedSigner,
        allowedProgramIds = allowedProgramIds,
        allowAlternativeFeePayer = allowAlternativeFeePayer,
        allowUnknownPrograms = allowUnknownPrograms,
        maxSystemTransferLamports = maxSystemTransferLamports,
      )
    SolanaTransactionInspector.inspect(decoded, policy)

    val preLamports =
      if (maxSolLamportsDrop != null) {
        rpc.getBalance(expectedSigner)
      } else {
        null
      }

    val simulation =
      rpc.simulateTransaction(
        txBase64 = txBase64,
        sigVerify = false,
        replaceRecentBlockhash = true,
        accountsToInspect = if (preLamports != null) listOf(expectedSigner.base58) else emptyList(),
      )
    SolanaTransactionInspector.verifyPreExecutionSimulation(
      simulation = simulation,
      maxSolLamportsDrop = maxSolLamportsDrop,
      preLamports = preLamports,
      signerAddress = expectedSigner,
    )

    val signedBase64 = withSigner { signer ->
      val reDecoded = SolanaTransactionCodec.decodeBase64(txBase64)
      SolanaTransactionInspector.inspect(reDecoded, policy)
      val signed = SolanaTransactionCodec.signPreservingCoSigners(reDecoded, signer)
      SolanaTransactionCodec.encodeBase64(signed)
    }

    val signature =
      if (customSubmit != null) customSubmit(signedBase64) else rpc.sendTransaction(signedBase64)

    return awaitOutcome(signature, awaitConfirm)
  }

  suspend fun signAndSendLocalTransaction(
    withSigner: suspend (suspend (SolanaSigner) -> String) -> String,
    buildSignedBase64: suspend (signer: SolanaSigner) -> String,
    allowedProgramIds: Set<String>,
    expectedSigner: SolanaAddress,
    allowAlternativeFeePayer: Boolean = false,
    maxSystemTransferLamports: Long? = null,
    awaitConfirm: Boolean = true,
    customSubmit: (suspend (signedTxBase64: String) -> String)? = null,
  ): ExecutedSolanaTx {
    val signedBase64 = withSigner { signer ->
      val b64 = buildSignedBase64(signer)
      val tx = SolanaTransactionCodec.decodeBase64(b64)
      SolanaTransactionInspector.inspect(
        tx,
        TxInspectionPolicy(
          expectedSigner = expectedSigner,
          allowedProgramIds = allowedProgramIds,
          allowAlternativeFeePayer = allowAlternativeFeePayer,
          maxSystemTransferLamports = maxSystemTransferLamports,
        ),
      )
      b64
    }
    val sim =
      rpc.simulateTransaction(signedBase64, sigVerify = true, replaceRecentBlockhash = false)
    SolanaTransactionInspector.verifyPreExecutionSimulation(sim)
    val signature =
      if (customSubmit != null) customSubmit(signedBase64) else rpc.sendTransaction(signedBase64)
    return awaitOutcome(signature, awaitConfirm)
  }

  private suspend fun awaitOutcome(signature: String, awaitConfirm: Boolean): ExecutedSolanaTx {
    if (!awaitConfirm) {
      return ExecutedSolanaTx(signature = signature, confirmed = false)
    }
    return when (val outcome = rpc.awaitConfirmation(signature)) {
      is ConfirmationOutcome.Confirmed -> ExecutedSolanaTx(signature = signature, confirmed = true)
      is ConfirmationOutcome.Failed ->
        throw SolanaRpcException(
          code = -32003,
          message = outcome.reason,
          retryable = false,
          userMessage = outcome.reason,
        )
      is ConfirmationOutcome.TimedOut ->
        ExecutedSolanaTx(
          signature = signature,
          confirmed = false,
          confirmationNote = "Submitted; awaiting Solana finality (${signature.take(8)}…)",
        )
    }
  }
}

fun Throwable.userFacingSolanaError(): String {
  if (this is CancellationException) throw this
  return when (this) {
    is SolanaInspectionException -> message
    is SolanaRpcException -> userMessage
    else -> message ?: "Solana transaction failed"
  }
}
