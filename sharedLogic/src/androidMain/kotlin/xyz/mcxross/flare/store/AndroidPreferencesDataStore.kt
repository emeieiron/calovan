package xyz.mcxross.flare.store

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences

private val dataStoresLock = Any()
private val dataStores = mutableMapOf<String, DataStore<Preferences>>()

fun androidPreferencesDataStore(
  context: Context,
  namespace: VenueStorageNamespace = VenueStorageNamespace.LegacySingleVenue,
): DataStore<Preferences> {
  val path = context.applicationContext.filesDir.resolve(namespace.preferencesFileName).absolutePath
  return synchronized(dataStoresLock) {
    dataStores.getOrPut(path) { createPreferencesDataStore { path } }
  }
}

fun androidAppPreferencesDataStore(context: Context): DataStore<Preferences> {
  val path = context.applicationContext.filesDir.resolve(AppStatePreferencesFileName).absolutePath
  return synchronized(dataStoresLock) {
    dataStores.getOrPut(path) { createPreferencesDataStore { path } }
  }
}
