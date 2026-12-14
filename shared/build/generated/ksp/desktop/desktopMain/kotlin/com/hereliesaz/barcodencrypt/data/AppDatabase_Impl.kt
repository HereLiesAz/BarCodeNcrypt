package com.hereliesaz.barcodencrypt.`data`

import androidx.room.InvalidationTracker
import androidx.room.RoomOpenDelegate
import androidx.room.migration.AutoMigrationSpec
import androidx.room.migration.Migration
import androidx.room.util.TableInfo
import androidx.room.util.TableInfo.Companion.read
import androidx.room.util.dropFtsSyncTriggers
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import javax.`annotation`.processing.Generated
import kotlin.Lazy
import kotlin.String
import kotlin.Suppress
import kotlin.collections.List
import kotlin.collections.Map
import kotlin.collections.MutableList
import kotlin.collections.MutableMap
import kotlin.collections.MutableSet
import kotlin.collections.Set
import kotlin.collections.mutableListOf
import kotlin.collections.mutableMapOf
import kotlin.collections.mutableSetOf
import kotlin.reflect.KClass

@Generated(value = ["androidx.room.RoomProcessor"])
@Suppress(names = ["UNCHECKED_CAST", "DEPRECATION", "REDUNDANT_PROJECTION", "REMOVAL"])
public class AppDatabase_Impl : AppDatabase() {
  private val _contactDao: Lazy<ContactDao> = lazy {
    ContactDao_Impl(this)
  }

  private val _barcodeDao: Lazy<BarcodeDao> = lazy {
    BarcodeDao_Impl(this)
  }

  private val _sessionDao: Lazy<SessionDao> = lazy {
    SessionDao_Impl(this)
  }

  private val _openedMessageDao: Lazy<OpenedMessageDao> = lazy {
    OpenedMessageDao_Impl(this)
  }

  protected override fun createOpenDelegate(): RoomOpenDelegate {
    val _openDelegate: RoomOpenDelegate = object : RoomOpenDelegate(1, "6be11ed7f5e03493b899722324df41e7", "d503c1e16d6ac7bff9967b6303bb93f8") {
      public override fun createAllTables(connection: SQLiteConnection) {
        connection.execSQL("CREATE TABLE IF NOT EXISTS `contacts` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        connection.execSQL("CREATE TABLE IF NOT EXISTS `barcodes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `contactId` TEXT NOT NULL, `label` TEXT NOT NULL, `sealedValue` BLOB NOT NULL, `keyType` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`contactId`) REFERENCES `contacts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_barcodes_contactId` ON `barcodes` (`contactId`)")
        connection.execSQL("CREATE TABLE IF NOT EXISTS `sessions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `contactId` TEXT NOT NULL, `sessionId` BLOB NOT NULL, `sealedState` BLOB NOT NULL, `updatedAt` INTEGER NOT NULL, FOREIGN KEY(`contactId`) REFERENCES `contacts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
        connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_sessions_contactId_sessionId` ON `sessions` (`contactId`, `sessionId`)")
        connection.execSQL("CREATE TABLE IF NOT EXISTS `opened_messages` (`messageId` TEXT NOT NULL, `sealedPlaintext` BLOB NOT NULL, `openCountMax` INTEGER, `expiresAt` INTEGER, `contactId` TEXT NOT NULL, `proof` BLOB NOT NULL, PRIMARY KEY(`messageId`), FOREIGN KEY(`contactId`) REFERENCES `contacts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_opened_messages_expiresAt` ON `opened_messages` (`expiresAt`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_opened_messages_contactId` ON `opened_messages` (`contactId`)")
        connection.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
        connection.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '6be11ed7f5e03493b899722324df41e7')")
      }

      public override fun dropAllTables(connection: SQLiteConnection) {
        connection.execSQL("DROP TABLE IF EXISTS `contacts`")
        connection.execSQL("DROP TABLE IF EXISTS `barcodes`")
        connection.execSQL("DROP TABLE IF EXISTS `sessions`")
        connection.execSQL("DROP TABLE IF EXISTS `opened_messages`")
      }

      public override fun onCreate(connection: SQLiteConnection) {
      }

      public override fun onOpen(connection: SQLiteConnection) {
        connection.execSQL("PRAGMA foreign_keys = ON")
        internalInitInvalidationTracker(connection)
      }

      public override fun onPreMigrate(connection: SQLiteConnection) {
        dropFtsSyncTriggers(connection)
      }

      public override fun onPostMigrate(connection: SQLiteConnection) {
      }

      public override fun onValidateSchema(connection: SQLiteConnection): RoomOpenDelegate.ValidationResult {
        val _columnsContacts: MutableMap<String, TableInfo.Column> = mutableMapOf()
        _columnsContacts.put("id", TableInfo.Column("id", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY))
        _columnsContacts.put("name", TableInfo.Column("name", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY))
        _columnsContacts.put("createdAt", TableInfo.Column("createdAt", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY))
        val _foreignKeysContacts: MutableSet<TableInfo.ForeignKey> = mutableSetOf()
        val _indicesContacts: MutableSet<TableInfo.Index> = mutableSetOf()
        val _infoContacts: TableInfo = TableInfo("contacts", _columnsContacts, _foreignKeysContacts, _indicesContacts)
        val _existingContacts: TableInfo = read(connection, "contacts")
        if (!_infoContacts.equals(_existingContacts)) {
          return RoomOpenDelegate.ValidationResult(false, """
              |contacts(com.hereliesaz.barcodencrypt.data.ContactEntity).
              | Expected:
              |""".trimMargin() + _infoContacts + """
              |
              | Found:
              |""".trimMargin() + _existingContacts)
        }
        val _columnsBarcodes: MutableMap<String, TableInfo.Column> = mutableMapOf()
        _columnsBarcodes.put("id", TableInfo.Column("id", "INTEGER", true, 1, null, TableInfo.CREATED_FROM_ENTITY))
        _columnsBarcodes.put("contactId", TableInfo.Column("contactId", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY))
        _columnsBarcodes.put("label", TableInfo.Column("label", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY))
        _columnsBarcodes.put("sealedValue", TableInfo.Column("sealedValue", "BLOB", true, 0, null, TableInfo.CREATED_FROM_ENTITY))
        _columnsBarcodes.put("keyType", TableInfo.Column("keyType", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY))
        _columnsBarcodes.put("createdAt", TableInfo.Column("createdAt", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY))
        val _foreignKeysBarcodes: MutableSet<TableInfo.ForeignKey> = mutableSetOf()
        _foreignKeysBarcodes.add(TableInfo.ForeignKey("contacts", "CASCADE", "NO ACTION", listOf("contactId"), listOf("id")))
        val _indicesBarcodes: MutableSet<TableInfo.Index> = mutableSetOf()
        _indicesBarcodes.add(TableInfo.Index("index_barcodes_contactId", false, listOf("contactId"), listOf("ASC")))
        val _infoBarcodes: TableInfo = TableInfo("barcodes", _columnsBarcodes, _foreignKeysBarcodes, _indicesBarcodes)
        val _existingBarcodes: TableInfo = read(connection, "barcodes")
        if (!_infoBarcodes.equals(_existingBarcodes)) {
          return RoomOpenDelegate.ValidationResult(false, """
              |barcodes(com.hereliesaz.barcodencrypt.data.BarcodeEntity).
              | Expected:
              |""".trimMargin() + _infoBarcodes + """
              |
              | Found:
              |""".trimMargin() + _existingBarcodes)
        }
        val _columnsSessions: MutableMap<String, TableInfo.Column> = mutableMapOf()
        _columnsSessions.put("id", TableInfo.Column("id", "INTEGER", true, 1, null, TableInfo.CREATED_FROM_ENTITY))
        _columnsSessions.put("contactId", TableInfo.Column("contactId", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY))
        _columnsSessions.put("sessionId", TableInfo.Column("sessionId", "BLOB", true, 0, null, TableInfo.CREATED_FROM_ENTITY))
        _columnsSessions.put("sealedState", TableInfo.Column("sealedState", "BLOB", true, 0, null, TableInfo.CREATED_FROM_ENTITY))
        _columnsSessions.put("updatedAt", TableInfo.Column("updatedAt", "INTEGER", true, 0, null, TableInfo.CREATED_FROM_ENTITY))
        val _foreignKeysSessions: MutableSet<TableInfo.ForeignKey> = mutableSetOf()
        _foreignKeysSessions.add(TableInfo.ForeignKey("contacts", "CASCADE", "NO ACTION", listOf("contactId"), listOf("id")))
        val _indicesSessions: MutableSet<TableInfo.Index> = mutableSetOf()
        _indicesSessions.add(TableInfo.Index("index_sessions_contactId_sessionId", true, listOf("contactId", "sessionId"), listOf("ASC", "ASC")))
        val _infoSessions: TableInfo = TableInfo("sessions", _columnsSessions, _foreignKeysSessions, _indicesSessions)
        val _existingSessions: TableInfo = read(connection, "sessions")
        if (!_infoSessions.equals(_existingSessions)) {
          return RoomOpenDelegate.ValidationResult(false, """
              |sessions(com.hereliesaz.barcodencrypt.data.SessionEntity).
              | Expected:
              |""".trimMargin() + _infoSessions + """
              |
              | Found:
              |""".trimMargin() + _existingSessions)
        }
        val _columnsOpenedMessages: MutableMap<String, TableInfo.Column> = mutableMapOf()
        _columnsOpenedMessages.put("messageId", TableInfo.Column("messageId", "TEXT", true, 1, null, TableInfo.CREATED_FROM_ENTITY))
        _columnsOpenedMessages.put("sealedPlaintext", TableInfo.Column("sealedPlaintext", "BLOB", true, 0, null, TableInfo.CREATED_FROM_ENTITY))
        _columnsOpenedMessages.put("openCountMax", TableInfo.Column("openCountMax", "INTEGER", false, 0, null, TableInfo.CREATED_FROM_ENTITY))
        _columnsOpenedMessages.put("expiresAt", TableInfo.Column("expiresAt", "INTEGER", false, 0, null, TableInfo.CREATED_FROM_ENTITY))
        _columnsOpenedMessages.put("contactId", TableInfo.Column("contactId", "TEXT", true, 0, null, TableInfo.CREATED_FROM_ENTITY))
        _columnsOpenedMessages.put("proof", TableInfo.Column("proof", "BLOB", true, 0, null, TableInfo.CREATED_FROM_ENTITY))
        val _foreignKeysOpenedMessages: MutableSet<TableInfo.ForeignKey> = mutableSetOf()
        _foreignKeysOpenedMessages.add(TableInfo.ForeignKey("contacts", "CASCADE", "NO ACTION", listOf("contactId"), listOf("id")))
        val _indicesOpenedMessages: MutableSet<TableInfo.Index> = mutableSetOf()
        _indicesOpenedMessages.add(TableInfo.Index("index_opened_messages_expiresAt", false, listOf("expiresAt"), listOf("ASC")))
        _indicesOpenedMessages.add(TableInfo.Index("index_opened_messages_contactId", false, listOf("contactId"), listOf("ASC")))
        val _infoOpenedMessages: TableInfo = TableInfo("opened_messages", _columnsOpenedMessages, _foreignKeysOpenedMessages, _indicesOpenedMessages)
        val _existingOpenedMessages: TableInfo = read(connection, "opened_messages")
        if (!_infoOpenedMessages.equals(_existingOpenedMessages)) {
          return RoomOpenDelegate.ValidationResult(false, """
              |opened_messages(com.hereliesaz.barcodencrypt.data.OpenedMessageEntity).
              | Expected:
              |""".trimMargin() + _infoOpenedMessages + """
              |
              | Found:
              |""".trimMargin() + _existingOpenedMessages)
        }
        return RoomOpenDelegate.ValidationResult(true, null)
      }
    }
    return _openDelegate
  }

  protected override fun createInvalidationTracker(): InvalidationTracker {
    val _shadowTablesMap: MutableMap<String, String> = mutableMapOf()
    val _viewTables: MutableMap<String, Set<String>> = mutableMapOf()
    return InvalidationTracker(this, _shadowTablesMap, _viewTables, "contacts", "barcodes", "sessions", "opened_messages")
  }

  protected override fun getRequiredTypeConverterClasses(): Map<KClass<*>, List<KClass<*>>> {
    val _typeConvertersMap: MutableMap<KClass<*>, List<KClass<*>>> = mutableMapOf()
    _typeConvertersMap.put(ContactDao::class, ContactDao_Impl.getRequiredConverters())
    _typeConvertersMap.put(BarcodeDao::class, BarcodeDao_Impl.getRequiredConverters())
    _typeConvertersMap.put(SessionDao::class, SessionDao_Impl.getRequiredConverters())
    _typeConvertersMap.put(OpenedMessageDao::class, OpenedMessageDao_Impl.getRequiredConverters())
    return _typeConvertersMap
  }

  public override fun getRequiredAutoMigrationSpecClasses(): Set<KClass<out AutoMigrationSpec>> {
    val _autoMigrationSpecsSet: MutableSet<KClass<out AutoMigrationSpec>> = mutableSetOf()
    return _autoMigrationSpecsSet
  }

  public override fun createAutoMigrations(autoMigrationSpecs: Map<KClass<out AutoMigrationSpec>, AutoMigrationSpec>): List<Migration> {
    val _autoMigrations: MutableList<Migration> = mutableListOf()
    return _autoMigrations
  }

  public override fun contacts(): ContactDao = _contactDao.value

  public override fun barcodes(): BarcodeDao = _barcodeDao.value

  public override fun sessions(): SessionDao = _sessionDao.value

  public override fun openedMessages(): OpenedMessageDao = _openedMessageDao.value
}
