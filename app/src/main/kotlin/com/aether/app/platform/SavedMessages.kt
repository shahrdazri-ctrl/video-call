package com.aether.app.platform

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.Clock
import com.aether.core.database.DatabaseTransactionRunner
import com.aether.core.database.dao.ChatDao
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.model.ChatType
import com.aether.core.sync.account.AccountState
import com.aether.core.sync.account.AccountStore
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withContext

/**
 * Phase 179 — "Saved Messages" (launcher shortcut, `aether://saved`) is the Note to Self chat. It is created on first
 * use, in one transaction so two quick taps cannot create two; Self-sync (Phase 166) addresses it by type, so the
 * user's other devices converge on their own Note to Self.
 */
@Singleton
class SavedMessages @Inject constructor(
    private val chats: ChatDao,
    private val transaction: DatabaseTransactionRunner,
    private val accounts: AccountStore,
    private val ids: UlidGenerator,
    private val clock: Clock,
    private val dispatchers: AetherDispatchers,
) {
    /** The Note to Self chat id, or null before this device is registered. */
    suspend fun chatId(): Ulid? {
        if (accounts.state.value !is AccountState.Registered) return null
        return withContext(dispatchers.io) {
            transaction {
                chats.findNoteToSelf()?.id ?: run {
                    val now = Instant.ofEpochMilli(clock.nowMillis())
                    ChatEntity(id = ids.next(), type = ChatType.NOTE_TO_SELF, createdAt = now, updatedAt = now)
                        .also { chats.insert(it) }
                        .id
                }
            }
        }
    }
}
