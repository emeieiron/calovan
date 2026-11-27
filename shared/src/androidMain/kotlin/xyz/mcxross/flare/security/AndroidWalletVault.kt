package xyz.mcxross.flare.security

import android.content.Context
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import java.security.GeneralSecurityException
import java.security.InvalidAlgorithmParameterException
import java.security.KeyStore
import java.security.ProviderException
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Hardware-backed envelope vault that outlives any single activity; each activity [attach]es itself
 * and prompts display over whichever one is resumed.
 *
 * A random 256-bit AES-GCM Data Encryption Key (DEK) is wrapped in the Android Keystore under a Key
 * Encryption Key (KEK) requiring `BiometricPrompt.CryptoObject` authentication on API 30+ (and
 * short-lived auth on API 24–29). The unwrapped DEK stays in RAM only for the current foreground
 * visit and is zeroed immediately on [lock].
 */
class AndroidWalletVault(
  context: Context,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) : WalletVault {
  private val appContext = context.applicationContext
  private val host = ResumedHost<FragmentActivity>()
  private val preferences by lazy {
    appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
  }
  private val mutex = Mutex()
  private val lockGeneration = AtomicLong(0L)
  private val random = SecureRandom()

  @Volatile private var sessionDek: ByteArray? = null
  @Volatile private var legacyAuthorizedUntilElapsedMs: Long = 0L

  fun attach(activity: FragmentActivity) = host.attach(activity, activity)

  override suspend fun authenticate(prompt: VaultPrompt) {
    mutex.withLock {
      withContext(ioDispatcher) {
        val dek =
          ensureDek(
            prompt = prompt,
            forceFresh = prompt.requireFreshAuthorization,
            createIfMissing = !hasWrappedDek(),
          )
        dek.fill(0)
      }
    }
  }

  override suspend fun store(slot: WalletSecretSlot, secret: ByteArray, prompt: VaultPrompt) {
    mutex.withLock {
      withContext(ioDispatcher) {
        val dek =
          ensureDek(
            prompt = prompt,
            forceFresh = prompt.requireFreshAuthorization,
            createIfMissing = !hasWrappedDek(),
          )
        try {
          val iv = ByteArray(GCM_IV_BYTES).also(random::nextBytes)
          val ciphertext = softwareGcm(Cipher.ENCRYPT_MODE, dek, iv, secret)
          try {
            val committed =
              preferences
                .edit()
                .putString(ivKey(slot), Base64.encodeToString(iv, Base64.NO_WRAP))
                .putString(dataKey(slot), Base64.encodeToString(ciphertext, Base64.NO_WRAP))
                .commit()
            check(committed) { "Unable to persist encrypted wallet material" }
          } finally {
            iv.fill(0)
            ciphertext.fill(0)
          }
        } finally {
          dek.fill(0)
        }
      }
    }
  }

  override suspend fun read(slot: WalletSecretSlot, prompt: VaultPrompt): ByteArray {
    return mutex.withLock {
      withContext(ioDispatcher) {
        val iv =
          preferences.getString(ivKey(slot), null)?.let(::decode)
            ?: throw WalletVaultException.Corrupted()
        val ciphertext =
          preferences.getString(dataKey(slot), null)?.let(::decode)
            ?: run {
              iv.fill(0)
              throw WalletVaultException.Corrupted()
            }
        val dek =
          try {
            ensureDek(
              prompt = prompt,
              forceFresh = prompt.requireFreshAuthorization,
              createIfMissing = false,
            )
          } catch (error: Throwable) {
            iv.fill(0)
            ciphertext.fill(0)
            throw error
          }
        try {
          softwareGcm(Cipher.DECRYPT_MODE, dek, iv, ciphertext)
        } catch (error: AEADBadTagException) {
          throw WalletVaultException.Corrupted(error)
        } catch (error: GeneralSecurityException) {
          throw WalletVaultException.Corrupted(error)
        } finally {
          iv.fill(0)
          ciphertext.fill(0)
          dek.fill(0)
        }
      }
    }
  }

  override suspend fun remove(slot: WalletSecretSlot, prompt: VaultPrompt) {
    mutex.withLock {
      withContext(ioDispatcher) {
        val dek =
          ensureDek(
            prompt = prompt,
            forceFresh = prompt.requireFreshAuthorization,
            createIfMissing = !hasWrappedDek(),
          )
        dek.fill(0)
        val committed = preferences.edit().remove(ivKey(slot)).remove(dataKey(slot)).commit()
        check(committed) { "Unable to remove encrypted wallet material" }
      }
    }
  }

  override fun lock() {
    lockGeneration.incrementAndGet()
    legacyAuthorizedUntilElapsedMs = 0L
    clearSessionDek()
  }

  private suspend fun ensureDek(
    prompt: VaultPrompt,
    forceFresh: Boolean,
    createIfMissing: Boolean,
  ): ByteArray {
    val startGeneration = lockGeneration.get()
    if (!forceFresh) {
      readCachedDek(startGeneration)?.let {
        return it
      }
    }
    if (!hasWrappedDek()) {
      if (!createIfMissing) throw WalletVaultException.Corrupted()
      return createAndWrapDek(prompt, startGeneration)
    }
    val dekIv =
      preferences.getString(DEK_IV_KEY, null)?.let(::decode)
        ?: throw WalletVaultException.Corrupted()
    val dekCiphertext =
      preferences.getString(DEK_DATA_KEY, null)?.let(::decode)
        ?: run {
          dekIv.fill(0)
          throw WalletVaultException.Corrupted()
        }
    return try {
      val kek = existingKek() ?: throw WalletVaultException.Corrupted()
      val dek = unwrapDekWithKek(kek, dekIv, dekCiphertext, prompt)
      if (dek.size != DEK_BYTES) {
        dek.fill(0)
        throw WalletVaultException.Corrupted()
      }
      if (!cacheDekIfCurrent(dek, startGeneration)) {
        dek.fill(0)
        throw WalletVaultException.Cancelled()
      }
      dek
    } catch (error: KeyPermanentlyInvalidatedException) {
      throw WalletVaultException.Corrupted(error)
    } catch (error: AEADBadTagException) {
      throw WalletVaultException.Corrupted(error)
    } finally {
      dekIv.fill(0)
      dekCiphertext.fill(0)
    }
  }

  private suspend fun createAndWrapDek(prompt: VaultPrompt, startGeneration: Long): ByteArray {
    val newDek = ByteArray(DEK_BYTES).also(random::nextBytes)
    return try {
      val wrapped =
        try {
          val kek = getOrCreateKek()
          wrapDekWithKek(kek, newDek, prompt)
        } catch (_: KeyPermanentlyInvalidatedException) {
          // Safe to reset an orphaned Keystore entry because no wrapped DEK existed.
          deleteKek()
          wrapDekWithKek(createFreshKek(), newDek, prompt)
        }
      val (iv, ciphertext) = wrapped
      try {
        if (lockGeneration.get() != startGeneration) {
          throw WalletVaultException.Cancelled()
        }
        val committed =
          preferences
            .edit()
            .putString(DEK_IV_KEY, Base64.encodeToString(iv, Base64.NO_WRAP))
            .putString(DEK_DATA_KEY, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
            .commit()
        check(committed) { "Unable to persist wrapped wallet key" }
      } finally {
        iv.fill(0)
        ciphertext.fill(0)
      }
      if (!cacheDekIfCurrent(newDek, startGeneration)) {
        throw WalletVaultException.Cancelled()
      }
      newDek
    } catch (error: Throwable) {
      newDek.fill(0)
      throw error
    }
  }

  private suspend fun wrapDekWithKek(
    kek: SecretKey,
    dek: ByteArray,
    prompt: VaultPrompt,
  ): Pair<ByteArray, ByteArray> {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      return runWithCryptoPrompt(
        prompt = prompt,
        initCipher = {
          Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, kek) }
        },
        onCipher = { authedCipher ->
          val ciphertext = authedCipher.doFinal(dek)
          authedCipher.iv.copyOf() to ciphertext
        },
      )
    }
    authorizeLegacy(prompt, force = true)
    return try {
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.ENCRYPT_MODE, kek)
      cipher.iv.copyOf() to cipher.doFinal(dek)
    } catch (_: UserNotAuthenticatedException) {
      throw WalletVaultException.Cancelled()
    }
  }

  private suspend fun unwrapDekWithKek(
    kek: SecretKey,
    iv: ByteArray,
    ciphertext: ByteArray,
    prompt: VaultPrompt,
  ): ByteArray {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      return runWithCryptoPrompt(
        prompt = prompt,
        initCipher = {
          Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, kek, GCMParameterSpec(TAG_LENGTH_BITS, iv))
          }
        },
        onCipher = { authedCipher -> authedCipher.doFinal(ciphertext) },
      )
    }
    authorizeLegacy(prompt, force = prompt.requireFreshAuthorization)
    return try {
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, kek, GCMParameterSpec(TAG_LENGTH_BITS, iv))
      cipher.doFinal(ciphertext)
    } catch (_: UserNotAuthenticatedException) {
      throw WalletVaultException.Cancelled()
    }
  }

  private suspend fun <T> runWithCryptoPrompt(
    prompt: VaultPrompt,
    initCipher: () -> Cipher,
    onCipher: (Cipher) -> T,
  ): T {
    val authenticators = promptAuthenticators()
    ensureCanAuthenticate(authenticators)
    val cipher =
      try {
        initCipher()
      } catch (_: UserNotAuthenticatedException) {
        throw WalletVaultException.Cancelled()
      }
    val authedCipher =
      withContext(mainDispatcher) {
        val activity = awaitResumedActivity()
        suspendCancellableCoroutine { continuation ->
          val callback =
            object : BiometricPrompt.AuthenticationCallback() {
              override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                val authenticated = result.cryptoObject?.cipher
                if (!continuation.isActive) return
                if (authenticated != null) continuation.resume(authenticated)
                else {
                  continuation.resumeWith(
                    Result.failure(
                      WalletVaultException.Unavailable(
                        "Hardware-backed cryptographic verification did not return a cipher",
                      ),
                    ),
                  )
                }
              }

              override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (!continuation.isActive) return
                continuation.resumeWith(Result.failure(mapAuthError(errorCode, errString)))
              }
            }
          val biometricPrompt =
            BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
          continuation.invokeOnCancellation {
            cancelPromptOnMain(activity, biometricPrompt)
          }
          val info =
            BiometricPrompt.PromptInfo.Builder()
              .setTitle(prompt.title)
              .setSubtitle(prompt.subtitle)
              .setAllowedAuthenticators(authenticators)
              .build()
          biometricPrompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
        }
      }
    return try {
      onCipher(authedCipher)
    } catch (_: UserNotAuthenticatedException) {
      // Work around API 30 OEM quirk where PIN-fallback auth occasionally succeeds without
      // unlocking
      // the zero-timeout biometric+credential key.
      if (Build.VERSION.SDK_INT == Build.VERSION_CODES.R) {
        throw WalletVaultException.Unavailable(
          "Device verification could not unlock the key. Try using biometrics.",
        )
      }
      throw WalletVaultException.Cancelled()
    }
  }

  private suspend fun authorizeLegacy(prompt: VaultPrompt, force: Boolean) {
    if (!force && SystemClock.elapsedRealtime() < legacyAuthorizedUntilElapsedMs) return
    val authenticators = promptAuthenticators()
    ensureCanAuthenticate(authenticators)
    withContext(mainDispatcher) {
      val activity = awaitResumedActivity()
      suspendCancellableCoroutine { continuation ->
        val callback =
          object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
              legacyAuthorizedUntilElapsedMs =
                SystemClock.elapsedRealtime() + LEGACY_VALIDITY_SECONDS * 1_000L
              if (continuation.isActive) continuation.resume(Unit)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
              if (continuation.isActive) {
                continuation.resumeWith(Result.failure(mapAuthError(errorCode, errString)))
              }
            }
          }
        val biometricPrompt =
          BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
        continuation.invokeOnCancellation {
          cancelPromptOnMain(activity, biometricPrompt)
        }
        val info =
          BiometricPrompt.PromptInfo.Builder()
            .setTitle(prompt.title)
            .setSubtitle(prompt.subtitle)
            .setAllowedAuthenticators(authenticators)
            .build()
        biometricPrompt.authenticate(info)
      }
    }
  }

  private suspend fun awaitResumedActivity(): FragmentActivity {
    val activity = host.await()
    if (
      activity.supportFragmentManager.isStateSaved ||
        !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
    ) {
      throw WalletVaultException.Cancelled()
    }
    return activity
  }

  private fun cancelPromptOnMain(activity: FragmentActivity, prompt: BiometricPrompt) {
    if (Looper.myLooper() == Looper.getMainLooper()) {
      prompt.cancelAuthentication()
    } else {
      ContextCompat.getMainExecutor(activity).execute { prompt.cancelAuthentication() }
    }
  }

  private fun promptAuthenticators(): Int =
    when {
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
          BiometricManager.Authenticators.DEVICE_CREDENTIAL
      // androidx.biometric:1.1.0 rejects BIOMETRIC_STRONG | DEVICE_CREDENTIAL on API 28-29.
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ->
        BiometricManager.Authenticators.BIOMETRIC_WEAK or
          BiometricManager.Authenticators.DEVICE_CREDENTIAL
      else ->
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
          BiometricManager.Authenticators.DEVICE_CREDENTIAL
    }

  private fun ensureCanAuthenticate(authenticators: Int) {
    if (
      BiometricManager.from(appContext).canAuthenticate(authenticators) !=
        BiometricManager.BIOMETRIC_SUCCESS
    ) {
      throw WalletVaultException.Unavailable(
        "A secure screen lock or strong biometric must be configured before storing a wallet",
      )
    }
  }

  private fun mapAuthError(errorCode: Int, errString: CharSequence): WalletVaultException =
    if (
      errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
        errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
        errorCode == BiometricPrompt.ERROR_CANCELED
    ) {
      WalletVaultException.Cancelled()
    } else {
      WalletVaultException.Unavailable(errString.toString())
    }

  private fun hasWrappedDek(): Boolean =
    preferences.contains(DEK_IV_KEY) && preferences.contains(DEK_DATA_KEY)

  private fun existingKek(): SecretKey? {
    val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
  }

  private fun getOrCreateKek(): SecretKey = existingKek() ?: createFreshKek()

  private fun deleteKek() {
    val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
  }

  private fun createFreshKek(): SecretKey {
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      return try {
        generator.init(
          buildKekSpec(
            timeoutSeconds = 0,
            authTypes = KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
          ),
        )
        generator.generateKey()
      } catch (error: Exception) {
        if (
          error !is InvalidAlgorithmParameterException &&
            error !is IllegalStateException &&
            error !is ProviderException
        ) {
          throw error
        }
        generator.init(
          buildKekSpec(timeoutSeconds = 0, authTypes = KeyProperties.AUTH_DEVICE_CREDENTIAL),
        )
        generator.generateKey()
      }
    }
    generator.init(buildKekSpec(timeoutSeconds = LEGACY_VALIDITY_SECONDS, authTypes = 0))
    return generator.generateKey()
  }

  private fun buildKekSpec(timeoutSeconds: Int, authTypes: Int): KeyGenParameterSpec {
    val builder =
      KeyGenParameterSpec.Builder(
          KEY_ALIAS,
          KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setRandomizedEncryptionRequired(true)
        .setUserAuthenticationRequired(true)
        .setInvalidatedByBiometricEnrollment(false)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      builder.setUserAuthenticationParameters(timeoutSeconds, authTypes)
    } else {
      @Suppress("DEPRECATION") builder.setUserAuthenticationValidityDurationSeconds(timeoutSeconds)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) builder.setUnlockedDeviceRequired(true)
    return builder.build()
  }

  @Synchronized
  private fun readCachedDek(expectedGeneration: Long): ByteArray? {
    if (lockGeneration.get() != expectedGeneration) return null
    return sessionDek?.copyOf()
  }

  @Synchronized
  private fun cacheDekIfCurrent(dek: ByteArray, expectedGeneration: Long): Boolean {
    if (lockGeneration.get() != expectedGeneration) return false
    sessionDek?.fill(0)
    sessionDek = dek.copyOf()
    return true
  }

  @Synchronized
  private fun clearSessionDek() {
    sessionDek?.fill(0)
    sessionDek = null
  }

  private fun softwareGcm(
    mode: Int,
    dek: ByteArray,
    iv: ByteArray,
    input: ByteArray,
  ): ByteArray {
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(
      mode,
      SecretKeySpec(dek, KeyProperties.KEY_ALGORITHM_AES),
      GCMParameterSpec(TAG_LENGTH_BITS, iv),
    )
    return cipher.doFinal(input)
  }

  private fun decode(value: String): ByteArray = Base64.decode(value, Base64.NO_WRAP)

  private fun ivKey(slot: WalletSecretSlot) = "${slot.storageKey}_iv"

  private fun dataKey(slot: WalletSecretSlot) = "${slot.storageKey}_ciphertext"

  private companion object {
    const val KEYSTORE = "AndroidKeyStore"
    const val KEY_ALIAS = "flare_wallet_wrapping_key"
    const val PREFERENCES_NAME = "flare_wallet_vault"
    const val DEK_IV_KEY = "_dek_iv"
    const val DEK_DATA_KEY = "_dek_ciphertext"
    const val DEK_BYTES = 32
    const val GCM_IV_BYTES = 12
    const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val TAG_LENGTH_BITS = 128
    const val LEGACY_VALIDITY_SECONDS = 15
  }
}
