@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.UnsafeNumber::class)

package xyz.mcxross.flare.core

import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH

actual fun sha256Hex(bytes: ByteArray): String {
  val digest = ByteArray(CC_SHA256_DIGEST_LENGTH)
  digest.usePinned { digestPinned ->
    val outPtr = digestPinned.addressOf(0).reinterpret<UByteVar>()
    if (bytes.isEmpty()) {
      CC_SHA256(null, 0u, outPtr)
    } else {
      bytes.usePinned { inputPinned ->
        CC_SHA256(inputPinned.addressOf(0), bytes.size.convert(), outPtr)
      }
    }
  }
  return digest.toLowerHex()
}
