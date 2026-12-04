package xyz.mcxross.flare.venue.jupiter

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import xyz.mcxross.flare.jupiter.JupiterClient
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.solana.Base58
import xyz.mcxross.flare.solana.ExecutedSolanaTx
import xyz.mcxross.flare.solana.SolanaAddress
import xyz.mcxross.flare.solana.SolanaInspectionException
import xyz.mcxross.flare.solana.SolanaSigner
import xyz.mcxross.flare.solana.SolanaTransactionExecutor

/**
 * Jupiter venue wrapper around the shared fail-closed [SolanaTransactionExecutor], adding GUM
 * Orderbook off-chain Ed25519 message signing.
 */
internal class JupiterSolanaExecutor(
  client: JupiterClient,
  private val wallets: JupiterWalletRepository,
) {
  private val executor = SolanaTransactionExecutor(client.rpc)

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
  ): ExecutedSolanaTx =
    executor.inspectSimulateSignAndSend(
      txBase64 = txBase64,
      expectedSigner = expectedSigner,
      allowedProgramIds = allowedProgramIds,
      withSigner = { block -> wallets.withOwnerSigner(prompt, block) },
      allowAlternativeFeePayer = allowAlternativeFeePayer,
      allowUnknownPrograms = allowUnknownJupiterPrograms,
      maxSystemTransferLamports = maxSystemTransferLamports,
      maxSolLamportsDrop = maxSolLamportsDrop,
      awaitConfirm = awaitConfirm,
      customSubmit = customSubmit,
    )

  suspend fun signAndSendLocalTransaction(
    prompt: VaultPrompt,
    buildSignedBase64: suspend (signer: SolanaSigner) -> String,
    allowedProgramIds: Set<String>,
    expectedSigner: SolanaAddress,
    maxSystemTransferLamports: Long? = null,
  ): ExecutedSolanaTx =
    executor.signAndSendLocalTransaction(
      withSigner = { block -> wallets.withOwnerSigner(prompt, block) },
      buildSignedBase64 = buildSignedBase64,
      allowedProgramIds = allowedProgramIds,
      expectedSigner = expectedSigner,
      maxSystemTransferLamports = maxSystemTransferLamports,
    )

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
