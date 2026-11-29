package xyz.mcxross.flare.security

import platform.Foundation.NSLock

internal actual class VaultLock {
  private val delegate = NSLock()

  actual fun lock() = delegate.lock()

  actual fun unlock() = delegate.unlock()
}
