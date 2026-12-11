package com.hereliesaz.barcodencrypt.data

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers

/**
 * Version 1. There is no migration history and no v6 compatibility: this is a fresh schema, and
 * its JSON is exported to `shared/schemas` so later versions can be diffed and migrated.
 */
@Database(
    entities = [ContactEntity::class, BarcodeEntity::class, SessionEntity::class, OpenedMessageEntity::class],
    version = 1,
    exportSchema = true,
)
@TypeConverters(KeyTypeConverter::class)
@ConstructedBy(AppDatabaseConstructor::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun contacts(): ContactDao
    abstract fun barcodes(): BarcodeDao
    abstract fun sessions(): SessionDao
    abstract fun openedMessages(): OpenedMessageDao
}

// Room generates the actual on each target.
@Suppress("KotlinNoActualForExpect", "NO_ACTUAL_FOR_EXPECT")
expect object AppDatabaseConstructor : RoomDatabaseConstructor<AppDatabase> {
    override fun initialize(): AppDatabase
}

class KeyTypeConverter {
    @TypeConverter
    fun toName(type: KeyType): String = type.name

    @TypeConverter
    fun fromName(name: String): KeyType = KeyType.valueOf(name)
}

/** Applies what every platform shares: the bundled SQLite driver, so behaviour is the same everywhere. */
fun RoomDatabase.Builder<AppDatabase>.configured(): AppDatabase =
    setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .build()
