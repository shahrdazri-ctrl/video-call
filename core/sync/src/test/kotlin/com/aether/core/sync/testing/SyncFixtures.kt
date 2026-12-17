package com.aether.core.sync.testing

import android.content.Context
import androidx.room.withTransaction
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.aether.core.common.id.Ulid
import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.Clock
import com.aether.core.database.AetherDatabase
import com.aether.core.database.AetherDatabaseBuilder
import com.aether.core.database.DatabaseTransactionRunner
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.entity.UserEntity
import com.aether.core.database.model.ChatType
import com.aether.core.database.model.MessageStatus
import com.aether.core.database.model.MessageType
import com.aether.core.database.relation.MessageBundle
import java.time.Instant

/** In-memory Room database on the framework SQLite (SQLCipher natives only ship for Android ABIs). */
fun inMemoryDatabase(clock: Clock): AetherDatabase {
    val context: Context = ApplicationProvider.getApplicationContext()
    return AetherDatabaseBuilder.build(context, FrameworkSQLiteOpenHelperFactory(), name = null, clock = clock) {
        allowMainThreadQueries()
    }
}

class TestTransactions(private val db: AetherDatabase) : DatabaseTransactionRunner {
    override suspend fun <T> invoke(block: suspend () -> T): T = db.withTransaction(block)
}

class Fixtures(val clock: Clock) {
    val ulids = UlidGenerator(clock)

    fun now(): Instant = Instant.ofEpochMilli(clock.nowMillis())

    fun chat(peer: String = PEER) =
        ChatEntity(id = ulids.next(), type = ChatType.DIRECT, peerUserId = peer, createdAt = now(), updatedAt = now())

    fun user(id: String) = UserEntity(id = id, displayName = id, isContact = true, createdAt = now(), updatedAt = now())

    /** Inserts both test users and a direct chat with the peer. */
    suspend fun seedChat(db: AetherDatabase): ChatEntity {
        db.userDao().upsertAll(listOf(user(SELF), user(PEER)))
        return chat().also { db.chatDao().insert(it) }
    }

    fun outgoing(chatId: Ulid, body: String, id: Ulid = ulids.next()) = MessageBundle(
        MessageEntity(
            id = id,
            chatId = chatId,
            senderUserId = SELF,
            isOutgoing = true,
            type = MessageType.TEXT,
            body = body,
            status = MessageStatus.QUEUED,
            timestamp = now(),
        ),
    )

    companion object {
        const val SELF = "01HZZZZZZZZZZZZZZZZZZZZZZA"
        const val PEER = "01HZZZZZZZZZZZZZZZZZZZZZZB"
    }
}
