package xyz.mcxross.flare.jupiter.solana

import com.solana.publickey.SolanaPublicKey
import com.solana.transaction.AccountMeta
import com.solana.transaction.AddressTableLookup
import com.solana.transaction.Instruction
import com.solana.transaction.Message
import com.solana.transaction.Transaction
import com.solana.transaction.TransactionInstruction
import com.solana.transaction.V0Message
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SolanaTransactionTest {
  @Test
  fun buildsInspectsAndSignsLegacyTransfer() {
    val (senderAddr, senderSecret) = SolanaKeys.generateKeypairBase58()
    val (recipientAddr, _) = SolanaKeys.generateKeypairBase58()
    FastKryptoSolanaSigner.fromPrivateKey(senderSecret).use { signer ->
      val signed =
        SolanaTransactionCodec.buildAndSignSolTransfer(
          signer = signer,
          destination = recipientAddr,
          lamports = 250_000L,
          recentBlockhash = SolanaProgramIds.USDC_MINT,
          priorityMicroLamports = 5_000L,
          computeUnitLimit = 200_000,
        )

      val encoded = SolanaTransactionCodec.encodeBase64(signed)
      val decoded = SolanaTransactionCodec.decodeBase64(encoded)

      val inspected =
        SolanaTransactionInspector.inspect(
          decoded,
          TxInspectionPolicy(
            expectedSigner = senderAddr,
            allowedProgramIds = SolanaProgramIds.CORE_PROGRAMS,
            maxSystemTransferLamports = 250_000L,
          ),
        )
      assertEquals(senderAddr, inspected.feePayer)
      assertEquals(listOf(senderAddr), inspected.requiredSigners)
      assertTrue(
        SolanaAddress.parse(SolanaProgramIds.SYSTEM_PROGRAM) in inspected.invokedProgramIds,
      )

      // Overly strict cap rejects transfer
      assertFailsWith<SolanaInspectionException> {
        SolanaTransactionInspector.inspect(
          decoded,
          TxInspectionPolicy(
            expectedSigner = senderAddr,
            allowedProgramIds = SolanaProgramIds.CORE_PROGRAMS,
            maxSystemTransferLamports = 100_000L,
          ),
        )
      }
    }
  }

  @Test
  fun rejectsDisallowedProgramAndUnexpectedFeePayer() {
    val (userAddr, userSecret) = SolanaKeys.generateKeypairBase58()
    val (attackerAddr, attackerSecret) = SolanaKeys.generateKeypairBase58()

    FastKryptoSolanaSigner.fromPrivateKey(attackerSecret).use { attackerSigner ->
      val rogueTx =
        SolanaTransactionCodec.buildAndSignSolTransfer(
          signer = attackerSigner,
          destination = attackerAddr,
          lamports = 10_000L,
          recentBlockhash = SolanaProgramIds.USDC_MINT,
        )
      assertFailsWith<SolanaInspectionException> {
        SolanaTransactionInspector.inspect(
          rogueTx,
          TxInspectionPolicy(
            expectedSigner = userAddr,
            allowedProgramIds = SolanaProgramIds.CORE_PROGRAMS,
          ),
        )
      }
    }

    // Disallowed program ID
    FastKryptoSolanaSigner.fromPrivateKey(userSecret).use { userSigner ->
      val (rogueProgram, _) = SolanaKeys.generateKeypairBase58()
      val customIx =
        TransactionInstruction(
          SolanaPublicKey(rogueProgram.toByteArray()),
          listOf(AccountMeta(SolanaPublicKey(userSigner.publicKeyBytes), true, true)),
          byteArrayOf(1, 2, 3),
        )
      val message =
        Message.Builder()
          .addInstruction(customIx)
          .setRecentBlockhash(SolanaProgramIds.USDC_MINT)
          .build()
      val tx = Transaction(message)
      assertFailsWith<SolanaInspectionException> {
        SolanaTransactionInspector.inspect(
          tx,
          TxInspectionPolicy(
            expectedSigner = userAddr,
            allowedProgramIds = SolanaProgramIds.JUPITER_SPOT_PROGRAMS,
          ),
        )
      }
    }
  }

  @Test
  fun preservesCoSignerSignatureAndSupportsVersionedV0Messages() {
    val (userAddr, userSecret) = SolanaKeys.generateKeypairBase58()
    val (keeperAddr, keeperSecret) = SolanaKeys.generateKeypairBase58()
    val altAddr = SolanaAddress.parse(SolanaProgramIds.USDC_MINT)
    val jupProgram = SolanaAddress.parse(SolanaProgramIds.JUPITER_SWAP_V6)

    val v0Message =
      V0Message(
        signatureCount = 2u,
        readOnlyAccounts = 0u,
        readOnlyNonSigners = 1u,
        blockhash = SolanaPublicKey(SolanaProgramIds.SYSTEM_PROGRAM.let { Base58.decode(it) }),
        accounts =
          listOf(
            SolanaPublicKey(keeperAddr.toByteArray()),
            SolanaPublicKey(userAddr.toByteArray()),
            SolanaPublicKey(jupProgram.toByteArray()),
          ),
        instructions =
          listOf(
            Instruction(
              programIdIndex = 2u,
              accountIndices = byteArrayOf(0, 1),
              data = byteArrayOf(7, 8, 9),
            ),
          ),
        addressTableLookups =
          listOf(
            AddressTableLookup(
              account = SolanaPublicKey(altAddr.toByteArray()),
              writableIndexes = listOf(0u),
              readOnlyIndexes = listOf(1u),
            ),
          ),
      )

    val keeperSigner = FastKryptoSolanaSigner.fromPrivateKey(keeperSecret)
    val userSigner = FastKryptoSolanaSigner.fromPrivateKey(userSecret)
    try {
      val keeperSig = keeperSigner.sign(v0Message.serialize())
      val partiallySigned = Transaction(listOf(keeperSig, ByteArray(64)), v0Message)
      val b64 = SolanaTransactionCodec.encodeBase64(partiallySigned)
      val decoded = SolanaTransactionCodec.decodeBase64(b64)

      val inspected =
        SolanaTransactionInspector.inspect(
          decoded,
          TxInspectionPolicy(
            expectedSigner = userAddr,
            allowedProgramIds = SolanaProgramIds.JUPITER_SPOT_PROGRAMS,
            allowAlternativeFeePayer = true,
          ),
        )
      assertTrue(inspected.isVersioned)
      assertEquals(keeperAddr, inspected.feePayer)
      assertEquals(1, inspected.addressTableLookups.size)

      val fullySigned = SolanaTransactionCodec.signPreservingCoSigners(decoded, userSigner)
      assertContentEquals(keeperSig, fullySigned.signatures[0])
      assertEquals(64, fullySigned.signatures[1].size)
      assertTrue(
        xyz.mcxross.fastkrypto.ed25519Verify(
          userSigner.publicKeyBytes,
          v0Message.serialize(),
          fullySigned.signatures[1],
        ),
      )
    } finally {
      keeperSigner.close()
      userSigner.close()
    }
  }
}
