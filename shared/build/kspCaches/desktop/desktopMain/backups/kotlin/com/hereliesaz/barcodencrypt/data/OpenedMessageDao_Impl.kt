package com.hereliesaz.barcodencrypt.`data`

import androidx.room.EntityInsertAdapter
import androidx.room.RoomDatabase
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
import kotlin.Unit
import kotlin.collections.List
import kotlin.reflect.KClass

@Generated(value = ["androidx.room.RoomProcessor"])
@Suppress(names = ["UNCHECKED_CAST", "DEPRECATION", "REDUNDANT_PROJECTION", "REMOVAL"])
public class OpenedMessageDao_Impl(
  __db: RoomDatabase,
) : OpenedMessageDao {
  private val __db: RoomDatabase

  private val __insertAdapterOfOpenedMessageEntity: EntityInsertAdapter<OpenedMessageEntity>
  init {
    this.__db = __db
    this.__insertAdapterOfOpenedMessageEntity = object : EntityInsertAdapter<OpenedMessageEntity>() {
      protected override fun createQuery(): String = "INSERT OR REPLACE INTO `opened_messages` (`messageId`,`sealedPlaintext`,`openCountMax`,`expiresAt`,`contactId`,`proof`) VALUES (?,?,?,?,?,?)"

      protected override fun bind(statement: SQLiteStatement, entity: OpenedMessageEntity) {
        statement.bindText(1, entity.messageId)
        statement.bindBlob(2, entity.sealedPlaintext)
        val _tmpOpenCountMax: Int? = entity.openCountMax
        if (_tmpOpenCountMax == null) {
          statement.bindNull(3)
        } else {
          statement.bindLong(3, _tmpOpenCountMax.toLong())
        }
        val _tmpExpiresAt: Long? = entity.expiresAt
        if (_tmpExpiresAt == null) {
          statement.bindNull(4)
        } else {
          statement.bindLong(4, _tmpExpiresAt)
        }
        statement.bindText(5, entity.contactId)
        statement.bindBlob(6, entity.proof)
      }
    }
  }

  public override suspend fun put(message: OpenedMessageEntity): Unit = performSuspending(__db, false, true) { _connection ->
    __insertAdapterOfOpenedMessageEntity.insert(_connection, message)
  }

  public override suspend fun `get`(messageId: String): OpenedMessageEntity? {
    val _sql: String = "SELECT * FROM opened_messages WHERE messageId = ?"
    return performSuspending(__db, true, false) { _connection ->
      val _stmt: SQLiteStatement = _connection.prepare(_sql)
      try {
        var _argIndex: Int = 1
        _stmt.bindText(_argIndex, messageId)
        val _columnIndexOfMessageId: Int = getColumnIndexOrThrow(_stmt, "messageId")
        val _columnIndexOfSealedPlaintext: Int = getColumnIndexOrThrow(_stmt, "sealedPlaintext")
        val _columnIndexOfOpenCountMax: Int = getColumnIndexOrThrow(_stmt, "openCountMax")
        val _columnIndexOfExpiresAt: Int = getColumnIndexOrThrow(_stmt, "expiresAt")
        val _columnIndexOfContactId: Int = getColumnIndexOrThrow(_stmt, "contactId")
        val _columnIndexOfProof: Int = getColumnIndexOrThrow(_stmt, "proof")
        val _result: OpenedMessageEntity?
        if (_stmt.step()) {
          val _tmpMessageId: String
          _tmpMessageId = _stmt.getText(_columnIndexOfMessageId)
          val _tmpSealedPlaintext: ByteArray
          _tmpSealedPlaintext = _stmt.getBlob(_columnIndexOfSealedPlaintext)
          val _tmpOpenCountMax: Int?
          if (_stmt.isNull(_columnIndexOfOpenCountMax)) {
            _tmpOpenCountMax = null
          } else {
            _tmpOpenCountMax = _stmt.getLong(_columnIndexOfOpenCountMax).toInt()
          }
          val _tmpExpiresAt: Long?
          if (_stmt.isNull(_columnIndexOfExpiresAt)) {
            _tmpExpiresAt = null
          } else {
            _tmpExpiresAt = _stmt.getLong(_columnIndexOfExpiresAt)
          }
          val _tmpContactId: String
          _tmpContactId = _stmt.getText(_columnIndexOfContactId)
          val _tmpProof: ByteArray
          _tmpProof = _stmt.getBlob(_columnIndexOfProof)
          _result = OpenedMessageEntity(_tmpMessageId,_tmpSealedPlaintext,_tmpOpenCountMax,_tmpExpiresAt,_tmpContactId,_tmpProof)
        } else {
          _result = null
        }
        _result
      } finally {
        _stmt.close()
      }
    }
  }

  public override suspend fun count(): Int {
    val _sql: String = "SELECT COUNT(*) FROM opened_messages"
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

  public override suspend fun delete(messageId: String): Int {
    val _sql: String = "DELETE FROM opened_messages WHERE messageId = ?"
    return performSuspending(__db, false, true) { _connection ->
      val _stmt: SQLiteStatement = _connection.prepare(_sql)
      try {
        var _argIndex: Int = 1
        _stmt.bindText(_argIndex, messageId)
        _stmt.step()
        getTotalChangedRows(_connection)
      } finally {
        _stmt.close()
      }
    }
  }

  public override suspend fun purgeExpired(now: Long): Int {
    val _sql: String = "DELETE FROM opened_messages WHERE expiresAt IS NOT NULL AND expiresAt < ?"
    return performSuspending(__db, false, true) { _connection ->
      val _stmt: SQLiteStatement = _connection.prepare(_sql)
      try {
        var _argIndex: Int = 1
        _stmt.bindLong(_argIndex, now)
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
