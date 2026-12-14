package com.hereliesaz.barcodencrypt.`data`

import androidx.room.RoomDatabaseConstructor

public actual object AppDatabaseConstructor : RoomDatabaseConstructor<AppDatabase> {
  actual override fun initialize(): AppDatabase = com.hereliesaz.barcodencrypt.`data`.AppDatabase_Impl()
}
