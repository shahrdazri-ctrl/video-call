package com.aether.feature.home.data

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.time.Clock
import com.aether.core.database.dao.ChatDao
import com.aether.core.database.dao.StoryDao
import com.aether.core.database.dao.UserDao
import com.aether.core.designsystem.avatar.AvatarUiModel
import com.aether.core.designsystem.avatar.StoryRingState
import com.aether.core.sync.chat.ChatActivity
import com.aether.feature.home.model.ChatRowUi
import com.aether.feature.home.model.StoryChipUi
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** Everything the Home hub shows, straight from the encrypted database (plus ephemeral activity). */
data class HomeData(
    val rows: List<ChatRowUi>,
    val stories: List<StoryChipUi>,
    val archivedCount: Int,
    val totalUnread: Int,
    val self: AvatarUiModel? = null,
)

interface HomeRepository {
    fun observeHome(): Flow<HomeData>
}

/** Live, non-idle chat activity keyed by presence scope, then user id (backed by `PresenceRepository`). */
fun interface ChatActivitySource {
    fun observe(): Flow<Map<String, Map<String, ChatActivity>>>
}

/**
 * Offline-first: every value is a Room `Flow` (chat list with peer, last message, draft, group/channel; story
 * authors; badge counts) combined with live typing/recording from [ChatActivitySource]. A one-minute tick
 * re-evaluates time labels, mutes and story expiry. Mapping runs on the default dispatcher, never on Main.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RoomHomeRepository @Inject constructor(
    private val chats: ChatDao,
    private val stories: StoryDao,
    private val users: UserDao,
    private val activity: ChatActivitySource,
    private val clock: Clock,
    private val dispatchers: AetherDispatchers,
) : HomeRepository {
    override fun observeHome(): Flow<HomeData> = minutes().flatMapLatest { now ->
        val rows = combine(
            chats.observeChatList(archived = false, includeLocked = false),
            activity.observe(),
            users.observeSelf(),
        ) { items, live, self ->
            val mapper = ChatRowMapper(ZoneId.systemDefault(), Locale.getDefault())
            val perChat = items.mapNotNull { item ->
                ChatRowMapper.activityOf(item, live, self?.id)?.let { item.chat.id.toString() to it }
            }.toMap()
            val names = ChatRowMapper.nameIds(items, perChat).takeIf { it.isNotEmpty() }?.let { ids ->
                users.getAll(ids.toList()).associateBy { it.id }
            }.orEmpty()
            items.map { mapper.map(it, now, perChat[it.chat.id.toString()], names, self?.id) }
        }
        val storyChips = combine(stories.observeAuthors(now), users.observeSelf()) { authors, self ->
            val people = users.getAll(authors.map { it.authorUserId }).associateBy { it.id }
            authors.map { author ->
                val user = people[author.authorUserId]
                val isSelf = author.authorUserId == self?.id
                val name = user?.displayName?.takeIf { it.isNotBlank() } ?: user?.username?.let { "@$it" }.orEmpty()
                StoryChipUi(
                    authorId = author.authorUserId,
                    name = name,
                    avatar = AvatarUiModel(
                        id = author.authorUserId,
                        displayName = name.ifBlank { "?" },
                        imageUrl = user?.avatarLocalPath?.let { "file://$it" },
                        story = if (author.unseenCount > 0) StoryRingState.Unseen else StoryRingState.Seen,
                    ),
                    isSelf = isSelf,
                    unseen = author.unseenCount,
                )
            }
        }
        combine(
            rows,
            storyChips,
            chats.observeArchivedCount(),
            chats.observeTotalUnread(now),
            users.observeSelf(),
        ) { r, s, archived, unread, self ->
            val me = self?.let {
                AvatarUiModel(
                    id = it.id,
                    displayName = it.displayName.ifBlank { "?" },
                    imageUrl = it.avatarLocalPath?.let { path -> "file://$path" },
                )
            }
            HomeData(r, s, archived, unread, me)
        }
    }.distinctUntilChanged().flowOn(dispatchers.default)

    private fun minutes(): Flow<Instant> = flow {
        while (true) {
            emit(Instant.ofEpochMilli(clock.nowMillis()))
            delay(MINUTE_MS)
        }
    }

    private companion object {
        const val MINUTE_MS = 60_000L
    }
}
