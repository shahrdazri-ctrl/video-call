package com.aether.app.notifications

import android.app.NotificationManager
import android.content.Context
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.log.SafeLogger
import com.aether.core.database.dao.ChatDao
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Dismisses a chat's message notification once nothing in it is unread any more, whoever cleared it: this device's
 * conversation screen or notification action, or (Phase 166 self-sync) a read on another of the user's devices.
 * The set of unread chats is a Room flow; each candidate is re-read before cancelling, so a notification posted for
 * a message committed after an older emission is never dismissed.
 */
@Singleton
class NotificationReadReconciler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val chats: ChatDao,
    private val dispatchers: AetherDispatchers,
) {
    suspend fun run() {
        chats.observeUnreadIds()
            .map { ids -> ids.mapTo(HashSet()) { it.value } }
            .distinctUntilChanged()
            .collect { reconcile(it) }
    }

    /** Cancels the notifications of chats that are not in [unread] and are confirmed read in the database. */
    suspend fun reconcile(unread: Set<String>) = withContext(dispatchers.io) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return@withContext
        val posted = try {
            manager.activeNotifications.filter { it.id == AndroidMessageNotifier.NOTIFICATION_ID }.mapNotNull { it.tag }
        } catch (e: SecurityException) {
            SafeLogger.w(TAG, e) { "active notifications unavailable" }
            return@withContext
        }
        NotificationPolicy.dismissCandidates(posted, unread).forEach { tag ->
            val chat = Ulid.parseOrNull(tag)?.let { chats.get(it) }
            if (chat == null || chat.unreadCount == 0) manager.cancel(tag, AndroidMessageNotifier.NOTIFICATION_ID)
        }
    }

    private companion object {
        const val TAG = "NotificationReads"
    }
}
