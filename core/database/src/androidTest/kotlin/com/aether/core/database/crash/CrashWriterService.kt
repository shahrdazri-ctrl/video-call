package com.aether.core.database.crash

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import androidx.room.withTransaction
import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.FakeClock
import com.aether.core.database.AetherDatabase
import com.aether.core.database.AetherDatabaseBuilder
import com.aether.core.database.SqlCipherTestDatabases
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.entity.OutboxEntity
import com.aether.core.database.model.MessageStatus
import com.aether.core.database.model.MessageType
import com.aether.core.database.model.OutboxKind
import com.aether.core.database.model.OutboxPriority
import com.aether.core.database.model.toImmutableBytes
import com.aether.core.database.relation.MessageBundle
import com.aether.core.database.security.DatabaseKeyProvider
import com.aether.core.database.security.SqlCipherOpenHelperFactory
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlinx.coroutines.runBlocking

/**
 * Runs in `:crashwriter` and writes into a SQLCipher [AetherDatabase] through the production DAOs until the test kills
 * the process: sends via `MessageDao.insertOutgoing` (message + outbox entry in one transaction) and acknowledgements
 * that delete the outbox entry and mark the message SENT in one transaction. A line goes to the acknowledgement file
 * only after its transaction committed (`C <id>` send, `S <id>` acknowledged).
 */
class CrashWriterService : Service() {
    override fun onBind(intent: Intent): IBinder {
        val name = checkNotNull(intent.getStringExtra(EXTRA_DATABASE))
        val acks = File(checkNotNull(intent.getStringExtra(EXTRA_ACKS)))
        val seed = intent.getLongExtra(EXTRA_SEED, 0L)
        thread(name = "crash-writer", isDaemon = true) { runBlocking { write(name, acks, seed) } }
        return Binder()
    }

    private suspend fun write(name: String, ackFile: File, seed: Long) {
        val provider = DatabaseKeyProvider { SqlCipherTestDatabases.testKey() }
        val db = AetherDatabaseBuilder.build(applicationContext, SqlCipherOpenHelperFactory(provider), name = name, clock = FakeClock())
        val random = Random(seed)
        val ids = UlidGenerator(FakeClock(BASE_MILLIS + seed * SEED_SPACING_MILLIS))
        FileOutputStream(ackFile, true).use { out ->
            while (true) {
                val roll = random.nextInt(BURST_ROLL)
                if (roll < ACK_ROLL) {
                    val acknowledged = db.withTransaction {
                        val entry = db.outboxDao().ready(Instant.ofEpochMilli(Long.MAX_VALUE / 2), 1).firstOrNull()
                        entry?.also {
                            db.outboxDao().acknowledge(listOf(it.id))
                            db.messageDao().setStatus(checkNotNull(it.targetMessageId), MessageStatus.SENT)
                        }
                    }
                    acknowledged?.let { out.write("S ${it.targetMessageId}\n".toByteArray()) }
                } else {
                    val count = if (roll < SINGLE_ROLL) 1 else 1 + random.nextInt(MAX_BURST)
                    val sent = db.withTransaction {
                        List(count) {
                            val messageId = ids.next()
                            val at = Instant.ofEpochMilli(BASE_MILLIS + random.nextInt(DAY_MILLIS))
                            val message = MessageEntity(
                                id = messageId,
                                chatId = CrashFixture.chatId,
                                senderUserId = "self",
                                isOutgoing = true,
                                type = MessageType.TEXT,
                                body = "message $messageId",
                                status = MessageStatus.QUEUED,
                                timestamp = at,
                            )
                            val outbox = OutboxEntity(
                                id = ids.next(),
                                kind = OutboxKind.MESSAGE,
                                priority = OutboxPriority.P1_TEXT_MESSAGES,
                                chatId = CrashFixture.chatId,
                                targetMessageId = messageId,
                                payload = CrashFixture.payloadFor(messageId.toString(), MIN_PAYLOAD + random.nextInt(MAX_PAYLOAD))
                                    .toImmutableBytes(),
                                idempotencyKey = "idem-$messageId",
                                nextAttemptAt = Instant.EPOCH,
                                createdAt = at,
                                updatedAt = at,
                            )
                            check(db.messageDao().insertOutgoing(MessageBundle(message), outbox))
                            messageId
                        }
                    }
                    out.write(sent.joinToString("") { "C $it\n" }.toByteArray())
                }
            }
        }
    }

    companion object {
        const val EXTRA_DATABASE = "database"
        const val EXTRA_ACKS = "acks"
        const val EXTRA_SEED = "seed"
        private const val ACK_ROLL = 30
        private const val SINGLE_ROLL = 85
        private const val BURST_ROLL = 100
        private const val MAX_BURST = 48
        private const val MIN_PAYLOAD = 64
        private const val MAX_PAYLOAD = 6_000
        private const val BASE_MILLIS = 1_700_000_000_000L
        private const val SEED_SPACING_MILLIS = 100_000_000L
        private const val DAY_MILLIS = 86_400_000
    }
}
