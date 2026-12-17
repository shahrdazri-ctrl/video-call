package com.aether.core.database

import androidx.room.withTransaction
import javax.inject.Inject

/**
 * Runs a suspending block inside a single database transaction. Repositories in other modules depend on
 * this interface instead of [AetherDatabase] so multi-DAO writes (e.g. insert message + enqueue outbox
 * entry) stay atomic and remain fakeable in tests.
 */
interface DatabaseTransactionRunner {
    suspend operator fun <T> invoke(block: suspend () -> T): T
}

class RoomTransactionRunner @Inject constructor(private val database: AetherDatabase) : DatabaseTransactionRunner {
    override suspend fun <T> invoke(block: suspend () -> T): T = database.withTransaction(block)
}
