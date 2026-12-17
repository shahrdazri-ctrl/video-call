package com.aether.feature.chat.info

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.aether.core.designsystem.glass.AetherGlassSurface
import com.aether.core.designsystem.scaffold.AetherScaffold
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.sync.chat.ChatRepository
import com.aether.core.sync.chat.SafetyNumberRepository
import com.aether.feature.chat.R
import com.aether.feature.chat.sheets.SheetButton
import com.aether.feature.chat.ui.ChatTopBar
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class SafetyNumberUiState(
    val name: String = "",
    /** 12 groups of 5 digits; empty while there is no session with the contact. */
    val groups: ImmutableList<String> = persistentListOf(),
    val isVerified: Boolean = false,
    val loaded: Boolean = false,
)

/** Phase 098 — safety-number card: compare the 60 digits out of band and mark the contact verified. */
@HiltViewModel
class SafetyNumberViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    chats: ChatRepository,
    private val safety: SafetyNumberRepository,
) : ViewModel() {
    private val userId: String = requireNotNull(savedStateHandle.get<String>(ContactInfoViewModel.ARG_USER_ID))
    private val groups = MutableStateFlow<ImmutableList<String>?>(null)

    init {
        viewModelScope.launch { groups.value = safety.safetyNumber(userId)?.displayGroups.orEmpty().toImmutableList() }
    }

    val state: StateFlow<SafetyNumberUiState> = combine(chats.observeUser(userId), groups) { user, g ->
        SafetyNumberUiState(user?.displayName ?: userId, g ?: persistentListOf(), user?.identityVerified == true, g != null)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MILLIS), SafetyNumberUiState())

    fun setVerified(verified: Boolean) {
        viewModelScope.launch { safety.setVerified(userId, verified) }
    }

    private companion object {
        const val STOP_MILLIS = 5_000L
    }
}

@Composable
fun SafetyNumberRoute(onBack: () -> Unit, viewModel: SafetyNumberViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SafetyNumberScreen(state, viewModel::setVerified, onBack)
}

@Composable
fun SafetyNumberScreen(state: SafetyNumberUiState, onSetVerified: (Boolean) -> Unit, onBack: () -> Unit) {
    val colors = AetherTheme.colors
    val clipboard = LocalClipboardManager.current
    AetherScaffold(
        modifier = Modifier.testTag("safety-number"),
        topBar = { ChatTopBar(stringResource(R.string.chat_safety_title), onBack) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(
                top = padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding(),
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.chat_safety_explainer, state.name),
                style = AetherTheme.typography.bodySmall,
                color = colors.inkSecondary,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            if (state.loaded && state.groups.isEmpty()) {
                Text(
                    stringResource(R.string.chat_safety_unavailable),
                    style = AetherTheme.typography.body,
                    color = colors.ink,
                    modifier = Modifier.padding(20.dp),
                )
                return@Column
            }
            AetherGlassSurface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.fillMaxWidth().padding(20.dp).testTag("safety-digits"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.groups.chunked(GROUPS_PER_ROW).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            row.forEach { Text(it, style = AetherTheme.typography.safetyNumber, color = colors.ink) }
                        }
                    }
                    IconButton(onClick = { clipboard.setText(AnnotatedString(state.groups.joinToString(" "))) }) {
                        Icon(
                            Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(R.string.chat_safety_copy),
                            tint = colors.inkSecondary,
                        )
                    }
                }
            }
            SheetButton(
                stringResource(if (state.isVerified) R.string.chat_safety_clear_verified else R.string.chat_safety_mark_verified),
                enabled = state.groups.isNotEmpty(),
                onClick = { onSetVerified(!state.isVerified) },
                modifier = Modifier.testTag("safety-toggle"),
            )
        }
    }
}

private const val GROUPS_PER_ROW = 4
