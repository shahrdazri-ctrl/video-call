package com.aether.feature.chat.scheduled

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.aether.core.common.id.Ulid
import com.aether.core.designsystem.scaffold.AetherScaffold
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.sync.chat.MessageRepository
import com.aether.feature.chat.R
import com.aether.feature.chat.sheets.ChatSheet
import com.aether.feature.chat.sheets.DateTimePicker
import com.aether.feature.chat.sheets.SheetButton
import com.aether.feature.chat.sheets.SheetField
import com.aether.feature.chat.sheets.SheetTitle
import com.aether.feature.chat.ui.ChatTopBar
import com.aether.feature.chat.ui.EmptyNote
import com.aether.feature.chat.ui.rememberChatFormatters
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class ScheduledUi(val id: String, val text: String, val scheduledAtMillis: Long)

/** Phase 104 — the editable "Scheduled messages" tray of one chat. */
@HiltViewModel
class ScheduledViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val messages: MessageRepository,
) : ViewModel() {
    private val chatId: Ulid = Ulid.parse(requireNotNull(savedStateHandle.get<String>(ARG_CHAT_ID)))

    val items: StateFlow<ImmutableList<ScheduledUi>> = messages.observeScheduled(chatId).map { rows ->
        rows.mapNotNull { row ->
            val at = row.message.scheduledAt ?: return@mapNotNull null
            ScheduledUi(row.message.id.toString(), row.message.body.orEmpty(), at.toEpochMilli())
        }.sortedBy { it.scheduledAtMillis }.toImmutableList()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MILLIS), persistentListOf())

    fun sendNow(id: String) {
        viewModelScope.launch { messages.sendScheduledNow(Ulid.parse(id)) }
    }

    fun reschedule(id: String, at: Instant) {
        viewModelScope.launch { messages.reschedule(Ulid.parse(id), at) }
    }

    fun edit(id: String, text: String) {
        if (text.isBlank()) return
        viewModelScope.launch { messages.editScheduled(Ulid.parse(id), text.trim()) }
    }

    fun delete(id: String) {
        viewModelScope.launch { messages.deleteForMe(listOf(Ulid.parse(id))) }
    }

    companion object {
        const val ARG_CHAT_ID = "chatId"
        private const val STOP_MILLIS = 5_000L
    }
}

private sealed interface ScheduledSheet {
    data class Reschedule(val id: String) : ScheduledSheet

    data class Edit(val item: ScheduledUi) : ScheduledSheet
}

@Composable
fun ScheduledRoute(onBack: () -> Unit, viewModel: ScheduledViewModel = hiltViewModel()) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    ScheduledScreen(items, viewModel::sendNow, viewModel::reschedule, viewModel::edit, viewModel::delete, onBack)
}

@Composable
fun ScheduledScreen(
    items: ImmutableList<ScheduledUi>,
    onSendNow: (String) -> Unit,
    onReschedule: (String, Instant) -> Unit,
    onEdit: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onBack: () -> Unit,
    now: () -> Instant = Instant::now,
) {
    val formatters = rememberChatFormatters()
    var sheet by remember { mutableStateOf<ScheduledSheet?>(null) }
    val colors = AetherTheme.colors
    AetherScaffold(
        modifier = Modifier.testTag("scheduled"),
        topBar = { ChatTopBar(stringResource(R.string.chat_scheduled_title), onBack) },
        overlay = {
            ChatSheet(visible = sheet != null, onDismiss = { sheet = null }) {
                when (val current = sheet) {
                    is ScheduledSheet.Reschedule -> {
                        SheetTitle(stringResource(R.string.chat_scheduled_reschedule))
                        DateTimePicker(stringResource(R.string.chat_scheduled_save), now, onConfirm = {
                            onReschedule(current.id, it)
                            sheet = null
                        })
                    }
                    is ScheduledSheet.Edit -> {
                        var text by remember(current) { mutableStateOf(current.item.text) }
                        SheetTitle(stringResource(R.string.chat_scheduled_edit))
                        SheetField(text, stringResource(R.string.chat_composer_hint), "scheduled-edit-field") { text = it }
                        SheetButton(stringResource(R.string.chat_scheduled_save), enabled = text.isNotBlank(), onClick = {
                            onEdit(current.item.id, text)
                            sheet = null
                        })
                    }
                    null -> Unit
                }
            }
        },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (items.isEmpty()) item(key = "empty") { EmptyNote(stringResource(R.string.chat_scheduled_empty)) }
            items(items, key = { it.id }) { item ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).testTag("scheduled-${item.id}")) {
                    Text(
                        stringResource(R.string.chat_scheduled_for, formatters.dateTime(item.scheduledAtMillis)),
                        style = AetherTheme.typography.caption,
                        color = colors.accent,
                    )
                    Text(item.text, style = AetherTheme.typography.body, color = colors.ink)
                    Row {
                        IconButton(onClick = { onSendNow(item.id) }, modifier = Modifier.testTag("scheduled-send-${item.id}")) {
                            Icon(
                                Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(R.string.chat_scheduled_send_now),
                                tint = colors.ink,
                            )
                        }
                        IconButton(onClick = { sheet = ScheduledSheet.Reschedule(item.id) }) {
                            Icon(
                                Icons.Rounded.Schedule,
                                contentDescription = stringResource(R.string.chat_scheduled_reschedule),
                                tint = colors.ink,
                            )
                        }
                        IconButton(onClick = { sheet = ScheduledSheet.Edit(item) }) {
                            Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.chat_scheduled_edit), tint = colors.ink)
                        }
                        IconButton(onClick = { onDelete(item.id) }, modifier = Modifier.testTag("scheduled-delete-${item.id}")) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.chat_scheduled_delete),
                                tint = colors.error,
                            )
                        }
                    }
                }
            }
        }
    }
}
