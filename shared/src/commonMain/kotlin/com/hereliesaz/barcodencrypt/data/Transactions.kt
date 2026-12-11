package com.hereliesaz.barcodencrypt.data

import androidx.room.RoomDatabase
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection

/** Runs several repository calls as one all-or-nothing unit. */
interface Transactions {
    suspend fun <T> inTransaction(block: suspend () -> T): T

    /** No transaction: the block simply runs. For stores that are not transactional anyway. */
    object None : Transactions {
        override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
    }
}

/** One Room write transaction: everything the block does commits together, or none of it does. */
class RoomTransactions(private val database: RoomDatabase) : Transactions {
    override suspend fun <T> inTransaction(block: suspend () -> T): T =
        database.useWriterConnection { transactor -> transactor.immediateTransaction { block() } }
}
