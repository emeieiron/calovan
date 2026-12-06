package com.calovan.app.feature.referrals

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.calovan.app.store.VenueStorageNamespace
import kotlinx.coroutines.flow.first
import org.koin.dsl.module

/** Public mutation intent only, scoped to an owner; never a record that a referral succeeded. */
interface ReferralIntentStore {
  suspend fun code(owner: String): String?

  suspend fun save(owner: String, code: String?)
}

fun referralStorageModule() = module {
  single<ReferralIntentStore> {
    PreferencesReferralIntentStore(
      storage = get(),
      namespace = getOrNull() ?: VenueStorageNamespace.LegacySingleVenue,
    )
  }
}

private class PreferencesReferralIntentStore(
  private val storage: DataStore<Preferences>,
  private val namespace: VenueStorageNamespace,
) : ReferralIntentStore {
  private fun key(owner: String) =
    stringPreferencesKey("${namespace.referralIntentKeyPrefix()}${owner.lowercase()}")

  override suspend fun code(owner: String): String? = storage.data.first()[key(owner)]

  override suspend fun save(owner: String, code: String?) {
    storage.edit { if (code == null) it.remove(key(owner)) else it[key(owner)] = code }
  }
}
