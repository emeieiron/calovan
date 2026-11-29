@file:OptIn(
  kotlinx.cinterop.ExperimentalForeignApi::class,
  kotlin.concurrent.atomics.ExperimentalAtomicApi::class,
)

package xyz.mcxross.flare.security

import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.coroutines.resume
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFErrorRefVar
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRetain
import platform.LocalAuthentication.LAContext
import platform.LocalAuthentication.LAPolicyDeviceOwnerAuthentication
import platform.Security.SecAccessControlCreateWithFlags
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecAuthFailed
import platform.Security.errSecDuplicateItem
import platform.Security.errSecInteractionNotAllowed
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.errSecUserCanceled
import platform.Security.kSecAccessControlUserPresence
import platform.Security.kSecAttrAccessControl
import platform.Security.kSecAttrAccessibleWhenUnlockedThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecUseAuthenticationContext
import platform.Security.kSecValueData

class IosWalletVault : WalletVault {
  private val authMutex = Mutex()
  private val lockGeneration = AtomicLong(0L)
  @Volatile private var authorizedContext: LAContext? = null

  override suspend fun authenticate(prompt: VaultPrompt) {
    val startGeneration = lockGeneration.load()
    authorize(
      prompt,
      force = prompt.requireFreshAuthorization,
      expectedGeneration = startGeneration,
    )
  }

  override suspend fun store(slot: WalletSecretSlot, secret: ByteArray, prompt: VaultPrompt) {
    val startGeneration = lockGeneration.load()
    val context =
      authorize(
        prompt,
        force = prompt.requireFreshAuthorization,
        expectedGeneration = startGeneration,
      )
    withContext(Dispatchers.Default) {
      checkLockGeneration(startGeneration)
      var currentContext = context
      var status = addOrUpdate(slot, secret, currentContext)
      if (!prompt.requireFreshAuthorization && isAuthRetryable(status)) {
        invalidateCachedContext()
        currentContext = authorize(prompt, force = true, expectedGeneration = startGeneration)
        checkLockGeneration(startGeneration)
        status = addOrUpdate(slot, secret, currentContext)
      }
      when (status) {
        errSecSuccess -> checkLockGeneration(startGeneration)
        errSecUserCanceled -> throw WalletVaultException.Cancelled()
        errSecAuthFailed,
        errSecInteractionNotAllowed ->
          throw WalletVaultException.Unavailable("Keychain authorization is unavailable")
        else -> throw WalletVaultException.Unavailable("Keychain write failed ($status)")
      }
    }
  }

  override suspend fun read(slot: WalletSecretSlot, prompt: VaultPrompt): ByteArray {
    val startGeneration = lockGeneration.load()
    val context =
      authorize(
        prompt,
        force = prompt.requireFreshAuthorization,
        expectedGeneration = startGeneration,
      )
    return withContext(Dispatchers.Default) {
      checkLockGeneration(startGeneration)
      var currentContext = context
      var result = readOnce(slot, currentContext)
      if (!prompt.requireFreshAuthorization && result.isRetryableAuthFailure()) {
        invalidateCachedContext()
        currentContext = authorize(prompt, force = true, expectedGeneration = startGeneration)
        checkLockGeneration(startGeneration)
        result = readOnce(slot, currentContext)
      }
      checkLockGeneration(startGeneration)
      result.getOrThrow()
    }
  }

  override suspend fun remove(slot: WalletSecretSlot, prompt: VaultPrompt) {
    val startGeneration = lockGeneration.load()
    authorize(
      prompt,
      force = prompt.requireFreshAuthorization,
      expectedGeneration = startGeneration,
    )
    withContext(Dispatchers.Default) {
      checkLockGeneration(startGeneration)
      delete(slot)
    }
  }

  override fun lock() {
    lockGeneration.incrementAndFetch()
    invalidateCachedContext()
  }

  private fun invalidateCachedContext() {
    val previous = authorizedContext
    authorizedContext = null
    previous?.invalidate()
  }

  private fun checkLockGeneration(expectedGeneration: Long) {
    if (lockGeneration.load() != expectedGeneration) throw WalletVaultException.Cancelled()
  }

  private suspend fun authorize(
    prompt: VaultPrompt,
    force: Boolean,
    expectedGeneration: Long,
  ): LAContext = authMutex.withLock {
    checkLockGeneration(expectedGeneration)
    if (!force) {
      authorizedContext?.let { cached ->
        checkLockGeneration(expectedGeneration)
        return@withLock cached
      }
    }
    invalidateCachedContext()
    val context = authorizeWithDevice(prompt)
    if (lockGeneration.load() != expectedGeneration) {
      context.invalidate()
      throw WalletVaultException.Cancelled()
    }
    context.interactionNotAllowed = true
    authorizedContext = context
    context
  }

  private suspend fun authorizeWithDevice(prompt: VaultPrompt): LAContext =
    suspendCancellableCoroutine { continuation ->
      val context = LAContext().apply { localizedCancelTitle = prompt.cancelLabel }
      continuation.invokeOnCancellation { context.invalidate() }
      val canEvaluate = memScoped {
        val error = alloc<ObjCObjectVar<platform.Foundation.NSError?>>()
        context.canEvaluatePolicy(LAPolicyDeviceOwnerAuthentication, error.ptr)
      }
      if (!canEvaluate) {
        if (continuation.isActive) {
          continuation.resumeWith(
            Result.failure(
              WalletVaultException.Unavailable("A device passcode must be configured"),
            ),
          )
        }
        return@suspendCancellableCoroutine
      }
      context.evaluatePolicy(
        LAPolicyDeviceOwnerAuthentication,
        "${prompt.title}\n${prompt.subtitle}",
      ) { success, _ ->
        if (!continuation.isActive) return@evaluatePolicy
        if (success) continuation.resume(context)
        else continuation.resumeWith(Result.failure(WalletVaultException.Cancelled()))
      }
    }

  private fun addOrUpdate(slot: WalletSecretSlot, secret: ByteArray, context: LAContext): Int =
    cfScoped { scope ->
      val serviceRef =
        scope.track(SERVICE.toCFString())
          ?: throw WalletVaultException.Unavailable("Keychain string encoding failed")
      val accountRef =
        scope.track(slot.storageKey.toCFString())
          ?: throw WalletVaultException.Unavailable("Keychain string encoding failed")
      val dataRef =
        scope.track(secret.toCFData())
          ?: throw WalletVaultException.Unavailable("Keychain data encoding failed")
      val accessControlRef = memScoped {
        val error = alloc<CFErrorRefVar>()
        val acl =
          SecAccessControlCreateWithFlags(
            kCFAllocatorDefault,
            kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
            kSecAccessControlUserPresence,
            error.ptr,
          )
        error.value?.let { scope.track(it) }
        scope.track(acl)
          ?: throw WalletVaultException.Unavailable("Keychain access control creation failed")
      }
      val addDict =
        scope.track(newCFDictionary())
          ?: throw WalletVaultException.Unavailable("Keychain dictionary creation failed")
      CFDictionaryAddValue(addDict, kSecClass, kSecClassGenericPassword)
      CFDictionaryAddValue(addDict, kSecAttrService, serviceRef)
      CFDictionaryAddValue(addDict, kSecAttrAccount, accountRef)
      CFDictionaryAddValue(addDict, kSecAttrAccessControl, accessControlRef)
      CFDictionaryAddValue(addDict, kSecValueData, dataRef)
      val addStatus = SecItemAdd(addDict, null)
      if (addStatus != errSecDuplicateItem) return@cfScoped addStatus

      val ctxRef =
        scope.track(CFBridgingRetain(context))
          ?: throw WalletVaultException.Unavailable("Keychain context bridging failed")
      val queryDict =
        scope.track(newCFDictionary())
          ?: throw WalletVaultException.Unavailable("Keychain dictionary creation failed")
      CFDictionaryAddValue(queryDict, kSecClass, kSecClassGenericPassword)
      CFDictionaryAddValue(queryDict, kSecAttrService, serviceRef)
      CFDictionaryAddValue(queryDict, kSecAttrAccount, accountRef)
      CFDictionaryAddValue(queryDict, kSecUseAuthenticationContext, ctxRef)

      val updateDict =
        scope.track(newCFDictionary())
          ?: throw WalletVaultException.Unavailable("Keychain dictionary creation failed")
      CFDictionaryAddValue(updateDict, kSecValueData, dataRef)
      SecItemUpdate(queryDict, updateDict)
    }

  private sealed interface ReadAttempt {
    data class Success(val bytes: ByteArray) : ReadAttempt

    data class AuthFailed(val status: Int) : ReadAttempt

    data class Error(val exception: Throwable) : ReadAttempt

    fun isRetryableAuthFailure(): Boolean = this is AuthFailed

    fun getOrThrow(): ByteArray =
      when (this) {
        is Success -> bytes
        is AuthFailed ->
          throw WalletVaultException.Unavailable("Keychain authorization is unavailable")
        is Error -> throw exception
      }
  }

  private fun readOnce(slot: WalletSecretSlot, context: LAContext): ReadAttempt =
    cfScoped { scope ->
      val serviceRef =
        scope.track(SERVICE.toCFString())
          ?: return@cfScoped ReadAttempt.Error(WalletVaultException.Corrupted())
      val accountRef =
        scope.track(slot.storageKey.toCFString())
          ?: return@cfScoped ReadAttempt.Error(WalletVaultException.Corrupted())
      val ctxRef =
        scope.track(CFBridgingRetain(context))
          ?: return@cfScoped ReadAttempt.Error(
            WalletVaultException.Unavailable("Keychain context bridging failed"),
          )
      val dict =
        scope.track(newCFDictionary())
          ?: return@cfScoped ReadAttempt.Error(
            WalletVaultException.Unavailable("Keychain dictionary creation failed"),
          )
      CFDictionaryAddValue(dict, kSecClass, kSecClassGenericPassword)
      CFDictionaryAddValue(dict, kSecAttrService, serviceRef)
      CFDictionaryAddValue(dict, kSecAttrAccount, accountRef)
      CFDictionaryAddValue(dict, kSecReturnData, kCFBooleanTrue)
      CFDictionaryAddValue(dict, kSecMatchLimit, kSecMatchLimitOne)
      CFDictionaryAddValue(dict, kSecUseAuthenticationContext, ctxRef)

      memScoped {
        val result = alloc<CFTypeRefVar>()
        when (val status = SecItemCopyMatching(dict, result.ptr)) {
          errSecSuccess -> {
            val cfData =
              scope.track(result.value)
                ?: return@memScoped ReadAttempt.Error(WalletVaultException.Corrupted())
            @Suppress("UNCHECKED_CAST") ReadAttempt.Success((cfData as CFDataRef).toByteArray())
          }
          errSecUserCanceled -> ReadAttempt.Error(WalletVaultException.Cancelled())
          errSecItemNotFound -> ReadAttempt.Error(WalletVaultException.Corrupted())
          errSecInteractionNotAllowed,
          errSecAuthFailed -> ReadAttempt.AuthFailed(status)
          else ->
            ReadAttempt.Error(WalletVaultException.Unavailable("Keychain read failed ($status)"))
        }
      }
    }

  private fun delete(slot: WalletSecretSlot) {
    cfScoped { scope ->
      val serviceRef = scope.track(SERVICE.toCFString()) ?: return@cfScoped
      val accountRef = scope.track(slot.storageKey.toCFString()) ?: return@cfScoped
      val dict = scope.track(newCFDictionary()) ?: return@cfScoped
      CFDictionaryAddValue(dict, kSecClass, kSecClassGenericPassword)
      CFDictionaryAddValue(dict, kSecAttrService, serviceRef)
      CFDictionaryAddValue(dict, kSecAttrAccount, accountRef)
      SecItemDelete(dict)
    }
  }

  private fun isAuthRetryable(status: Int): Boolean =
    status == errSecInteractionNotAllowed || status == errSecAuthFailed

  private class CfReleaseScope {
    private val refs = mutableListOf<CFTypeRef>()

    fun <T : CFTypeRef?> track(ref: T): T {
      if (ref != null) refs += ref
      return ref
    }

    fun releaseAll() {
      for (index in refs.lastIndex downTo 0) {
        CFRelease(refs[index])
      }
    }
  }

  private inline fun <T> cfScoped(block: (CfReleaseScope) -> T): T {
    val scope = CfReleaseScope()
    return try {
      block(scope)
    } finally {
      scope.releaseAll()
    }
  }

  private fun newCFDictionary() =
    CFDictionaryCreateMutable(
      kCFAllocatorDefault,
      0,
      kCFTypeDictionaryKeyCallBacks.ptr,
      kCFTypeDictionaryValueCallBacks.ptr,
    )

  private companion object {
    const val SERVICE = "xyz.mcxross.flare.wallet"
  }
}

internal fun ByteArray.toCFData(): CFDataRef? =
  if (isEmpty()) {
    CFDataCreate(kCFAllocatorDefault, null, 0)
  } else {
    usePinned { pinned ->
      CFDataCreate(kCFAllocatorDefault, pinned.addressOf(0).reinterpret(), size.toLong())
    }
  }

internal fun CFDataRef.toByteArray(): ByteArray {
  val length = CFDataGetLength(this).toInt()
  if (length == 0) return ByteArray(0)
  val result = ByteArray(length)
  result.usePinned { pinned ->
    val src = CFDataGetBytePtr(this)
    platform.posix.memcpy(pinned.addressOf(0), src, length.convert())
  }
  return result
}

private fun String.toCFString(): CFStringRef? =
  CFStringCreateWithCString(kCFAllocatorDefault, this, kCFStringEncodingUTF8)
