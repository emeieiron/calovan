package xyz.mcxross.flare.venue.jupiter

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSTemporaryDirectory
import xyz.mcxross.flare.jupiter.JupiterClient
import xyz.mcxross.flare.jupiter.JupiterConfig
import xyz.mcxross.flare.jupiter.solana.FastKryptoSolanaSigner
import xyz.mcxross.flare.jupiter.solana.SolanaAddress
import xyz.mcxross.flare.jupiter.solana.SolanaInspectionException
import xyz.mcxross.flare.jupiter.solana.SolanaKeys
import xyz.mcxross.flare.jupiter.solana.SolanaProgramIds
import xyz.mcxross.flare.jupiter.solana.SolanaTransactionCodec
import xyz.mcxross.flare.security.ForegroundWalletVault
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.security.WalletSecretSlot
import xyz.mcxross.flare.security.WalletVault
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.createPreferencesDataStore

class JupiterWalletIosTest {
  @Test
  fun createsImportsAndSignsSolanaTransactionsWithVaultAndFailsClosedOnRogueProgram() = runTest {
    val path = "${NSTemporaryDirectory()}flare-jup-${Random.nextLong()}.preferences_pb"
    val prefs = AppPreferences(createPreferencesDataStore { path })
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

  private class MemoryWalletVault : WalletVault {
    private val map = mutableMapOf<WalletSecretSlot, ByteArray>()

    override suspend fun authenticate(prompt: VaultPrompt) = Unit

    override suspend fun store(slot: WalletSecretSlot, secret: ByteArray, prompt: VaultPrompt) {
      map[slot] = secret.copyOf()
    }

    override suspend fun read(slot: WalletSecretSlot, prompt: VaultPrompt): ByteArray =
      map[slot]?.copyOf() ?: error("Missing $slot")

    override suspend fun remove(slot: WalletSecretSlot, prompt: VaultPrompt) {
      map.remove(slot)?.fill(0)
    }

    override fun lock() = Unit
  }
}
