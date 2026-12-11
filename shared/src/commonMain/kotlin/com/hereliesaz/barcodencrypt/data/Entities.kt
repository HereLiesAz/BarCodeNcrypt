package com.hereliesaz.barcodencrypt.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** What a barcode is for. Stored by name, so reordering the enum is safe. */
enum class KeyType { PRODUCT_CODE, QR, CUSTOM }

/** A person the user talks to: just a name the user typed. */
@Entity(tableName = "contacts")
data class ContactEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAt: Long,
)

/**
 * A barcode two people share. The value is sealed; the password is never stored. [sealedValue] is
 * bound to the contact id, so it cannot be moved to another contact.
 */
@Entity(
    tableName = "barcodes",
    foreignKeys = [
        ForeignKey(
            entity = ContactEntity::class,
            parentColumns = ["id"],
            childColumns = ["contactId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("contactId")],
)
class BarcodeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val contactId: String,
    val label: String,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val sealedValue: ByteArray,
    val keyType: KeyType,
    val createdAt: Long,
)

/** One ratchet session with a contact. [sealedState] is a sealed `StateCodec` blob. */
@Entity(
    tableName = "sessions",
    foreignKeys = [
        ForeignKey(
            entity = ContactEntity::class,
            parentColumns = ["id"],
            childColumns = ["contactId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["contactId", "sessionId"], unique = true)],
)
class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val contactId: String,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val sessionId: ByteArray,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val sealedState: ByteArray,
    val updatedAt: Long,
)

/**
 * A message that was opened once and is kept, sealed, until it expires or runs out of opens.
 *
 * The contact is a foreign key with cascade: deleting a contact deletes the decrypted messages
 * that were opened for it, so no plaintext outlives the contact it belongs to.
 *
 * The open counter is not a column: it lives inside [sealedPlaintext], and the other fields are
 * bound to it as associated data, so editing any column of a row makes it unreadable (see
 * `RoomOpenedMessageStore`).
 */
@Entity(
    tableName = "opened_messages",
    foreignKeys = [
        ForeignKey(
            entity = ContactEntity::class,
            parentColumns = ["id"],
            childColumns = ["contactId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("expiresAt"), Index("contactId")],
)
class OpenedMessageEntity(
    /** Hex of the message id. */
    @PrimaryKey val messageId: String,
    /** `opens(4) || plaintext`, sealed with the other columns as associated data. */
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val sealedPlaintext: ByteArray,
    val openCountMax: Int?,
    val expiresAt: Long?,
    /** The local contact handle the message was opened for. */
    val contactId: String,
    /** Hash of the exact token, so a re-open must present the same token. Not secret. */
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val proof: ByteArray,
)
