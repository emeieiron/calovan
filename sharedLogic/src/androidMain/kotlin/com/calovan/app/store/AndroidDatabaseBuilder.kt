package com.calovan.app.store

import android.content.Context
import androidx.room3.Room
import androidx.room3.RoomDatabase

fun androidDatabaseBuilder(
  context: Context,
  namespace: VenueStorageNamespace,
): RoomDatabase.Builder<CalovanDatabase> =
  Room.databaseBuilder<CalovanDatabase>(
    context = context.applicationContext,
    name = namespace.databaseName,
  )
