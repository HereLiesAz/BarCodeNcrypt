package com.hereliesaz.barcodencrypt.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ContactDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(contact: ContactEntity)

    @Query("UPDATE contacts SET name = :name WHERE id = :id")
    suspend fun rename(id: String, name: String): Int

    /** Cascades to the contact's barcodes and sessions. */
    @Query("DELETE FROM contacts WHERE id = :id")
    suspend fun delete(id: String): Int

    @Query("SELECT * FROM contacts WHERE id = :id")
    suspend fun get(id: String): ContactEntity?

    @Query("SELECT * FROM contacts ORDER BY name COLLATE NOCASE, createdAt")
    suspend fun all(): List<ContactEntity>

    @Query("SELECT * FROM contacts ORDER BY name COLLATE NOCASE, createdAt")
    fun observeAll(): Flow<List<ContactEntity>>
}

@Dao
interface BarcodeDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(barcode: BarcodeEntity): Long

    @Query("UPDATE barcodes SET label = :label WHERE id = :id")
    suspend fun relabel(id: Long, label: String): Int

    @Query("DELETE FROM barcodes WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("SELECT * FROM barcodes WHERE id = :id")
    suspend fun get(id: Long): BarcodeEntity?

    @Query("SELECT * FROM barcodes WHERE contactId = :contactId ORDER BY createdAt, id")
    suspend fun forContact(contactId: String): List<BarcodeEntity>

    @Query("SELECT * FROM barcodes WHERE contactId = :contactId ORDER BY createdAt, id")
    fun observeForContact(contactId: String): Flow<List<BarcodeEntity>>

    @Query("SELECT * FROM barcodes ORDER BY createdAt, id")
    fun observeAll(): Flow<List<BarcodeEntity>>

    @Query("SELECT COUNT(*) FROM barcodes")
    suspend fun count(): Int
}

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions WHERE contactId = :contactId")
    suspend fun forContact(contactId: String): List<SessionEntity>

    /** Replaces the row for the same (contactId, sessionId) through the unique index. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(session: SessionEntity): Long

    @Query("DELETE FROM sessions WHERE contactId = :contactId AND sessionId = :sessionId")
    suspend fun delete(contactId: String, sessionId: ByteArray): Int

    @Query("SELECT COUNT(*) FROM sessions")
    suspend fun count(): Int
}

@Dao
interface OpenedMessageDao {
    @Query("SELECT * FROM opened_messages WHERE messageId = :messageId")
    suspend fun get(messageId: String): OpenedMessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(message: OpenedMessageEntity)

    @Query("DELETE FROM opened_messages WHERE messageId = :messageId")
    suspend fun delete(messageId: String): Int

    /** Deletes every message whose expiry is before [now]. Returns how many were removed. */
    @Query("DELETE FROM opened_messages WHERE expiresAt IS NOT NULL AND expiresAt < :now")
    suspend fun purgeExpired(now: Long): Int

    @Query("SELECT COUNT(*) FROM opened_messages")
    suspend fun count(): Int
}
