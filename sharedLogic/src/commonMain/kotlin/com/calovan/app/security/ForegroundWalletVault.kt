package com.calovan.app.security

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Only encrypted platform storage survives a foreground visit. Never persists this cache, and never
 * retains [WalletSecretSlot.OWNER_MNEMONIC] in RAM.
 */
class ForegroundWalletVault(private val platform: WalletVault) : WalletVault {
  private data class Visit(
    val generation: Long = 0,
    val secrets: Map<WalletSecretSlot, ByteArray> = emptyMap(),
  )

  private val visit = MutableStateFlow(Visit())
  private val mutex = Mutex()
  private val memoryLock = VaultLock()
  private val signingJobs = MutableStateFlow<Set<Job>>(emptySet())
  private val mutableUnlocked = MutableStateFlow(false)
  val unlocked: StateFlow<Boolean> = mutableUnlocked.asStateFlow()
  val generation: Long
    get() = memoryLock.withLock { visit.value.generation }

  fun requireVisit(expectedGeneration: Long) {
    memoryLock.withLock {
      check(mutableUnlocked.value && visit.value.generation == expectedGeneration) {
        "Open Calovan to continue"
      }
    }
  }

  suspend fun <T> whileAuthorized(expectedGeneration: Long, block: suspend () -> T): T {
    val job = currentCoroutineContext().job
    signingJobs.update { it + job }
    return try {
      requireVisit(expectedGeneration)
      block()
    } finally {
      signingJobs.update { it - job }
    }
  }

  override suspend fun authenticate(prompt: VaultPrompt) = mutex.withLock {
    val startGeneration = memoryLock.withLock {
      val current = visit.value
      check(mutableUnlocked.value) { "Open Calovan to continue" }
      current.generation
    }
    platform.authenticate(prompt.copy(requireFreshAuthorization = true))
    requireVisit(startGeneration)
  }

  suspend fun unlock(slots: List<WalletSecretSlot>, prompt: VaultPrompt) = mutex.withLock {
    val startGeneration = memoryLock.withLock {
      if (mutableUnlocked.value) -1L else visit.value.generation
    }
    if (startGeneration < 0L) return@withLock
    val cacheable = slots.distinct().filterNot { it.isOwnerSecret() }
    val loaded = mutableMapOf<WalletSecretSlot, ByteArray>()
    try {
      if (cacheable.isEmpty()) {
        platform.authenticate(prompt.copy(requireFreshAuthorization = true))
      } else {
        cacheable.forEachIndexed { index, slot ->
          loaded[slot] = platform.read(slot, prompt.copy(requireFreshAuthorization = index == 0))
        }
      }
      memoryLock.withLock {
        val current = visit.value
        if (current.generation != startGeneration) throw WalletVaultException.Cancelled()
        current.secrets.values.forEach { it.fill(0) }
        visit.value = current.copy(secrets = loaded.toMap())
        mutableUnlocked.value = true
      }
    } catch (error: Throwable) {
      loaded.values.forEach { it.fill(0) }
      throw error
    }
  }

  /** Loads an optional non-owner secret after wallet unlock. */
  suspend fun preload(slot: WalletSecretSlot, prompt: VaultPrompt) = mutex.withLock {
    if (slot.isOwnerSecret()) return@withLock
    val startGeneration = memoryLock.withLock {
      val current = visit.value
      check(mutableUnlocked.value) { "Open Calovan to continue" }
      if (slot in current.secrets) -1L else current.generation
    }
    if (startGeneration < 0L) return@withLock
    val bytes = platform.read(slot, prompt.copy(requireFreshAuthorization = false))
    memoryLock.withLock {
      val current = visit.value
      if (!mutableUnlocked.value || current.generation != startGeneration) {
        bytes.fill(0)
        throw WalletVaultException.Cancelled()
      }
      val updated = updatedSecrets(current.secrets, slot, bytes)
      visit.value = current.copy(secrets = updated.next)
      updated.evicted.forEach { it.fill(0) }
    }
  }

  override suspend fun store(slot: WalletSecretSlot, secret: ByteArray, prompt: VaultPrompt) =
    mutex.withLock {
      val startGeneration = memoryLock.withLock { visit.value.generation }
      platform.store(slot, secret, prompt)
      if (slot.isOwnerSecret()) {
        memoryLock.withLock {
          if (visit.value.generation != startGeneration) throw WalletVaultException.Cancelled()
          mutableUnlocked.value = true
        }
        return@withLock
      }
      val copy = secret.copyOf()
      memoryLock.withLock {
        val current = visit.value
        if (current.generation != startGeneration) {
          copy.fill(0)
          throw WalletVaultException.Cancelled()
        }
        val updated = updatedSecrets(current.secrets, slot, copy)
        visit.value = current.copy(secrets = updated.next)
        updated.evicted.forEach { it.fill(0) }
        mutableUnlocked.value = true
      }
    }

  override suspend fun read(slot: WalletSecretSlot, prompt: VaultPrompt): ByteArray =
    mutex.withLock {
      val (cachedCopy, startGeneration) =
        memoryLock.withLock {
          val current = visit.value
          check(mutableUnlocked.value) { "Open Calovan to continue" }
          val copy =
            if (!prompt.requireFreshAuthorization && !slot.isOwnerSecret()) {
              current.secrets[slot]?.copyOf()
            } else {
              null
            }
          copy to current.generation
        }
      if (cachedCopy != null) return@withLock cachedCopy
      val bytes = platform.read(slot, prompt)
      try {
        memoryLock.withLock {
          val current = visit.value
          if (!mutableUnlocked.value || current.generation != startGeneration) {
            throw WalletVaultException.Cancelled()
          }
          if (!prompt.requireFreshAuthorization && !slot.isOwnerSecret()) {
            val cacheCopy = bytes.copyOf()
            val updated = updatedSecrets(current.secrets, slot, cacheCopy)
            visit.value = current.copy(secrets = updated.next)
            updated.evicted.forEach { it.fill(0) }
          }
          bytes.copyOf()
        }
      } finally {
        bytes.fill(0)
      }
    }

  override suspend fun remove(slot: WalletSecretSlot, prompt: VaultPrompt) = mutex.withLock {
    platform.remove(slot, prompt)
    memoryLock.withLock {
      val current = visit.value
      val existing = current.secrets[slot]
      if (existing != null) {
        visit.value = current.copy(secrets = current.secrets - slot)
        existing.fill(0)
      }
    }
  }

  /** Evicts cached agent keys for other profiles while keeping [keep] and non-API secrets. */
  fun evictApiKeys(keep: WalletSecretSlot? = null) {
    memoryLock.withLock {
      val current = visit.value
      val toEvict = current.secrets.filterKeys { key -> key.isApiKeySecret() && key != keep }
      if (toEvict.isEmpty()) return
      visit.value = current.copy(secrets = current.secrets - toEvict.keys)
      toEvict.values.forEach { it.fill(0) }
    }
  }

  override fun lock() {
    memoryLock.withLock {
      mutableUnlocked.value = false
      val previous = visit.value
      visit.value = Visit(previous.generation + 1)
      previous.secrets.values.forEach { it.fill(0) }
    }
    signingJobs
      .getAndUpdate { emptySet() }
      .forEach { it.cancel(CancellationException("Calovan entered the background")) }
    platform.lock()
  }

  private class SecretUpdate(
    val next: Map<WalletSecretSlot, ByteArray>,
    val evicted: List<ByteArray>,
  )

  private fun updatedSecrets(
    current: Map<WalletSecretSlot, ByteArray>,
    slot: WalletSecretSlot,
    value: ByteArray,
  ): SecretUpdate {
    val evicted = mutableListOf<ByteArray>()
    val filtered =
      if (slot.isApiKeySecret()) {
        current.filterNot { (existingSlot, existingBytes) ->
          val drop = existingSlot.isApiKeySecret()
          if (drop) evicted += existingBytes
          drop
        }
      } else {
        current[slot]?.let { evicted += it }
        current
      }
    return SecretUpdate(next = filtered + (slot to value), evicted = evicted)
  }
}
