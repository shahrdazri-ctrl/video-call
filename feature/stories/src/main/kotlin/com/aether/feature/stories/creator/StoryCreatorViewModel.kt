package com.aether.feature.stories.creator

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aether.core.common.log.SafeLogger
import com.aether.core.database.model.AudienceListType
import com.aether.core.database.model.StoryAudience
import com.aether.core.media.editor.EditorDocument
import com.aether.core.sync.stories.StoryDraft
import com.aether.core.sync.stories.StoryRules
import com.aether.feature.stories.R
import com.aether.feature.stories.common.StoryFont
import com.aether.feature.stories.common.StoryGradient
import com.aether.feature.stories.viewer.StoryPlayback
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Creator studio (Phase 163): text cards with font + gradient, or a photo from the Photo Picker / CameraX with
 * drawing and text overlays (the `:core:media` editor), shared with one of the four story audiences.
 */
@HiltViewModel
class StoryCreatorViewModel @Inject constructor(private val studio: StoryStudio) : ViewModel() {
    private val mutable = MutableStateFlow(StoryCreatorUiState())
    val state: StateFlow<StoryCreatorUiState> = mutable.asStateFlow()

    private val finished = Channel<Unit>(Channel.CONFLATED)

    /** Emits once the story was saved locally and queued for fan-out. */
    val posted: Flow<Unit> = finished.receiveAsFlow()

    init {
        viewModelScope.launch {
            combine(
                studio.audience(AudienceListType.EXCEPT),
                studio.audience(AudienceListType.CLOSE_FRIENDS),
                studio.audience(AudienceListType.ONLY_SHARE_WITH),
            ) { except, close, only -> Triple(except.size, close.size, only.size) }
                .collect { (except, close, only) ->
                    mutable.update { it.copy(exceptCount = except, closeFriendsCount = close, onlyCount = only) }
                }
        }
    }

    fun onMode(mode: CreatorMode) = mutable.update { it.copy(mode = mode) }

    fun onText(text: String) = mutable.update { it.copy(text = text.take(StoryRules.MAX_TEXT_LENGTH)) }

    fun onFont(font: StoryFont) = mutable.update { it.copy(font = font) }

    fun onGradient(gradient: StoryGradient) = mutable.update { it.copy(gradient = gradient) }

    fun onPhotoChosen(uri: String) {
        val previous = mutable.value.photo
        mutable.update { it.copy(mode = CreatorMode.Photo, photo = StudioPhotoUi(uri, uri, edited = false), error = null) }
        previous?.let(::release)
    }

    fun onVideoRejected() = mutable.update { it.copy(error = R.string.studio_error_video) }

    fun onCameraDenied() = mutable.update { it.copy(error = R.string.studio_error_camera) }

    /** Applies the editor's result (each edit starts from the original): an unedited document shows the original. */
    fun onEdited(document: EditorDocument) {
        val photo = mutable.value.photo ?: return
        if (!document.isEdited) {
            mutable.update { it.copy(photo = photo.copy(displayUri = photo.sourceUri, edited = false)) }
            release(photo)
            return
        }
        mutable.update { it.copy(preparing = true) }
        viewModelScope.launch {
            try {
                val rendered = studio.render(photo.sourceUri, document)
                mutable.update { it.copy(photo = photo.copy(displayUri = rendered, edited = true), preparing = false) }
                release(photo)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SafeLogger.w(TAG, e) { "story overlay render failed" }
                mutable.update { it.copy(preparing = false, error = R.string.studio_error_photo) }
            }
        }
    }

    fun onRemovePhoto() {
        val photo = mutable.value.photo ?: return
        mutable.update { it.copy(photo = null) }
        release(photo)
    }

    fun onChooseAudience(open: Boolean) = mutable.update { it.copy(choosingAudience = open, editingList = null) }

    fun onAudience(audience: StoryAudience) {
        mutable.update { it.copy(audience = audience) }
        val list = StoryCreatorUiState.listOf(audience) ?: return
        val state = mutable.value
        if ((state.countOf(audience) ?: 0) == 0 && audience != StoryAudience.CONTACTS_EXCEPT) onEditList(list)
    }

    fun onEditList(type: AudienceListType) {
        viewModelScope.launch {
            val contacts = studio.contacts().first().map {
                StudioContactUi(it.id, StoryPlayback.avatarOf(it.id, it))
            }
            val members = studio.audience(type).first().toPersistentSet()
            mutable.update {
                it.copy(choosingAudience = true, editingList = AudienceListEditorUi(type, contacts.toImmutableList(), members))
            }
        }
    }

    fun onToggleMember(userId: String) = mutable.update { state ->
        val editor = state.editingList ?: return@update state
        val members = editor.selected.toPersistentSet()
        state.copy(editingList = editor.copy(selected = if (userId in members) members.remove(userId) else members.add(userId)))
    }

    fun onCancelList() = mutable.update { it.copy(editingList = null) }

    fun onSaveList() {
        val editor = mutable.value.editingList ?: return
        viewModelScope.launch {
            studio.saveAudience(editor.type, editor.selected)
            mutable.update { it.copy(editingList = null) }
        }
    }

    fun onDismissError() = mutable.update { it.copy(error = null) }

    fun onPost() {
        val state = mutable.value
        if (!state.canPost) return
        mutable.update { it.copy(posting = true, error = null) }
        viewModelScope.launch {
            try {
                studio.post(draftOf(state))
                state.photo?.let(::release)
                finished.trySend(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SafeLogger.w(TAG, e) { "story could not be posted" }
                mutable.update { it.copy(posting = false, error = R.string.studio_error_post) }
            }
        }
    }

    private suspend fun draftOf(state: StoryCreatorUiState): StoryDraft = when (state.mode) {
        CreatorMode.Text -> StoryDraft(
            audience = state.audience,
            text = state.text.trim(),
            styleSpec = state.gradient.style(state.font).encode(),
        )
        CreatorMode.Photo -> StoryDraft(
            audience = state.audience,
            text = state.text.trim().takeIf { it.isNotEmpty() },
            media = studio.prepare(checkNotNull(state.photo).displayUri),
        )
    }

    private fun release(photo: StudioPhotoUi) {
        if (!photo.edited) return
        viewModelScope.launch { studio.discard(photo.displayUri) }
    }

    private companion object {
        const val TAG = "StoryCreator"
    }
}
