package xyz.mcxross.flare.security

import java.util.concurrent.locks.ReentrantLock

internal actual class VaultLock {
  private val delegate = ReentrantLock()

  actual fun lock() = delegate.lock()

  actual fun unlock() = delegate.unlock()
}
