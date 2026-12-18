package com.aether.app.benchmark

import androidx.room.withTransaction
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.crypto.identity.IdentityStore
import com.aether.core.crypto.primitives.Ed25519
import com.aether.core.database.AetherDatabase
import com.aether.core.database.entity.UserEntity
import com.aether.core.sync.account.AccountRecord
import com.aether.core.sync.account.AccountStore
import java.security.SecureRandom
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.withContext

/**
 * Writes [BenchmarkCorpus] into the real SQLCipher database and registers this install locally, so cold starts land
 * on Home exactly as they do for a signed-in user. Idempotent: a second call finds the scroll chat and returns.
 *
 * The local registration never talks to a server (the benchmark device has no backend), so the relay simply stays
 * offline, which is also what the startup numbers should include.
 */
class BenchmarkFixtureSeeder @Inject constructor(
    private val accounts: AccountStore,
    private val identities: IdentityStore,
    private val database: AetherDatabase,
    private val clock: Clock,
    private val dispatchers: AetherDispatchers,
) {
    suspend fun seed(): String = withContext(dispatchers.io) {
        val selfId = ensureRegistered()
        if (database.chatDao().get(BenchmarkCorpus.SCROLL_CHAT_ID) != null) return@withContext BenchmarkCorpus.RESULT_PRESENT
        val now = Instant.ofEpochMilli(clock.nowMillis())
        val corpus = withContext(dispatchers.default) { BenchmarkCorpus.plan(selfId, now) }
        database.withTransaction {
            database.userDao().upsertAll(corpus.users)
            corpus.chats.forEach { database.chatDao().insert(it) }
            corpus.messages.chunked(BATCH).forEach { database.messageDao().insertAll(it) }
            corpus.attachments.chunked(BATCH).forEach { database.messageDao().upsertAttachments(it) }
            corpus.reactions.forEach { database.reactionDao().upsert(it) }
        }
        SafeLogger.i(TAG) { "benchmark corpus: ${corpus.chats.size} chats, ${corpus.messages.size} messages" }
        BenchmarkCorpus.RESULT_SEEDED
    }

    private suspend fun ensureRegistered(): String {
        accounts.current()?.let { return it.userId.toString() }
        identities.createLocalIdentity()
        val random = SecureRandom()
        val authKey = Ed25519.generateKeyPair(random)
        val userId = Ulid.fromBytes(ByteArray(Ulid.BYTES).also(random::nextBytes))
        val nowMillis = clock.nowMillis()
        try {
            accounts.save(
                AccountRecord(
                    userId = userId,
                    deviceId = 1,
                    isPrimary = true,
                    displayName = SELF_NAME,
                    authPrivateKey = authKey.privateKey,
                    registeredAtMillis = nowMillis,
                    preKeysPublished = true,
                ),
            )
        } finally {
            authKey.destroy()
        }
        val now = Instant.ofEpochMilli(nowMillis)
        database.userDao().upsert(UserEntity(id = userId.toString(), displayName = SELF_NAME, isSelf = true, createdAt = now, updatedAt = now))
        return userId.toString()
    }

    private companion object {
        const val TAG = "BenchmarkFixture"
        const val SELF_NAME = "Benchmark"
        const val BATCH = 500
    }
}
