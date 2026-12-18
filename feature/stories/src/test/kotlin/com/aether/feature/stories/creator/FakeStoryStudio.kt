package com.aether.feature.stories.creator

import com.aether.core.database.entity.UserEntity
import com.aether.core.database.model.AudienceListType
import com.aether.core.media.editor.EditorDocument
import com.aether.core.sync.stories.StoryDraft
import com.aether.core.sync.stories.StoryDraftMedia
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** In-memory [StoryStudio] recording what the studio asked for. */
class FakeStoryStudio : StoryStudio {
    val people = MutableStateFlow<List<UserEntity>>(emptyList())
    val lists = MutableStateFlow<Map<AudienceListType, Set<String>>>(emptyMap())
    val rendered = mutableListOf<Pair<String, EditorDocument>>()
    val prepared = mutableListOf<String>()
    val posted = mutableListOf<StoryDraft>()
    val discarded = mutableListOf<String>()
    var failPost = false
    var failRender = false

    fun contact(id: String, name: String) = UserEntity(id, displayName = name, isContact = true, createdAt = EPOCH, updatedAt = EPOCH)

    override fun contacts(): Flow<List<UserEntity>> = people

    override fun audience(type: AudienceListType): Flow<List<String>> = lists.map { it[type].orEmpty().sorted() }

    override suspend fun saveAudience(type: AudienceListType, userIds: Set<String>) {
        lists.value = lists.value + (type to userIds)
    }

    override suspend fun render(source: String, edit: EditorDocument): String {
        if (failRender) throw IOException("decode failed")
        rendered += source to edit
        return "file:///edits/${rendered.size}.jpg"
    }

    override suspend fun prepare(photo: String): StoryDraftMedia {
        prepared += photo
        return StoryDraftMedia(File("main.webp"), File("preview.webp"), "image/webp", 1080, 1920, byteArrayOf(1, 2))
    }

    override suspend fun post(draft: StoryDraft) {
        if (failPost) throw IOException("disk full")
        posted += draft
    }

    override suspend fun discard(rendered: String) {
        discarded += rendered
    }

    private companion object {
        val EPOCH: Instant = Instant.EPOCH
    }
}
