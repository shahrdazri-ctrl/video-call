package com.aether.core.sync.chat

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.database.dao.AttachmentDao
import com.aether.core.database.dao.MessageDao
import com.aether.core.database.model.MessageStatus
import com.aether.core.database.model.TransferState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Media messages are stored the moment the user taps send (queued clock, local preview) but can only be sealed once
 * every attachment has a remote id. This watcher releases them into the outbox as their uploads finish. Start it from
 * the app's process scope next to `OutboxProcessor.start`.
 */
class PendingMediaReleaser(
    private val attachments: AttachmentDao,
    private val messages: MessageDao,
    private val dispatcher: MessageDispatcher,
    private val dispatchers: AetherDispatchers,
) {
    private val released = HashSet<Ulid>()

    fun start(scope: CoroutineScope): Job = scope.launch {
        attachments.observeWithStates(listOf(TransferState.UPLOADED))
            .map { rows -> rows.map { it.messageId }.toSet() }
            .distinctUntilChanged()
            .collect { ids -> releaseReady(ids - released) }
    }

    /** Dispatches every message in [candidates] whose attachments are all uploaded; returns the released ids. */
    suspend fun releaseReady(candidates: Set<Ulid>): Set<Ulid> {
        val ready = withContext(dispatchers.io) {
            candidates.filter { id ->
                val message = messages.getWithRelations(id) ?: return@filter false
                message.message.isOutgoing &&
                    message.message.status == MessageStatus.QUEUED &&
                    message.message.scheduledAt == null &&
                    message.attachments.all { it.remoteId != null && it.transferState == TransferState.UPLOADED }
            }
        }
        ready.forEach { dispatcher.dispatch(it) }
        released += ready
        return ready.toSet()
    }
}
