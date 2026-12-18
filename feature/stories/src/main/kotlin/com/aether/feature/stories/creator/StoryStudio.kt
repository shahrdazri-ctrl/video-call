package com.aether.feature.stories.creator

import android.net.Uri
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.database.dao.UserDao
import com.aether.core.database.entity.UserEntity
import com.aether.core.database.model.AudienceListType
import com.aether.core.media.editor.EditorDocument
import com.aether.core.media.editor.PhotoEditorRenderer
import com.aether.core.media.image.ImageSendQuality
import com.aether.core.media.pipeline.OutgoingMediaPipeline
import com.aether.core.sync.stories.StoryDraft
import com.aether.core.sync.stories.StoryDraftMedia
import com.aether.core.sync.stories.StoryRepository
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** The studio's data seam: contacts and audience lists from Room, photo flattening/transcoding, and posting. */
interface StoryStudio {
    fun contacts(): Flow<List<UserEntity>>

    fun audience(type: AudienceListType): Flow<List<String>>

    suspend fun saveAudience(type: AudienceListType, userIds: Set<String>)

    /** Flattens the overlay [edit] onto [source] (when present) and returns its file URI. */
    suspend fun render(source: String, edit: EditorDocument): String

    /** Transcodes [photo] to the story tier plus its micro-preview and ThumbHash. */
    suspend fun prepare(photo: String): StoryDraftMedia

    /** Persists and queues the story; temporary files of [draft] are removed afterwards. */
    suspend fun post(draft: StoryDraft)

    /** Deletes a flattened edit produced by [render] once it is no longer shown. */
    suspend fun discard(rendered: String)
}

class DefaultStoryStudio @Inject constructor(
    private val repository: StoryRepository,
    private val users: UserDao,
    private val pipeline: OutgoingMediaPipeline,
    private val renderer: PhotoEditorRenderer,
    private val dispatchers: AetherDispatchers,
) : StoryStudio {
    override fun contacts(): Flow<List<UserEntity>> = users.observeContacts()

    override fun audience(type: AudienceListType): Flow<List<String>> = repository.observeAudience(type)

    override suspend fun saveAudience(type: AudienceListType, userIds: Set<String>) {
        repository.setAudience(type, userIds)
    }

    override suspend fun render(source: String, edit: EditorDocument): String =
        Uri.fromFile(renderer.render(Uri.parse(source), edit).file).toString()

    override suspend fun prepare(photo: String): StoryDraftMedia {
        val prepared = pipeline.prepareImage(Uri.parse(photo), ImageSendQuality.STANDARD)
        return StoryDraftMedia(
            file = prepared.main.file,
            previewFile = prepared.microPreview.file,
            mimeType = prepared.main.mimeType,
            width = prepared.main.width,
            height = prepared.main.height,
            thumbHash = prepared.placeholder.thumbHash,
        )
    }

    override suspend fun post(draft: StoryDraft) {
        try {
            repository.post(draft)
        } finally {
            draft.media?.let { media ->
                withContext(dispatchers.io) { listOfNotNull(media.file, media.previewFile).forEach(File::delete) }
            }
        }
    }

    override suspend fun discard(rendered: String) {
        val uri = Uri.parse(rendered)
        if (uri.scheme != "file") return
        withContext(dispatchers.io) { uri.path?.let { File(it).delete() } }
    }
}
