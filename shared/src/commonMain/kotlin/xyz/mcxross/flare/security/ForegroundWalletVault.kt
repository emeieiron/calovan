package xyz.mcxross.flare.security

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
  private val signingJobs = MutableStateFlow<Set<Job>>(emptySet())
  private val mutableUnlocked = MutableStateFlow(false)
  val unlocked: StateFlow<Boolean> = mutableUnlocked.asStateFlow()
  val generation: Long
    get() = visit.value.generation

  fun requireVisit(expectedGeneration: Long) {
    check(mutableUnlocked.value && generation == expectedGeneration) { "Open Flare to continue" }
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
    val start = visit.value
    requireVisit(start.generation)
    platform.authenticate(prompt.copy(requireFreshAuthorization = true))
    requireVisit(start.generation)
  }

  suspend fun unlock(slots: List<WalletSecretSlot>, prompt: VaultPrompt) = mutex.withLock {
    if (mutableUnlocked.value) return@withLock
    val start = visit.value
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
      check(visit.compareAndSet(start, start.copy(secrets = loaded.toMap()))) {
        "Open Flare to continue"
      }
      mutableUnlocked.value = true
      if (generation != start.generation) {
        mutableUnlocked.value = false
        throw WalletVaultException.Cancelled()
      }
    } catch (error: Throwable) {
      loaded.values.forEach { it.fill(0) }
      throw error
    }
  }

  /** Loads an optional non-owner secret after wallet unlock. */
  suspend fun preload(slot: WalletSecretSlot, prompt: VaultPrompt) = mutex.withLock {
    if (slot.isOwnerSecret()) return@withLock
    val start = visit.value
    requireVisit(start.generation)
    if (slot in start.secrets) return@withLock
    val bytes = platform.read(slot, prompt.copy(requireFreshAuthorization = false))
    if (!visit.compareAndSet(start, start.copy(secrets = start.secrets + (slot to bytes)))) {
      bytes.fill(0)
      throw WalletVaultException.Cancelled()
    }
  }

  override suspend fun store(slot: WalletSecretSlot, secret: ByteArray, prompt: VaultPrompt) =
    mutex.withLock {
      val start = visit.value
      platform.store(slot, secret, prompt)
      if (slot.isOwnerSecret()) {
        if (visit.value.generation != start.generation) throw WalletVaultException.Cancelled()
        mutableUnlocked.value = true
        if (generation != start.generation) {
          mutableUnlocked.value = false
          throw WalletVaultException.Cancelled()
        }
        return@withLock
      }
      val copy = secret.copyOf()
      val updated = updatedSecrets(start.secrets, slot, copy)
      if (!visit.compareAndSet(start, start.copy(secrets = updated.next))) {
        copy.fill(0)
        throw WalletVaultException.Cancelled()
      }
      updated.evicted.forEach { it.fill(0) }
      mutableUnlocked.value = true
      if (generation != start.generation) {
        mutableUnlocked.value = false
        throw WalletVaultException.Cancelled()
      }
    }

  override suspend fun read(slot: WalletSecretSlot, prompt: VaultPrompt): ByteArray =
    mutex.withLock {
      val start = visit.value
      requireVisit(start.generation)
      if (!prompt.requireFreshAuthorization && !slot.isOwnerSecret()) {
        start.secrets[slot]?.let { cached ->
          return@withLock cached.copyOf()
        }
      }
      val bytes = platform.read(slot, prompt)
      var cacheCopy: ByteArray? = null
      try {
        requireVisit(start.generation)
        if (!prompt.requireFreshAuthorization && !slot.isOwnerSecret()) {
          cacheCopy = bytes.copyOf()
          val current = visit.value
          val updated = updatedSecrets(current.secrets, slot, cacheCopy)
          if (!visit.compareAndSet(current, current.copy(secrets = updated.next))) {
            cacheCopy.fill(0)
            throw WalletVaultException.Cancelled()
          }
          updated.evicted.forEach { it.fill(0) }
        }
        return@withLock bytes.copyOf()
      } finally {
        bytes.fill(0)
      }
    }

  override suspend fun remove(slot: WalletSecretSlot, prompt: VaultPrompt) = mutex.withLock {
    val start = visit.value
    platform.remove(slot, prompt)
    if (visit.compareAndSet(start, start.copy(secrets = start.secrets - slot)))
      start.secrets[slot]?.fill(0)
    Unit
  }

  /** Evicts cached agent keys for other profiles while keeping [keep] and non-API secrets. */
  fun evictApiKeys(keep: WalletSecretSlot? = null) {
    while (true) {
      val current = visit.value
      val toEvict = current.secrets.filterKeys { key -> key.isApiKeySecret() && key != keep }
      if (toEvict.isEmpty()) return
      val remaining = current.secrets - toEvict.keys
      if (visit.compareAndSet(current, current.copy(secrets = remaining))) {
        toEvict.values.forEach { it.fill(0) }
        return
      }
    }
  }

  override fun lock() {
    mutableUnlocked.value = false
    while (true) {
      val previous = visit.value
      if (visit.compareAndSet(previous, Visit(previous.generation + 1))) {
        previous.secrets.values.forEach { it.fill(0) }
        break
      }
    }
    signingJobs
      .getAndUpdate { emptySet() }
      .forEach { it.cancel(CancellationException("Flare entered the background")) }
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
