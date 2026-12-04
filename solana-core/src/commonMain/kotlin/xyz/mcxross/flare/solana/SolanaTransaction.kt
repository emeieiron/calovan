package xyz.mcxross.flare.solana

import com.solana.programs.AssociatedTokenProgram
import com.solana.programs.ComputeBudgetProgram
import com.solana.programs.SystemProgram
import com.solana.programs.TokenProgram
import com.solana.publickey.ProgramDerivedAddress
import com.solana.publickey.SolanaPublicKey
import com.solana.transaction.AddressTableLookup
import com.solana.transaction.Message
import com.solana.transaction.Transaction
import com.solana.transaction.TransactionInstruction
import com.solana.transaction.V0Message
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

object SolanaProgramIds {
  const val SYSTEM_PROGRAM: String = "11111111111111111111111111111111"
  const val COMPUTE_BUDGET: String = "ComputeBudget111111111111111111111111111111"
  const val SPL_TOKEN: String = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
  const val TOKEN_2022: String = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"
  const val ASSOCIATED_TOKEN: String = "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
  const val MEMO: String = "MemoSq4gqABAXKb96qnH8TysNcWxMyWCqXgDLGmfcHr"
  const val MEMO_V1: String = "Memo1UhkJRfHyvLMcVucJwxXeuD728EqVDDwQDxFMNo"

  const val SOL_MINT: String = "So11111111111111111111111111111111111111112"
  const val USDC_MINT: String = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"

  val CORE_PROGRAMS: Set<String> =
    setOf(
      SYSTEM_PROGRAM,
      COMPUTE_BUDGET,
      SPL_TOKEN,
      TOKEN_2022,
      ASSOCIATED_TOKEN,
      MEMO,
      MEMO_V1,
    )
}

class SolanaInspectionException(override val message: String) : Exception(message)

/**
 * Policy governing fail-closed transaction validation before Flare signs any server-returned or
 * locally-built Solana transaction.
 */
data class TxInspectionPolicy(
  val expectedSigner: SolanaAddress,
  val allowedProgramIds: Set<String>,
  val allowAlternativeFeePayer: Boolean = false,
  val allowUnknownPrograms: Boolean = false,
  val allowAddressTableLookups: Boolean = true,
  val maxSystemTransferLamports: Long? = null,
)

data class InspectedTransaction(
  val isVersioned: Boolean,
  val feePayer: SolanaAddress,
  val requiredSigners: List<SolanaAddress>,
  val invokedProgramIds: List<SolanaAddress>,
  val writableNonSignerAccounts: List<SolanaAddress>,
  val addressTableLookups: List<AddressTableLookup>,
  val blockhash: String,
)

@OptIn(ExperimentalEncodingApi::class)
object SolanaTransactionCodec {
  fun decodeBase64(txBase64: String): Transaction {
    val raw = runCatching {
      Base64.decode(txBase64.trim())
    }
      .getOrElse { throw SolanaInspectionException("Malformed Base64 Solana transaction") }
    if (raw.isEmpty()) throw SolanaInspectionException("Empty Solana transaction bytes")
    return runCatching { Transaction.from(raw) }
      .getOrElse { err ->
        throw SolanaInspectionException(
          "Failed to deserialize Solana transaction: ${err.message ?: "invalid wire format"}",
        )
      }
  }

  fun encodeBase64(transaction: Transaction): String = Base64.encode(transaction.serialize())

  fun messageBase64(transaction: Transaction): String =
    Base64.encode(transaction.message.serialize())

  /**
   * Signs [transaction] at the signer's exact slot while preserving all existing co-signer
   * signatures (e.g. Jupiter keeper or gasless fee-payer signatures).
   */
  fun signPreservingCoSigners(transaction: Transaction, signer: SolanaSigner): Transaction {
    val message = transaction.message
    val signatureCount = message.signatureCount.toInt()
    if (signatureCount <= 0 || message.accounts.size < signatureCount) {
      throw SolanaInspectionException("Transaction header declares invalid required signer count")
    }
    val requiredSigners = message.accounts.take(signatureCount)
    val signerBytes = signer.publicKeyBytes
    val signerSlot = requiredSigners.indexOfFirst { it.bytes.contentEquals(signerBytes) }
    if (signerSlot < 0) {
      throw SolanaInspectionException(
        "Refusing to sign: wallet ${signer.address.shortLabel()} is not a required signer",
      )
    }

    val serializedMessage = message.serialize()
    val signature = signer.sign(serializedMessage)
    val mergedSignatures =
      MutableList(signatureCount) { index ->
        transaction.signatures.getOrNull(index)?.takeIf { it.size == 64 }?.copyOf() ?: ByteArray(64)
      }
    mergedSignatures[signerSlot] = signature
    return Transaction(mergedSignatures, message)
  }

  /** Builds and signs a native SOL transfer transaction using Solana Mobile's `web3-solana`. */
  fun buildAndSignSolTransfer(
    signer: SolanaSigner,
    destination: SolanaAddress,
    lamports: Long,
    recentBlockhash: String,
    priorityMicroLamports: Long? = null,
    computeUnitLimit: Int? = null,
  ): Transaction {
    require(lamports > 0L) { "Transfer amount in lamports must be > 0" }
    val fromKey = SolanaPublicKey(signer.publicKeyBytes)
    val toKey = SolanaPublicKey(destination.toByteArray())
    val builder = Message.Builder()
    if (computeUnitLimit != null && computeUnitLimit > 0) {
      builder.addInstruction(ComputeBudgetProgram.setComputeUnitLimit(computeUnitLimit.toUInt()))
    }
    if (priorityMicroLamports != null && priorityMicroLamports > 0L) {
      builder.addInstruction(
        ComputeBudgetProgram.setComputeUnitPrice(priorityMicroLamports.toULong()),
      )
    }
    builder.addInstruction(SystemProgram.transfer(fromKey, toKey, lamports))
    builder.setRecentBlockhash(recentBlockhash)
    val message = builder.build()
    val unsigned = Transaction(message)
    return signPreservingCoSigners(unsigned, signer)
  }

  /** Builds and signs an SPL Token transfer transaction (creating destination ATA idempotently). */
  suspend fun buildAndSignSplTransfer(
    signer: SolanaSigner,
    destinationOwner: SolanaAddress,
    mint: SolanaAddress,
    amountRaw: Long,
    decimals: Int,
    recentBlockhash: String,
    tokenProgramId: SolanaAddress = SolanaAddress.parse(SolanaProgramIds.SPL_TOKEN),
  ): Transaction {
    require(amountRaw > 0L) { "SPL token transfer amount must be > 0" }
    val ownerKey = SolanaPublicKey(signer.publicKeyBytes)
    val destOwnerKey = SolanaPublicKey(destinationOwner.toByteArray())
    val mintKey = SolanaPublicKey(mint.toByteArray())
    val tokenProgramKey = SolanaPublicKey(tokenProgramId.toByteArray())
    val ataProgramKey =
      SolanaPublicKey(SolanaAddress.parse(SolanaProgramIds.ASSOCIATED_TOKEN).toByteArray())

    val sourceAta = findAssociatedTokenAddress(ownerKey, mintKey, tokenProgramKey, ataProgramKey)
    val destAta = findAssociatedTokenAddress(destOwnerKey, mintKey, tokenProgramKey, ataProgramKey)

    val builder =
      Message.Builder()
        .addInstruction(
          AssociatedTokenProgram.createIdempotent(
            ownerKey,
            destAta,
            destOwnerKey,
            mintKey,
            SystemProgram.PROGRAM_ID,
            tokenProgramKey,
          ),
        )
        .addInstruction(
          TokenProgram.transferChecked(
            from = sourceAta,
            to = destAta,
            amount = amountRaw,
            decimals = decimals.toByte(),
            owner = ownerKey,
            mint = mintKey,
          ),
        )
        .setRecentBlockhash(recentBlockhash)
    val unsigned = Transaction(builder.build())
    return signPreservingCoSigners(unsigned, signer)
  }

  /** Builds and signs a legacy or v0 Solana transaction from arbitrary [instructions]. */
  fun buildAndSignInstructions(
    signer: SolanaSigner,
    instructions: List<TransactionInstruction>,
    recentBlockhash: String,
    feePayer: SolanaAddress = signer.address,
    priorityMicroLamports: Long? = null,
    computeUnitLimit: Int? = null,
    asVersionedV0: Boolean = false,
  ): Transaction {
    require(instructions.isNotEmpty()) { "Transaction must include at least one instruction" }
    val builder = Message.Builder().addFeePayer(SolanaPublicKey(feePayer.toByteArray()))
    if (computeUnitLimit != null && computeUnitLimit > 0) {
      builder.addInstruction(ComputeBudgetProgram.setComputeUnitLimit(computeUnitLimit.toUInt()))
    }
    if (priorityMicroLamports != null && priorityMicroLamports > 0L) {
      builder.addInstruction(
        ComputeBudgetProgram.setComputeUnitPrice(priorityMicroLamports.toULong()),
      )
    }
    instructions.forEach(builder::addInstruction)
    builder.setRecentBlockhash(recentBlockhash)
    val built = builder.build()
    val message =
      if (asVersionedV0) {
        V0Message(
          signatureCount = built.signatureCount,
          readOnlyAccounts = built.readOnlyAccounts,
          readOnlyNonSigners = built.readOnlyNonSigners,
          blockhash = built.blockhash,
          accounts = built.accounts,
          instructions = built.instructions,
          addressTableLookups = emptyList(),
        )
      } else {
        built
      }
    val unsigned = Transaction(message)
    return signPreservingCoSigners(unsigned, signer)
  }

  /** Derives a canonical Solana Program Derived Address (PDA) for [seeds] under [programId]. */
  suspend fun findProgramAddress(
    seeds: List<ByteArray>,
    programId: SolanaAddress,
  ): SolanaAddress {
    val result =
      ProgramDerivedAddress.find(
        seeds = seeds,
        programId = SolanaPublicKey(programId.toByteArray()),
      )
    return SolanaAddress.fromBytes(result.getOrThrow().bytes)
  }

  /** Derives the canonical Associated Token Account (ATA) for [owner] and [mint]. */
  suspend fun findAssociatedTokenAddress(
    owner: SolanaAddress,
    mint: SolanaAddress,
    tokenProgramId: SolanaAddress = SolanaAddress.parse(SolanaProgramIds.SPL_TOKEN),
  ): SolanaAddress =
    findProgramAddress(
      seeds = listOf(owner.toByteArray(), tokenProgramId.toByteArray(), mint.toByteArray()),
      programId = SolanaAddress.parse(SolanaProgramIds.ASSOCIATED_TOKEN),
    )

  private suspend fun findAssociatedTokenAddress(
    owner: SolanaPublicKey,
    mint: SolanaPublicKey,
    tokenProgram: SolanaPublicKey,
    ataProgram: SolanaPublicKey,
  ): SolanaPublicKey {
    val result =
      ProgramDerivedAddress.find(
        seeds = listOf(owner.bytes, tokenProgram.bytes, mint.bytes),
        programId = ataProgram,
      )
    return result.getOrThrow()
  }
}

/** Fail-closed inspector validating every Solana transaction before signing or RPC simulation. */
object SolanaTransactionInspector {
  private val SYSTEM_PROGRAM_ADDRESS = SolanaAddress.parse(SolanaProgramIds.SYSTEM_PROGRAM)

  fun inspect(transaction: Transaction, policy: TxInspectionPolicy): InspectedTransaction {
    val message = transaction.message
    val signatureCount = message.signatureCount.toInt()
    val readOnlySignedCount = message.readOnlyAccounts.toInt()
    val readOnlyUnsignedCount = message.readOnlyNonSigners.toInt()
    val accounts = message.accounts

    if (signatureCount <= 0 || accounts.size < signatureCount) {
      throw SolanaInspectionException("Transaction has invalid header signature count")
    }
    if (signatureCount > accounts.size) {
      throw SolanaInspectionException("Signature count exceeds static account keys")
    }
    if (transaction.signatures.isNotEmpty() && transaction.signatures.size != signatureCount) {
      throw SolanaInspectionException("Transaction signature slots do not match message header")
    }
    if (readOnlySignedCount > signatureCount) {
      throw SolanaInspectionException("Invalid read-only signed account count")
    }

    val requiredSigners = accounts.take(signatureCount).map { SolanaAddress.fromBytes(it.bytes) }
    val feePayer = requiredSigners.first()

    if (policy.expectedSigner !in requiredSigners) {
      throw SolanaInspectionException(
        "Transaction does not include wallet ${policy.expectedSigner.shortLabel()} as a signer",
      )
    }
    if (!policy.allowAlternativeFeePayer && feePayer != policy.expectedSigner) {
      throw SolanaInspectionException(
        "Unexpected transaction fee payer ${feePayer.shortLabel()} (expected wallet)",
      )
    }

    val lookups =
      if (message is V0Message) {
        if (!policy.allowAddressTableLookups && message.addressTableLookups.isNotEmpty()) {
          throw SolanaInspectionException("Address lookup tables are not permitted by policy")
        }
        message.addressTableLookups
      } else {
        emptyList()
      }

    val writableUnsignedEnd = (accounts.size - readOnlyUnsignedCount).coerceAtLeast(signatureCount)
    val writableNonSignerAccounts =
      accounts.subList(signatureCount, writableUnsignedEnd).map {
        SolanaAddress.fromBytes(it.bytes)
      }

    if (message.instructions.isEmpty()) {
      throw SolanaInspectionException("Transaction contains no instructions")
    }

    val invokedPrograms = mutableListOf<SolanaAddress>()
    var cumulativeSystemTransfer = 0L

    for (ix in message.instructions) {
      val progIdx = ix.programIdIndex.toInt() and 0xFF
      if (progIdx >= accounts.size) {
        throw SolanaInspectionException(
          "Transaction references an invoked program outside static account keys",
        )
      }
      val programId = SolanaAddress.fromBytes(accounts[progIdx].bytes)
      invokedPrograms += programId

      if (!policy.allowUnknownPrograms && programId.base58 !in policy.allowedProgramIds) {
        throw SolanaInspectionException(
          "Disallowed Solana program ${programId.shortLabel()} in transaction",
        )
      }

      // Parse SystemProgram.Transfer (instruction discriminator 2u32 LE + u64 lamports LE).
      if (programId == SYSTEM_PROGRAM_ADDRESS && ix.data.size >= 12) {
        val ixDiscriminator = readU32Le(ix.data, 0)
        if (ixDiscriminator == 2L) {
          val sourceAccountIdx = ix.accountIndices.firstOrNull()?.toInt()?.and(0xFF)
          val sourceAddr =
            sourceAccountIdx
              ?.takeIf { it < accounts.size }
              ?.let {
                SolanaAddress.fromBytes(accounts[it].bytes)
              }
          if (sourceAddr == policy.expectedSigner) {
            val lamports = readU64Le(ix.data, 4)
            if (lamports < 0L) {
              throw SolanaInspectionException("System transfer lamports overflow")
            }
            cumulativeSystemTransfer += lamports
          }
        }
      }
    }

    val maxLamports = policy.maxSystemTransferLamports
    if (maxLamports != null && cumulativeSystemTransfer > maxLamports) {
      throw SolanaInspectionException(
        "Transaction SOL transfer ($cumulativeSystemTransfer lamports) exceeds bound ($maxLamports)",
      )
    }

    return InspectedTransaction(
      isVersioned = message is V0Message,
      feePayer = feePayer,
      requiredSigners = requiredSigners,
      invokedProgramIds = invokedPrograms.distinct(),
      writableNonSignerAccounts = writableNonSignerAccounts,
      addressTableLookups = lookups,
      blockhash = SolanaAddress.fromBytes(message.blockhash.bytes).base58,
    )
  }

  fun verifyPreExecutionSimulation(
    simulation: SimulationResult,
    maxSolLamportsDrop: Long? = null,
    preLamports: Long? = null,
    signerAddress: SolanaAddress? = null,
  ) {
    if (!simulation.succeeded) {
      throw SolanaInspectionException(
        "Pre-sign simulation failed: ${SolanaRpcClient.translateTransactionError(simulation.err!!)}",
      )
    }
    if (maxSolLamportsDrop != null && preLamports != null && signerAddress != null) {
      val postAccount = simulation.accounts.firstOrNull { it.pubkey == signerAddress.base58 }
      if (postAccount != null) {
        val drop = preLamports - postAccount.lamports
        if (drop > maxSolLamportsDrop) {
          throw SolanaInspectionException(
            "Simulated SOL balance drop ($drop lamports) exceeds permitted bound ($maxSolLamportsDrop)",
          )
        }
      }
    }
  }

  private fun readU32Le(bytes: ByteArray, offset: Int): Long =
    ((bytes[offset].toLong() and 0xFFL)) or
      ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
      ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
      ((bytes[offset + 3].toLong() and 0xFFL) shl 24)

  private fun readU64Le(bytes: ByteArray, offset: Int): Long {
    var result = 0L
    for (i in 0 until 8) {
      result = result or ((bytes[offset + i].toLong() and 0xFFL) shl (8 * i))
    }
    return result
  }
}
