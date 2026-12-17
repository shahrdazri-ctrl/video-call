package com.aether.feature.groups.create

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.sync.groups.ContactCandidate
import com.aether.core.sync.groups.GroupLimits
import com.aether.core.sync.groups.GroupRepository
import com.aether.core.sync.groups.NewGroup
import com.aether.feature.groups.common.GroupErrors
import com.aether.feature.groups.common.IconCompressor
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class ContactUi(
    val userId: String,
    val name: String,
    val username: String?,
    val avatarPath: String?,
)

enum class CreateGroupStep { Members, Details }

@Immutable
data class CreateGroupUiState(
    val step: CreateGroupStep = CreateGroupStep.Members,
    val query: String = "",
    val contacts: ImmutableList<ContactUi> = persistentListOf(),
    val selected: ImmutableList<ContactUi> = persistentListOf(),
    val name: String = "",
    val description: String = "",
    val icon: ImageBitmap? = null,
    val processingIcon: Boolean = false,
    val creating: Boolean = false,
    @StringRes val error: Int? = null,
    val createdGroupId: String? = null,
) {
    val selectedIds: Set<String> get() = selected.mapTo(HashSet()) { it.userId }
    val canContinue: Boolean get() = selected.isNotEmpty()
    val canCreate: Boolean get() = selected.isNotEmpty() && GroupLimits.validName(name) && !creating && !processingIcon
    val remainingSlots: Int get() = GroupLimits.MAX_MEMBERS - 1 - selected.size
}

/** Phase 110 — group creation: contact multi-select → name, icon, description → create. */
@HiltViewModel
class CreateGroupViewModel @Inject constructor(
    private val groups: GroupRepository,
    private val dispatchers: AetherDispatchers,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val form = MutableStateFlow(CreateGroupUiState())
    private var iconJpeg: ByteArray? = null

    val state: StateFlow<CreateGroupUiState> = combine(form, groups.observeContacts()) { current, contacts ->
        current.copy(contacts = filter(contacts, current.query).toImmutableList())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), CreateGroupUiState())

    fun onQueryChange(query: String) = form.update { it.copy(query = query) }

    fun onToggle(contact: ContactUi) = form.update { current ->
        val selected = if (current.selected.any { it.userId == contact.userId }) {
            current.selected.filterNot { it.userId == contact.userId }
        } else if (current.remainingSlots > 0) {
            current.selected + contact
        } else {
            return@update current
        }
        current.copy(selected = selected.toImmutableList())
    }

    fun onNext() = form.update { if (it.canContinue) it.copy(step = CreateGroupStep.Details) else it }

    fun onBackToMembers() = form.update { it.copy(step = CreateGroupStep.Members) }

    fun onNameChange(name: String) = form.update { it.copy(name = name.take(GroupLimits.MAX_NAME_LENGTH)) }

    fun onDescriptionChange(text: String) = form.update { it.copy(description = text.take(GroupLimits.MAX_DESCRIPTION_LENGTH)) }

    fun onErrorShown() = form.update { it.copy(error = null) }

    fun onIconPicked(uri: Uri) {
        form.update { it.copy(processingIcon = true) }
        viewModelScope.launch {
            runCatching {
                withContext(dispatchers.io) {
                    val jpeg = IconCompressor.compress(context.contentResolver, uri)
                    jpeg to BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size).asImageBitmap()
                }
            }.onSuccess { (jpeg, preview) ->
                iconJpeg = jpeg
                form.update { it.copy(icon = preview, processingIcon = false) }
            }.onFailure { error ->
                form.update { it.copy(processingIcon = false, error = GroupErrors.messageFor(error)) }
            }
        }
    }

    fun onRemoveIcon() {
        iconJpeg = null
        form.update { it.copy(icon = null) }
    }

    fun onCreate() {
        val current = form.value
        if (!current.canCreate) return
        form.update { it.copy(creating = true) }
        viewModelScope.launch {
            runCatching {
                groups.createGroup(
                    NewGroup(
                        name = current.name,
                        description = current.description,
                        memberIds = current.selected.map { it.userId },
                        avatarJpeg = iconJpeg,
                    ),
                )
            }.onSuccess { id ->
                form.update { it.copy(creating = false, createdGroupId = id.toString()) }
            }.onFailure { error ->
                form.update { it.copy(creating = false, error = GroupErrors.messageFor(error)) }
            }
        }
    }

    private fun filter(contacts: List<ContactCandidate>, query: String): List<ContactUi> {
        val needle = query.trim()
        return contacts.asSequence()
            .filter { needle.isEmpty() || it.displayName.contains(
                needle,
                ignoreCase = true,
            ) || it.username?.contains(needle, true) == true }
            .map { ContactUi(it.userId, it.displayName, it.username, it.avatarPath) }
            .toList()
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
