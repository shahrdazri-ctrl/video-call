package com.aether.core.sync.stories

import com.aether.core.common.id.Ulid
import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.Clock
import com.aether.core.database.dao.DbMetaDao
import com.aether.core.database.dao.StoryDao
import com.aether.core.database.dao.UserDao
import com.aether.core.database.entity.DbMetaEntity
import com.aether.core.database.model.AudienceListType
import com.aether.core.database.model.StoryAudience
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Sender-Key distributions of our own stories (Phase 161). Each audience family has one long-lived distribution id
 * (a random ULID kept in `db_meta`), so a story is encrypted once and the SKDM is sent once per device and chain:
 *
 * * **contacts** — "All contacts" and "Contacts except…" (the exception list only narrows the same family),
 * * **close friends**, and
 * * **selected** — "Only share with…".
 *
 * Whenever a story's resolved audience lacks someone who was in the previous audience of that distribution, its epoch
 * grows; [com.aether.core.sync.fanout.SenderKeyDistributor] then rotates the chain before sealing, so a removed viewer
 * cannot decrypt anything posted afterwards.
 */
class StoryDistributions(private val meta: DbMetaDao, private val ulids: UlidGenerator, private val clock: Clock) {
    private val lock = Mutex()

    enum class Family { CONTACTS, CLOSE_FRIENDS, SELECTED }

    suspend fun distribution(audience: StoryAudience): Ulid = lock.withLock {
        val key = DIST_PREFIX + familyOf(audience).name.lowercase()
        meta.get(key)?.value?.let(Ulid::parseOrNull) ?: ulids.next().also { put(key, it.toString()) }
    }

    /** Whether [distribution] is one of ours (its epoch is then decided here, not by the group policy). */
    suspend fun owns(distribution: Ulid): Boolean =
        Family.entries.any { meta.get(DIST_PREFIX + it.name.lowercase())?.value == distribution.toString() }

    suspend fun epoch(distribution: Ulid): Long = meta.get(EPOCH_PREFIX + distribution)?.value?.toLongOrNull() ?: 0L

    /**
     * Records the audience a story of [distribution] is about to be sealed for. Returns `true` when it shrank (someone
     * previously in it is no longer), which bumps the epoch and therefore rotates the chain.
     */
    suspend fun recordAudience(distribution: Ulid, users: Collection<String>): Boolean = lock.withLock {
        val current = users.toSortedSet()
        val previous = meta.get(MEMBERS_PREFIX + distribution)?.value?.split(',')?.filter { it.isNotEmpty() }?.toSet().orEmpty()
        val shrank = (previous - current).isNotEmpty()
        if (shrank) put(EPOCH_PREFIX + distribution, (epoch(distribution) + 1).toString())
        if (shrank || previous != current) put(MEMBERS_PREFIX + distribution, current.joinToString(","))
        shrank
    }

    private suspend fun put(key: String, value: String) = meta.put(DbMetaEntity(key, value, Instant.ofEpochMilli(clock.nowMillis())))

    companion object {
        private const val DIST_PREFIX = "story.dist."
        private const val EPOCH_PREFIX = "story.epoch."
        private const val MEMBERS_PREFIX = "story.members."

        fun familyOf(audience: StoryAudience): Family = when (audience) {
            StoryAudience.CLOSE_FRIENDS -> Family.CLOSE_FRIENDS
            StoryAudience.ONLY_SHARE_WITH -> Family.SELECTED
            StoryAudience.ALL_CONTACTS, StoryAudience.CONTACTS_EXCEPT, StoryAudience.UNKNOWN -> Family.CONTACTS
        }
    }
}

/** Resolves a story audience to the accounts it is fanned out to: never ourselves, never a blocked user. */
class StoryAudienceResolver(private val users: UserDao, private val stories: StoryDao) {
    suspend fun recipients(audience: StoryAudience, self: String): List<String> {
        val ids = when (audience) {
            StoryAudience.ALL_CONTACTS, StoryAudience.UNKNOWN -> contacts()
            StoryAudience.CONTACTS_EXCEPT -> contacts() - stories.audience(AudienceListType.EXCEPT).toSet()
            StoryAudience.CLOSE_FRIENDS -> stories.audience(AudienceListType.CLOSE_FRIENDS)
            StoryAudience.ONLY_SHARE_WITH -> stories.audience(AudienceListType.ONLY_SHARE_WITH)
        }.filter { it != self }.distinct()
        if (ids.isEmpty()) return emptyList()
        val blocked = ids.chunked(QUERY_CHUNK).flatMap { users.getAll(it) }.filter { it.isBlocked }.map { it.id }.toSet()
        return ids.filter { it !in blocked }.sorted()
    }

    private suspend fun contacts(): List<String> = users.observeContacts().first().map { it.id }

    private companion object {
        /** SQLite's default bound-parameter limit is 999. */
        const val QUERY_CHUNK = 900
    }
}
