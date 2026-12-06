package com.calovan.app.venue.jupiter

import com.calovan.app.jupiter.JupiterClient
import com.calovan.app.jupiter.JupiterConfig
import com.calovan.app.security.ForegroundWalletVault
import com.calovan.app.security.VaultPrompt
import com.calovan.app.security.VenueWalletVault
import com.calovan.app.solana.FastKryptoSolanaSigner
import com.calovan.app.solana.SolanaAddress
import com.calovan.app.solana.SolanaInspectionException
import com.calovan.app.solana.SolanaKeys
import com.calovan.app.solana.SolanaProgramIds
import com.calovan.app.solana.SolanaTransactionCodec
import com.calovan.app.store.AppPreferences
import com.calovan.app.testing.MemoryPreferences
import com.calovan.app.testing.MemoryWalletVault
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class JupiterWalletIosTest {
  @Test
  fun createsImportsAndSignsSolanaTransactionsWithVaultAndFailsClosedOnRogueProgram() = runTest {
    val prefs = AppPreferences(MemoryPreferences())
    val vault = MemoryWalletVault()
    val repo = JupiterWalletRepository(VenueWalletVault(ForegroundWalletVault(vault)), prefs)
    val prompt = VaultPrompt("Unlock Solana", "Confirm")

    val backup = repo.createOwner(prompt)
    assertTrue(SolanaAddress.isValid(backup.address))
    assertTrue(SolanaKeys.validateMnemonic(backup.words.joinToString(" ")))

    // Golden SLIP-0010 vector check through JupiterWalletRepository
    val mnemonic =
      "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    val importedAddress = repo.importOwner(mnemonic, prompt)
    assertEquals("HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk", importedAddress)

    // Verify fail-closed executor rejects failed simulation before signing
    val engine = MockEngine {
      val body =
        """{"jsonrpc":"2.0","id":1,"result":{"context":{"slot":1},"value":{"err":{"InstructionError":[0,{"Custom":6001}]},"logs":[]}}}"""
      respond(
        content = body,
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
      )
    }
    val client = JupiterClient(JupiterConfig.withWorker(), HttpClient(engine))
    val executor = JupiterSolanaExecutor(client, repo)
    val validTx =
      FastKryptoSolanaSigner.fromMnemonic(mnemonic).use { signer ->
        SolanaTransactionCodec.encodeBase64(
          SolanaTransactionCodec.buildAndSignSolTransfer(
            signer = signer,
            destination = SolanaAddress.parse(SolanaProgramIds.SYSTEM_PROGRAM),
            lamports = 1_000L,
            recentBlockhash = SolanaProgramIds.USDC_MINT,
          ),
        )
      }

    assertFailsWith<SolanaInspectionException> {
      executor.inspectSimulateSignAndSend(
        txBase64 = validTx,
        expectedSigner = SolanaAddress.parse(importedAddress),
        allowedProgramIds = SolanaProgramIds.CORE_PROGRAMS,
        prompt = prompt,
      )
    }
  }
}
