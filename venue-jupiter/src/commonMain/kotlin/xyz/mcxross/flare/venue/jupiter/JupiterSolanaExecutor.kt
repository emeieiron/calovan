package xyz.mcxross.flare.venue.jupiter

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.CancellationException
import xyz.mcxross.flare.jupiter.JupiterClient
import xyz.mcxross.flare.jupiter.solana.Base58
import xyz.mcxross.flare.jupiter.solana.ConfirmationOutcome
import xyz.mcxross.flare.jupiter.solana.SolanaAddress
import xyz.mcxross.flare.jupiter.solana.SolanaInspectionException
import xyz.mcxross.flare.jupiter.solana.SolanaRpcException
import xyz.mcxross.flare.jupiter.solana.SolanaTransactionCodec
import xyz.mcxross.flare.jupiter.solana.SolanaTransactionInspector
import xyz.mcxross.flare.jupiter.solana.TxInspectionPolicy
import xyz.mcxross.flare.security.VaultPrompt

internal data class ExecutedSolanaTx(
  val signature: String,
  val confirmed: Boolean,
  val confirmationNote: String? = null,
)

/**
 * Fail-closed transaction pipeline shared across Jupiter Perps, Spot/Trigger, Prediction Markets,
 * and local SOL/SPL transfers:
 *
 * `inspect(policy) -> simulateTransaction -> verifyPreExecutionSimulation -> sign -> single-shot
 * send -> awaitConfirmation`
 */
internal class JupiterSolanaExecutor(
  private val client: JupiterClient,
  private val wallets: JupiterWalletRepository,
) {
  suspend fun inspectSimulateSignAndSend(
    txBase64: String,
    expectedSigner: SolanaAddress,
    allowedProgramIds: Set<String>,
    prompt: VaultPrompt,
    allowAlternativeFeePayer: Boolean = false,
    allowUnknownJupiterPrograms: Boolean = false,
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
        allowUnknownJupiterPrograms = allowUnknownJupiterPrograms,
        maxSystemTransferLamports = maxSystemTransferLamports,
      )
    SolanaTransactionInspector.inspect(decoded, policy)

    val preLamports =
      if (maxSolLamportsDrop != null) {
        client.rpc.getBalance(expectedSigner)
      } else {
        null
      }

    val simulation =
      client.rpc.simulateTransaction(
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

    val signedBase64 =
      wallets.withOwnerSigner(prompt) { signer ->
        val reDecoded = SolanaTransactionCodec.decodeBase64(txBase64)
        SolanaTransactionInspector.inspect(reDecoded, policy)
        val signed = SolanaTransactionCodec.signPreservingCoSigners(reDecoded, signer)
        SolanaTransactionCodec.encodeBase64(signed)
      }

    val signature =
      if (customSubmit != null) customSubmit(signedBase64)
      else client.rpc.sendTransaction(signedBase64)

    if (!awaitConfirm) {
      return ExecutedSolanaTx(signature = signature, confirmed = false)
    }
    return when (val outcome = client.rpc.awaitConfirmation(signature)) {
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

  suspend fun signAndSendLocalTransaction(
    prompt: VaultPrompt,
    buildSignedBase64: suspend (signer: xyz.mcxross.flare.jupiter.solana.SolanaSigner) -> String,
    allowedProgramIds: Set<String>,
    expectedSigner: SolanaAddress,
    maxSystemTransferLamports: Long? = null,
  ): ExecutedSolanaTx {
    val signedBase64 =
      wallets.withOwnerSigner(prompt) { signer ->
        val b64 = buildSignedBase64(signer)
        val tx = SolanaTransactionCodec.decodeBase64(b64)
        SolanaTransactionInspector.inspect(
          tx,
          TxInspectionPolicy(
            expectedSigner = expectedSigner,
            allowedProgramIds = allowedProgramIds,
            maxSystemTransferLamports = maxSystemTransferLamports,
          ),
        )
        b64
      }
    val sim =
      client.rpc.simulateTransaction(signedBase64, sigVerify = true, replaceRecentBlockhash = false)
    SolanaTransactionInspector.verifyPreExecutionSimulation(sim)
    val signature = client.rpc.sendTransaction(signedBase64)
    return when (val outcome = client.rpc.awaitConfirmation(signature)) {
      is ConfirmationOutcome.Confirmed -> ExecutedSolanaTx(signature = signature, confirmed = true)
      is ConfirmationOutcome.Failed ->
        throw SolanaRpcException(-32003, outcome.reason, retryable = false, outcome.reason)
      is ConfirmationOutcome.TimedOut ->
        ExecutedSolanaTx(
          signature = signature,
          confirmed = false,
          confirmationNote = "Submitted; awaiting Solana finality",
        )
    }
  }

  /**
   * Fail-closed signing for GUM Orderbook action messages (`quote.message` base64 bytes signed
   * directly with Ed25519 and encoded in Base58).
   */
  @OptIn(ExperimentalEncodingApi::class)
  suspend fun signGumMessage(
    messageBase64: String,
    expectedSigner: SolanaAddress,
    signerAddress: String,
    signWith: String,
    prompt: VaultPrompt,
  ): String {
    require(signWith.equals("solana", ignoreCase = true)) {
      "Unsupported GUM signer type '$signWith' (expected solana)"
    }
    require(signerAddress == expectedSigner.base58) {
      "GUM signer mismatch: expected ${expectedSigner.base58} but received $signerAddress"
    }
    val messageBytes = runCatching {
      Base64.decode(messageBase64.trim())
    }
      .getOrElse { throw SolanaInspectionException("Malformed Base64 GUM message") }
    if (messageBytes.isEmpty()) {
      throw SolanaInspectionException("Empty GUM action message")
    }
    return wallets.withOwnerSigner(prompt) { signer -> Base58.encode(signer.sign(messageBytes)) }
  }
}

internal fun Throwable.userFacingSolanaError(): String {
  if (this is CancellationException) throw this
  return when (this) {
    is SolanaInspectionException -> message
    is SolanaRpcException -> userMessage
    else -> message ?: "Solana transaction failed"
  }
}
