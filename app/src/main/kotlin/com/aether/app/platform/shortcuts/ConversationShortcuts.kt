package com.aether.app.platform.shortcuts

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.core.app.Person
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.aether.app.MainActivity
import com.aether.app.R
import com.aether.app.platform.ChatTitles
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.navigation.AetherLinks
import com.aether.core.database.dao.ChatDao
import com.aether.core.database.model.ChatType
import com.aether.core.database.relation.ChatListItem
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** A conversation published as a long-lived sharing shortcut (Direct Share, conversation notifications, launcher). */
@Immutable
data class ShortcutChat(val chatId: String, val title: String, val peerUserId: String?, val isGroup: Boolean)

/** Which conversations the system share sheet suggests: the user's pinned chats first, then the most recent ones. */
object ShortcutRanking {
    /** Direct Share rows the launcher and share sheet show; the system may cap it further per device. */
    const val MAX_SHARE_TARGETS = 4
    private val POSTABLE = setOf(ChatType.DIRECT, ChatType.GROUP, ChatType.NOTE_TO_SELF)

    /** [items] arrive in chat-list order (pinned, then latest activity); vault and archived chats are never listed. */
    fun top(items: List<ChatListItem>, limit: Int = MAX_SHARE_TARGETS): List<ShortcutChat> = items.asSequence()
        .filter { it.chat.type in POSTABLE && !it.chat.isLocked && !it.chat.isArchived }
        .mapNotNull { item ->
            ChatTitles.of(item)?.let { title ->
                ShortcutChat(item.chat.id.toString(), title, item.chat.peerUserId, item.chat.type == ChatType.GROUP)
            }
        }
        .take(limit)
        .toList()
}

/**
 * Phase 178 — Direct Share. Keeps the top conversations published as long-lived dynamic shortcuts in the
 * [SHARE_CATEGORY] declared by `res/xml/shortcuts.xml`, so Android's share sheet suggests them; choosing one opens the
 * share confirmation for that chat. The same shortcut ids back conversation notifications (`setShortcutId`). Shortcuts
 * are pushed one by one with [ShortcutManagerCompat.pushDynamicShortcut], which is not rate-limited in the background.
 */
@Singleton
class ConversationShortcuts @Inject constructor(
    @ApplicationContext private val context: Context,
    private val chats: ChatDao,
    private val dispatchers: AetherDispatchers,
) {
    /** Follows the chat list for as long as the registered session lives. */
    suspend fun run() {
        chats.observeChatList(archived = false, includeLocked = false)
            .map { ShortcutRanking.top(it) }
            .distinctUntilChanged()
            .flowOn(dispatchers.default)
            .collect { publish(it) }
    }

    /** Makes sure [chat] has a long-lived shortcut, e.g. before its notification is posted. */
    suspend fun ensure(chat: ShortcutChat) = withContext(dispatchers.io) {
        guarded { ShortcutManagerCompat.pushDynamicShortcut(context, build(chat, rank = ShortcutRanking.MAX_SHARE_TARGETS)) }
    }

    /** Removes every conversation shortcut (sign-out). */
    suspend fun clear() = withContext(dispatchers.io) {
        guarded { ShortcutManagerCompat.removeAllDynamicShortcuts(context) }
    }

    private suspend fun publish(top: List<ShortcutChat>) = withContext(dispatchers.io) {
        guarded {
            val keep = top.map { it.chatId }.toSet()
            val stale = ShortcutManagerCompat.getDynamicShortcuts(context).map { it.id }.filterNot { it in keep }
            if (stale.isNotEmpty()) ShortcutManagerCompat.removeDynamicShortcuts(context, stale)
            top.forEachIndexed { rank, chat -> ShortcutManagerCompat.pushDynamicShortcut(context, build(chat, rank)) }
        }
    }

    private fun build(chat: ShortcutChat, rank: Int): ShortcutInfoCompat {
        val person = chat.peerUserId?.let { Person.Builder().setName(chat.title).setKey(it).build() }
        return ShortcutInfoCompat.Builder(context, chat.chatId)
            .setShortLabel(chat.title)
            .setLongLabel(chat.title)
            .setIcon(IconCompat.createWithResource(context, iconOf(chat)))
            .setIntent(
                Intent(context, MainActivity::class.java)
                    .setAction(Intent.ACTION_VIEW)
                    .setData(Uri.parse(AetherLinks.chat(chat.chatId))),
            )
            .setLongLived(true)
            .setLocusId(LocusIdCompat(chat.chatId))
            .setCategories(setOf(SHARE_CATEGORY))
            .setRank(rank)
            .apply { if (person != null) setPerson(person) }
            .build()
    }

    private fun iconOf(chat: ShortcutChat): Int = if (chat.isGroup) R.drawable.ic_shortcut_group else R.drawable.ic_shortcut_chat

    private inline fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (e: IllegalStateException) {
            // Thrown while the user is locked (direct boot) or when the launcher rejects an update.
            SafeLogger.w(TAG, e) { "conversation shortcuts not updated" }
        } catch (e: IllegalArgumentException) {
            SafeLogger.w(TAG, e) { "conversation shortcut rejected" }
        }
    }

    companion object {
        /** Must match the `share-target` category in `res/xml/shortcuts.xml`. */
        const val SHARE_CATEGORY = "com.aether.messenger.category.SHARE_TARGET"
        private const val TAG = "ConversationShortcuts"
    }
}
