package xyz.mcxross.flare.jupiter

/**
 * Configuration for [JupiterClient] connecting through the Flare Jupiter Worker proxy and Solana
 * RPC nodes.
 */
data class JupiterConfig(
  val workerBaseUrl: String,
  val solanaRpcUrls: List<String> = emptyList(),
  val referralAccount: String? = null,
  val referralFeeBps: Int? = null,
) {
  init {
    validateBaseUrl(workerBaseUrl, "workerBaseUrl")
    require(solanaRpcUrls.isNotEmpty()) {
      "At least one Solana RPC URL (typically the Worker /rpc/v1 endpoint) is required"
    }
    solanaRpcUrls.forEach { url -> validateBaseUrl(url, "solanaRpcUrl") }
    if (referralFeeBps != null) {
      require(referralFeeBps in 0..255) { "referralFeeBps must be between 0 and 255" }
    }
  }

  val normalizedWorkerBaseUrl: String = workerBaseUrl.trimEnd('/')
  val normalizedRpcUrls: List<String> = solanaRpcUrls.map { it.trimEnd('/') }

  companion object {
    const val DEFAULT_WORKER_URL: String = "https://jupiter.mcxross.xyz"

    fun withWorker(
      workerBaseUrl: String = DEFAULT_WORKER_URL,
      directRpcOverrideUrls: List<String> = emptyList(),
      referralAccount: String? = null,
      referralFeeBps: Int? = null,
    ): JupiterConfig {
      val trimmedWorker = workerBaseUrl.trimEnd('/')
      val workerRpc = "$trimmedWorker/rpc/v1"
      val rpcs = (directRpcOverrideUrls + workerRpc).distinct()
      return JupiterConfig(
        workerBaseUrl = trimmedWorker,
        solanaRpcUrls = rpcs,
        referralAccount = referralAccount,
        referralFeeBps = referralFeeBps,
      )
    }

    internal fun validateBaseUrl(url: String, label: String) {
      val normalized = url.trim().lowercase()
      require(normalized.isNotEmpty()) { "$label cannot be empty" }
      val isHttps = normalized.startsWith("https://")
      val isLocalCleartext =
        normalized.startsWith("http://127.0.0.1") ||
          normalized.startsWith("http://localhost") ||
          normalized.startsWith("http://10.0.2.2")
      require(isHttps || isLocalCleartext) {
        "$label must use HTTPS (cleartext HTTP is restricted to localhost / 127.0.0.1 / 10.0.2.2)"
      }
    }
  }
}
