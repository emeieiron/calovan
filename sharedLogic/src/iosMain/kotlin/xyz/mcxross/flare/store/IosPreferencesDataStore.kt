package xyz.mcxross.flare.store

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSUserDomainMask

private val dataStoresLock = NSRecursiveLock()
private val dataStores = mutableMapOf<String, DataStore<Preferences>>()

@OptIn(ExperimentalForeignApi::class)
fun iosPreferencesDataStore(
  namespace: VenueStorageNamespace = VenueStorageNamespace.LegacySingleVenue,
): DataStore<Preferences> {
  val directory =
    requireNotNull(
      NSFileManager.defaultManager
        .URLForDirectory(
          directory = NSApplicationSupportDirectory,
          inDomain = NSUserDomainMask,
          appropriateForURL = null,
          create = true,
          error = null,
        )
        ?.path,
    ) {
      "Application Support directory is unavailable"
    }
  val path = "$directory/${namespace.preferencesFileName}"
  dataStoresLock.lock()
  return try {
    dataStores.getOrPut(path) { createPreferencesDataStore { path } }
  } finally {
    dataStoresLock.unlock()
  }
}

@OptIn(ExperimentalForeignApi::class)
fun iosAppPreferencesDataStore(): DataStore<Preferences> {
  val directory =
    requireNotNull(
      NSFileManager.defaultManager
        .URLForDirectory(
          directory = NSApplicationSupportDirectory,
          inDomain = NSUserDomainMask,
          appropriateForURL = null,
          create = true,
          error = null,
        )
        ?.path,
    ) {
      "Application Support directory is unavailable"
    }
  val path = "$directory/$AppStatePreferencesFileName"
  dataStoresLock.lock()
  return try {
    dataStores.getOrPut(path) { createPreferencesDataStore { path } }
  } finally {
    dataStoresLock.unlock()
  }
}
