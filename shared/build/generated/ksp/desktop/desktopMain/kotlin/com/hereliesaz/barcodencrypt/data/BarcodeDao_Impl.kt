package com.hereliesaz.barcodencrypt.`data`

import androidx.room.EntityInsertAdapter
import androidx.room.RoomDatabase
import androidx.room.coroutines.createFlow
import androidx.room.util.getColumnIndexOrThrow
import androidx.room.util.getTotalChangedRows
import androidx.room.util.performSuspending
import androidx.sqlite.SQLiteStatement
import javax.`annotation`.processing.Generated
import kotlin.ByteArray
import kotlin.Int
import kotlin.Long
import kotlin.String
import kotlin.Suppress
import kotlin.collections.List
import kotlin.collections.MutableList
import kotlin.collections.mutableListOf
import kotlin.reflect.KClass
import kotlinx.coroutines.flow.Flow

@Generated(value = ["androidx.room.RoomProcessor"])
@Suppress(names = ["UNCHECKED_CAST", "DEPRECATION", "REDUNDANT_PROJECTION", "REMOVAL"])
public class BarcodeDao_Impl(
  __db: RoomDatabase,
) : BarcodeDao {
  private val __db: RoomDatabase

  private val __insertAdapterOfBarcodeEntity: EntityInsertAdapter<BarcodeEntity>

  private val __keyTypeConverter: KeyTypeConverter = KeyTypeConverter()
  init {
    this.__db = __db
    this.__insertAdapterOfBarcodeEntity = object : EntityInsertAdapter<BarcodeEntity>() {
      protected override fun createQuery(): String = "INSERT OR ABORT INTO `barcodes` (`id`,`contactId`,`label`,`sealedValue`,`keyType`,`createdAt`) VALUES (nullif(?, 0),?,?,?,?,?)"

      protected override fun bind(statement: SQLiteStatement, entity: BarcodeEntity) {
        statement.bindLong(1, entity.id)
        statement.bindText(2, entity.contactId)
        statement.bindText(3, entity.label)
        statement.bindBlob(4, entity.sealedValue)
        val _tmp: String = __keyTypeConverter.toName(entity.keyType)
        statement.bindText(5, _tmp)
        statement.bindLong(6, entity.createdAt)
      }
    }
  }

  public override suspend fun insert(barcode: BarcodeEntity): Long = performSuspending(__db, false, true) { _connection ->
    val _result: Long = __insertAdapterOfBarcodeEntity.insertAndReturnId(_connection, barcode)
    _result
  }

  public override suspend fun `get`(id: Long): BarcodeEntity? {
    val _sql: String = "SELECT * FROM barcodes WHERE id = ?"
    return performSuspending(__db, true, false) { _connection ->
      val _stmt: SQLiteStatement = _connection.prepare(_sql)
      try {
        var _argIndex: Int = 1
        _stmt.bindLong(_argIndex, id)
        val _columnIndexOfId: Int = getColumnIndexOrThrow(_stmt, "id")
        val _columnIndexOfContactId: Int = getColumnIndexOrThrow(_stmt, "contactId")
        val _columnIndexOfLabel: Int = getColumnIndexOrThrow(_stmt, "label")
        val _columnIndexOfSealedValue: Int = getColumnIndexOrThrow(_stmt, "sealedValue")
        val _columnIndexOfKeyType: Int = getColumnIndexOrThrow(_stmt, "keyType")
        val _columnIndexOfCreatedAt: Int = getColumnIndexOrThrow(_stmt, "createdAt")
        val _result: BarcodeEntity?
        if (_stmt.step()) {
          val _tmpId: Long
          _tmpId = _stmt.getLong(_columnIndexOfId)
          val _tmpContactId: String
          _tmpContactId = _stmt.getText(_columnIndexOfContactId)
          val _tmpLabel: String
          _tmpLabel = _stmt.getText(_columnIndexOfLabel)
          val _tmpSealedValue: ByteArray
          _tmpSealedValue = _stmt.getBlob(_columnIndexOfSealedValue)
          val _tmpKeyType: KeyType
          val _tmp: String
          _tmp = _stmt.getText(_columnIndexOfKeyType)
          _tmpKeyType = __keyTypeConverter.fromName(_tmp)
          val _tmpCreatedAt: Long
          _tmpCreatedAt = _stmt.getLong(_columnIndexOfCreatedAt)
          _result = BarcodeEntity(_tmpId,_tmpContactId,_tmpLabel,_tmpSealedValue,_tmpKeyType,_tmpCreatedAt)
        } else {
          _result = null
        }
        _result
      } finally {
        _stmt.close()
      }
    }
  }

  public override suspend fun forContact(contactId: String): List<BarcodeEntity> {
    val _sql: String = "SELECT * FROM barcodes WHERE contactId = ? ORDER BY createdAt, id"
    return performSuspending(__db, true, false) { _connection ->
      val _stmt: SQLiteStatement = _connection.prepare(_sql)
      try {
        var _argIndex: Int = 1
        _stmt.bindText(_argIndex, contactId)
        val _columnIndexOfId: Int = getColumnIndexOrThrow(_stmt, "id")
        val _columnIndexOfContactId: Int = getColumnIndexOrThrow(_stmt, "contactId")
        val _columnIndexOfLabel: Int = getColumnIndexOrThrow(_stmt, "label")
        val _columnIndexOfSealedValue: Int = getColumnIndexOrThrow(_stmt, "sealedValue")
        val _columnIndexOfKeyType: Int = getColumnIndexOrThrow(_stmt, "keyType")
        val _columnIndexOfCreatedAt: Int = getColumnIndexOrThrow(_stmt, "createdAt")
        val _result: MutableList<BarcodeEntity> = mutableListOf()
        while (_stmt.step()) {
          val _item: BarcodeEntity
          val _tmpId: Long
          _tmpId = _stmt.getLong(_columnIndexOfId)
          val _tmpContactId: String
          _tmpContactId = _stmt.getText(_columnIndexOfContactId)
          val _tmpLabel: String
          _tmpLabel = _stmt.getText(_columnIndexOfLabel)
          val _tmpSealedValue: ByteArray
          _tmpSealedValue = _stmt.getBlob(_columnIndexOfSealedValue)
          val _tmpKeyType: KeyType
          val _tmp: String
          _tmp = _stmt.getText(_columnIndexOfKeyType)
          _tmpKeyType = __keyTypeConverter.fromName(_tmp)
          val _tmpCreatedAt: Long
          _tmpCreatedAt = _stmt.getLong(_columnIndexOfCreatedAt)
          _item = BarcodeEntity(_tmpId,_tmpContactId,_tmpLabel,_tmpSealedValue,_tmpKeyType,_tmpCreatedAt)
          _result.add(_item)
        }
        _result
      } finally {
        _stmt.close()
      }
    }
  }

  public override fun observeForContact(contactId: String): Flow<List<BarcodeEntity>> {
    val _sql: String = "SELECT * FROM barcodes WHERE contactId = ? ORDER BY createdAt, id"
    return createFlow(__db, false, arrayOf("barcodes")) { _connection ->
      val _stmt: SQLiteStatement = _connection.prepare(_sql)
      try {
        var _argIndex: Int = 1
        _stmt.bindText(_argIndex, contactId)
        val _columnIndexOfId: Int = getColumnIndexOrThrow(_stmt, "id")
        val _columnIndexOfContactId: Int = getColumnIndexOrThrow(_stmt, "contactId")
        val _columnIndexOfLabel: Int = getColumnIndexOrThrow(_stmt, "label")
        val _columnIndexOfSealedValue: Int = getColumnIndexOrThrow(_stmt, "sealedValue")
        val _columnIndexOfKeyType: Int = getColumnIndexOrThrow(_stmt, "keyType")
        val _columnIndexOfCreatedAt: Int = getColumnIndexOrThrow(_stmt, "createdAt")
        val _result: MutableList<BarcodeEntity> = mutableListOf()
        while (_stmt.step()) {
          val _item: BarcodeEntity
          val _tmpId: Long
          _tmpId = _stmt.getLong(_columnIndexOfId)
          val _tmpContactId: String
          _tmpContactId = _stmt.getText(_columnIndexOfContactId)
          val _tmpLabel: String
          _tmpLabel = _stmt.getText(_columnIndexOfLabel)
          val _tmpSealedValue: ByteArray
          _tmpSealedValue = _stmt.getBlob(_columnIndexOfSealedValue)
          val _tmpKeyType: KeyType
          val _tmp: String
          _tmp = _stmt.getText(_columnIndexOfKeyType)
          _tmpKeyType = __keyTypeConverter.fromName(_tmp)
          val _tmpCreatedAt: Long
          _tmpCreatedAt = _stmt.getLong(_columnIndexOfCreatedAt)
          _item = BarcodeEntity(_tmpId,_tmpContactId,_tmpLabel,_tmpSealedValue,_tmpKeyType,_tmpCreatedAt)
          _result.add(_item)
        }
        _result
      } finally {
        _stmt.close()
      }
    }
  }

  public override fun observeAll(): Flow<List<BarcodeEntity>> {
    val _sql: String = "SELECT * FROM barcodes ORDER BY createdAt, id"
    return createFlow(__db, false, arrayOf("barcodes")) { _connection ->
      val _stmt: SQLiteStatement = _connection.prepare(_sql)
      try {
        val _columnIndexOfId: Int = getColumnIndexOrThrow(_stmt, "id")
        val _columnIndexOfContactId: Int = getColumnIndexOrThrow(_stmt, "contactId")
        val _columnIndexOfLabel: Int = getColumnIndexOrThrow(_stmt, "label")
        val _columnIndexOfSealedValue: Int = getColumnIndexOrThrow(_stmt, "sealedValue")
        val _columnIndexOfKeyType: Int = getColumnIndexOrThrow(_stmt, "keyType")
        val _columnIndexOfCreatedAt: Int = getColumnIndexOrThrow(_stmt, "createdAt")
        val _result: MutableList<BarcodeEntity> = mutableListOf()
        while (_stmt.step()) {
          val _item: BarcodeEntity
          val _tmpId: Long
          _tmpId = _stmt.getLong(_columnIndexOfId)
          val _tmpContactId: String
          _tmpContactId = _stmt.getText(_columnIndexOfContactId)
          val _tmpLabel: String
          _tmpLabel = _stmt.getText(_columnIndexOfLabel)
          val _tmpSealedValue: ByteArray
          _tmpSealedValue = _stmt.getBlob(_columnIndexOfSealedValue)
          val _tmpKeyType: KeyType
          val _tmp: String
          _tmp = _stmt.getText(_columnIndexOfKeyType)
          _tmpKeyType = __keyTypeConverter.fromName(_tmp)
          val _tmpCreatedAt: Long
          _tmpCreatedAt = _stmt.getLong(_columnIndexOfCreatedAt)
          _item = BarcodeEntity(_tmpId,_tmpContactId,_tmpLabel,_tmpSealedValue,_tmpKeyType,_tmpCreatedAt)
          _result.add(_item)
        }
        _result
      } finally {
        _stmt.close()
      }
    }
  }

  public override suspend fun count(): Int {
    val _sql: String = "SELECT COUNT(*) FROM barcodes"
    return performSuspending(__db, true, false) { _connection ->
      val _stmt: SQLiteStatement = _connection.prepare(_sql)
      try {
        val _result: Int
        if (_stmt.step()) {
          val _tmp: Int
          _tmp = _stmt.getLong(0).toInt()
          _result = _tmp
        } else {
          _result = 0
        }
        _result
      } finally {
        _stmt.close()
      }
    }
  }

  public override suspend fun relabel(id: Long, label: String): Int {
    val _sql: String = "UPDATE barcodes SET label = ? WHERE id = ?"
    return performSuspending(__db, false, true) { _connection ->
      val _stmt: SQLiteStatement = _connection.prepare(_sql)
      try {
        var _argIndex: Int = 1
        _stmt.bindText(_argIndex, label)
        _argIndex = 2
        _stmt.bindLong(_argIndex, id)
        _stmt.step()
        getTotalChangedRows(_connection)
      } finally {
        _stmt.close()
      }
    }
  }

  public override suspend fun delete(id: Long): Int {
    val _sql: String = "DELETE FROM barcodes WHERE id = ?"
    return performSuspending(__db, false, true) { _connection ->
      val _stmt: SQLiteStatement = _connection.prepare(_sql)
      try {
        var _argIndex: Int = 1
        _stmt.bindLong(_argIndex, id)
        _stmt.step()
        getTotalChangedRows(_connection)
      } finally {
        _stmt.close()
      }
    }
  }

  public companion object {
    public fun getRequiredConverters(): List<KClass<*>> = emptyList()
  }
}
