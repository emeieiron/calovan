package xyz.mcxross.flare.venue.phoenix

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.feature.referrals.ReferralEligibility
import xyz.mcxross.flare.feature.referrals.ReferralIntentStore
import xyz.mcxross.flare.feature.referrals.ReferralProgram
import xyz.mcxross.flare.feature.referrals.ReferralRepository
import xyz.mcxross.flare.feature.referrals.ReferralStatus
import xyz.mcxross.flare.phoenix.PhoenixClient
import xyz.mcxross.flare.phoenix.tx.PhoenixOnboarding
import xyz.mcxross.flare.phoenix.tx.PhoenixTraderActivationStatus
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.solana.SolanaAddress

/**
 * Phoenix Perpetuals referral-code activation backed by `/v1/invite/check/{wallet}`,
 * `/v1/referral/activation-permission`, and `/v1/referral/activate-tx`.
 */
internal class PhoenixReferrals(
  private val client: PhoenixClient,
  private val exchangeStore: PhoenixExchangeStore,
  private val wallets: PhoenixWalletRepository,
  private val intents: ReferralIntentStore,
) : ReferralRepository {
  private val mutex = Mutex()

  override suspend fun program(): ReferralProgram {
    val snap = runSuspendCatching { exchangeStore.snapshot() }.getOrNull()
    val enabled = snap?.exchange?.gated ?: true
    return ReferralProgram(enabled = enabled, suggestedCode = "")
  }

  override suspend fun status(owner: String): ReferralStatus {
    val ownerAddr = SolanaAddress.parse(owner)
    val snap = runSuspendCatching { exchangeStore.snapshot() }.getOrNull()
    val program =
      snap?.exchange?.programId?.let { SolanaAddress.parse(it) }
        ?: SolanaAddress.parse(client.config.phoenixProgramId)
    val onChain = runSuspendCatching {
      PhoenixOnboarding.inspectTraderOnChain(
        rpc = client.rpc,
        traderAuthority = ownerAddr,
        phoenixProgram = program,
      )
    }
      .getOrNull()
    val invite = runSuspendCatching { client.api.checkInviteWallet(ownerAddr.base58) }.getOrNull()
    val pending = intents.code(ownerAddr.base58)

    return when {
      onChain?.status == PhoenixTraderActivationStatus.ACTIVATED || invite?.whitelisted == true -> {
        intents.save(ownerAddr.base58, null)
        ReferralStatus(
          owner = ownerAddr.base58,
          eligibility = ReferralEligibility.BOUND,
          code = invite?.inviteCodeUsed,
          tradingAccount = onChain?.traderPda?.base58,
        )
      }
      pending != null ->
        ReferralStatus(
          owner = ownerAddr.base58,
          eligibility = ReferralEligibility.PENDING,
          code = pending,
          tradingAccount = onChain?.traderPda?.base58,
        )
      else ->
        ReferralStatus(
          owner = ownerAddr.base58,
          eligibility = ReferralEligibility.ELIGIBLE,
          tradingAccount = onChain?.traderPda?.base58,
        )
    }
  }

  override suspend fun pendingCode(owner: String): String? = intents.code(owner)

  override suspend fun validate(code: String): Boolean = normalizeCode(code).length in 3..32

  override suspend fun apply(owner: String, code: String, prompt: VaultPrompt): ReferralStatus =
    mutex.withLock {
      val cleanCode = normalizeCode(code)
      require(cleanCode.isNotEmpty()) { "Enter a Phoenix referral code." }
      val ownerAddr = SolanaAddress.parse(owner)
      val snap = exchangeStore.snapshot()
      intents.save(ownerAddr.base58, cleanCode)
      val response =
        try {
          wallets.withOwnerSigner(prompt) { signer ->
            check(PhoenixCredentialParser.sameAddress(signer.address.base58, ownerAddr.base58)) {
              "The active Solana wallet changed"
            }
            PhoenixOnboarding.activateWithReferralCode(
              api = client.api,
              rpc = client.rpc,
              signer = signer,
              referralCode = cleanCode,
              exchange = snap.exchange,
            )
          }
        } catch (error: Throwable) {
          intents.save(ownerAddr.base58, null)
          throw error
        }

      if (response.status == "activated" || response.status == "already_activated") {
        intents.save(ownerAddr.base58, null)
        ReferralStatus(
          owner = ownerAddr.base58,
          eligibility = ReferralEligibility.BOUND,
          code = cleanCode,
          tradingAccount = response.traderPda.ifBlank { null },
        )
      } else {
        ReferralStatus(
          owner = ownerAddr.base58,
          eligibility = ReferralEligibility.PENDING,
          code = cleanCode,
          tradingAccount = response.traderPda.ifBlank { null },
        )
      }
    }

  private fun normalizeCode(raw: String): String = raw.trim()
}
