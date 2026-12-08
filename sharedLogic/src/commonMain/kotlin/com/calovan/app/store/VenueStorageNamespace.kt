package com.calovan.app.store

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.room3.RoomDatabase
import com.calovan.app.security.WalletSecretSlot
import com.calovan.app.venue.Venue

/**
 * Isolates database files, DataStore files, wallet vault slots, and referral intent keys per venue.
 * [LegacySingleVenue] keeps the paths and keys the earlier single-venue apps used.
 */
sealed interface VenueStorageNamespace {
  val databaseName: String
  val preferencesFileName: String

  fun secretSlot(slot: WalletSecretSlot): WalletSecretSlot

  fun referralIntentKeyPrefix(): String

  data object LegacySingleVenue : VenueStorageNamespace {
    override val databaseName: String = "flare.db"
    override val preferencesFileName: String = PreferencesFileName

    override fun secretSlot(slot: WalletSecretSlot): WalletSecretSlot = slot

    override fun referralIntentKeyPrefix(): String = "decibel_referral_intent_"
  }

  data class Namespaced(val venueId: String) : VenueStorageNamespace {
    init {
      require(VENUE_ID_PATTERN.matches(venueId)) { "Invalid venue id: '$venueId'" }
    }

    override val databaseName: String = "flare_$venueId.db"
    override val preferencesFileName: String = "flare_$venueId.preferences_pb"

    override fun secretSlot(slot: WalletSecretSlot): WalletSecretSlot =
      WalletSecretSlot("venue_${venueId}_${slot.storageKey}")

    override fun referralIntentKeyPrefix(): String = "venue_${venueId}_referral_intent_"

    private companion object {
      val VENUE_ID_PATTERN = Regex("^[a-z0-9-]+$")
    }
  }
}

data class VenueStorage(
  val databaseBuilder: RoomDatabase.Builder<CalovanDatabase>? = null,
  val preferences: DataStore<Preferences>,
  val namespace: VenueStorageNamespace,
  val databaseOverride: CalovanDatabase? = null,
)

fun interface VenueStorageProvider {
  fun storageFor(venue: Venue, namespace: VenueStorageNamespace): VenueStorage
}
