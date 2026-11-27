package xyz.mcxross.flare.venue.decibel

import kotlin.test.Test
import kotlin.test.assertFailsWith

class AuthChallengeValidationTest {
  private val now = 1_750_000_000_000L
  private val expiresAt = now + 5 * 60_000L
  private val wallet = "0x" + "11".repeat(32)
  private val subaccount = "0x" + "22".repeat(32)

  private fun challenge(
    header: String = "FLARE_AUTH_V1",
    network: String = "mainnet",
    origin: String = "flare://mobile",
    walletAddress: String = wallet,
    subaccountField: String = "",
    nonce: String = "ab".repeat(16),
    issuedAt: String = now.toString(),
    expiresAtField: String = expiresAt.toString(),
    extraLines: List<String> = emptyList(),
  ): String =
    (listOf(
        header,
        "network=$network",
        "origin=$origin",
        "wallet_address=$walletAddress",
        "subaccount=$subaccountField",
        "nonce=$nonce",
        "issued_at=$issuedAt",
        "expires_at=$expiresAtField",
      ) + extraLines)
      .joinToString("\n")

  @Test
  fun acceptsValidCanonicalChallengeWithAndWithoutSubaccount() {
    validateAuthChallenge(
      raw = challenge(),
      expectedExpiresAt = expiresAt,
      expectedNetwork = "mainnet",
      expectedOrigin = "flare://mobile",
      expectedWalletAddress = wallet,
      expectedSubaccount = null,
      nowMs = now,
    )
    validateAuthChallenge(
      raw = challenge(walletAddress = "0x2", subaccountField = "0x02"),
      expectedExpiresAt = expiresAt,
      expectedNetwork = "mainnet",
      expectedOrigin = "flare://mobile",
      expectedWalletAddress = "0x" + "0".repeat(63) + "2",
      expectedSubaccount = "0x" + "0".repeat(63) + "2",
      nowMs = now,
    )
  }

  @Test
  fun rejectsMalformedOrMismatchedChallenges() {
    val cases =
      listOf(
        "wrong header" to challenge(header = "FLARE_AUTH_V2"),
        "extra line" to challenge(extraLines = listOf("extra=value")),
        "missing line" to "FLARE_AUTH_V1\nnetwork=mainnet",
        "duplicate key" to
          listOf(
              "FLARE_AUTH_V1",
              "network=mainnet",
              "network=mainnet",
              "origin=flare://mobile",
              "wallet_address=$wallet",
              "subaccount=",
              "nonce=${"ab".repeat(16)}",
              "issued_at=$now",
            )
            .joinToString("\n"),
        "wrong network" to challenge(network = "testnet"),
        "wrong origin" to challenge(origin = "https://evil.example"),
        "wrong wallet" to challenge(walletAddress = "0x" + "99".repeat(32)),
        "malformed wallet" to challenge(walletAddress = "not-an-address"),
        "unexpected subaccount" to challenge(subaccountField = subaccount),
        "short nonce" to challenge(nonce = "short"),
        "whitespace in nonce" to challenge(nonce = "ab ".repeat(10)),
        "expires mismatch" to challenge(expiresAtField = (expiresAt + 1).toString()),
        "expired" to challenge(expiresAtField = (now - 1).toString()),
        "lifetime over 15m" to challenge(expiresAtField = (now + 16 * 60_000L).toString()),
        "issued too far ahead" to challenge(issuedAt = (now + 11 * 60_000L).toString()),
        "issued too old" to challenge(issuedAt = (now - 11 * 60_000L).toString()),
        "oversized" to challenge(nonce = "a".repeat(2_100)),
      )
    for ((label, payload) in cases) {
      val expectedExpires =
        if (label == "expired") now - 1
        else if (label == "lifetime over 15m") now + 16 * 60_000L else expiresAt
      assertFailsWith<IllegalArgumentException>(label) {
        validateAuthChallenge(
          raw = payload,
          expectedExpiresAt = expectedExpires,
          expectedNetwork = "mainnet",
          expectedOrigin = "flare://mobile",
          expectedWalletAddress = wallet,
          expectedSubaccount = null,
          nowMs = now,
        )
      }
    }

    assertFailsWith<IllegalArgumentException>("mismatched subaccount") {
      validateAuthChallenge(
        raw = challenge(subaccountField = "0x" + "33".repeat(32)),
        expectedExpiresAt = expiresAt,
        expectedNetwork = "mainnet",
        expectedOrigin = "flare://mobile",
        expectedWalletAddress = wallet,
        expectedSubaccount = subaccount,
        nowMs = now,
      )
    }
  }
}
