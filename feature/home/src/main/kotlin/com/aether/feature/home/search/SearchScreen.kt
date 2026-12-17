package com.aether.feature.home.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.avatar.AetherAvatar
import com.aether.core.designsystem.glass.AetherGlassSurface
import com.aether.core.designsystem.glass.LocalAetherHazeState
import com.aether.core.designsystem.glass.aetherGlassSource
import com.aether.core.designsystem.glass.rememberAetherGlassState
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.feature.home.R
import com.aether.feature.home.ui.kindLabel

object SearchTestTags {
    const val FIELD = "search-field"
    const val LIST = "search-list"
    const val IDLE = "search-idle"
    const val EMPTY = "search-empty"
    fun chip(filter: SearchFilter) = "search-chip-${filter.name}"
    fun person(id: String) = "search-person-$id"
    fun chat(id: String) = "search-chat-$id"
    fun message(id: String) = "search-message-$id"
    fun snippet(id: String) = "search-snippet-$id"
}

class SearchActions(
    val onBack: () -> Unit,
    val onQuery: (String) -> Unit,
    val onFilter: (SearchFilter) -> Unit,
    val onOpenChat: (chatId: String, messageId: String?) -> Unit,
    val onOpenPerson: (userId: String, chatId: String?) -> Unit,
)

/** Phase 088 — global instant search: a frosted search bar with chips over people, chats and message hits. */
@Composable
fun SearchScreen(state: SearchUiState, actions: SearchActions, modifier: Modifier = Modifier, autoFocus: Boolean = true) {
    val colors = AetherTheme.colors
    val haze = rememberAetherGlassState()
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val focus = remember { FocusRequester() }
    val density = LocalDensity.current
    var barHeight by remember { mutableStateOf(BAR_HEIGHT) }
    if (autoFocus) LaunchedEffect(Unit) { focus.requestFocus() }
    androidx.compose.runtime.CompositionLocalProvider(LocalAetherHazeState provides haze) {
        Box(modifier.fillMaxSize().background(colors.canvas)) {
            LazyColumn(
                Modifier.fillMaxSize().aetherGlassSource(haze).testTag(SearchTestTags.LIST),
                contentPadding = PaddingValues(top = barHeight, bottom = insets.calculateBottomPadding() + 24.dp),
            ) {
                when {
                    state.idle -> item(key = "idle") { Hint(stringResource(R.string.search_idle), SearchTestTags.IDLE) }
                    state.noResults -> item(key = "empty") {
                        Hint(stringResource(R.string.search_empty, state.query.trim()), SearchTestTags.EMPTY)
                    }
                    else -> results(state, actions)
                }
            }
            AetherGlassSurface(
                Modifier.fillMaxWidth().onSizeChanged { barHeight = with(density) { it.height.toDp() } },
                shape = RectangleShape,
            ) {
                Column(Modifier.padding(top = insets.calculateTopPadding())) {
                    Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = actions.onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.search_back), tint = colors.ink)
                        }
                        val placeholder = state.scopedTitle?.let { stringResource(R.string.search_in_chat, it) }
                            ?: stringResource(R.string.search_placeholder)
                        OutlinedTextField(
                            value = state.query,
                            onValueChange = actions.onQuery,
                            placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            textStyle = AetherTheme.typography.body.copy(color = colors.ink),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp)
                                .focusRequester(focus)
                                .semantics { contentDescription = placeholder }
                                .testTag(SearchTestTags.FIELD),
                        )
                    }
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SearchFilter.entries.forEach { chip ->
                            FilterChip(
                                selected = state.filter == chip,
                                onClick = { actions.onFilter(chip) },
                                label = { Text(filterLabel(chip)) },
                                modifier = Modifier.testTag(SearchTestTags.chip(chip)),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.results(state: SearchUiState, actions: SearchActions) {
    if (state.people.isNotEmpty()) {
        item(key = "people-header") { Section(R.string.search_people) }
        items(state.people, key = { "p-${it.userId}" }) { person ->
            ResultRow(
                title = person.name,
                subtitle = person.username?.let { "@$it" },
                avatar = { AetherAvatar(person.avatar, size = 44.dp, contentDescription = null) },
                tag = SearchTestTags.person(person.userId),
                onClick = { actions.onOpenPerson(person.userId, person.chatId) },
            )
        }
    }
    if (state.chats.isNotEmpty()) {
        item(key = "chats-header") { Section(R.string.search_chats) }
        items(state.chats, key = { "c-${it.chatId}" }) { chat ->
            ResultRow(
                title = chat.title,
                subtitle = null,
                avatar = { AetherAvatar(chat.avatar, size = 44.dp, contentDescription = null) },
                tag = SearchTestTags.chat(chat.chatId),
                onClick = { actions.onOpenChat(chat.chatId, null) },
            )
        }
    }
    if (state.messages.isNotEmpty()) {
        item(key = "messages-header") { Section(R.string.search_messages) }
        items(state.messages, key = { "m-${it.id}" }) { message -> MessageResult(message, actions) }
    }
}

@Composable
private fun Section(title: Int) {
    Text(
        stringResource(title),
        style = AetherTheme.typography.labelSmall,
        color = AetherTheme.colors.inkSecondary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
    )
}

@Composable
private fun ResultRow(title: String, subtitle: String?, avatar: @Composable () -> Unit, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        avatar()
        Column {
            Text(
                title,
                style = AetherTheme.typography.bodyEmphasis,
                color = AetherTheme.colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            subtitle?.let { Text(it, style = AetherTheme.typography.bodySmall, color = AetherTheme.colors.inkSecondary, maxLines = 1) }
        }
    }
}

@Composable
private fun MessageResult(message: MessageResultUi, actions: SearchActions) {
    val colors = AetherTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clickable { actions.onOpenChat(message.chatId, message.id) }
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag(SearchTestTags.message(message.id)),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                message.chatTitle,
                style = AetherTheme.typography.bodyEmphasis,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(message.time, style = AetherTheme.typography.timestamp, color = colors.inkTertiary)
        }
        Text(
            highlighted(message),
            style = AetherTheme.typography.bodySmall,
            color = colors.inkSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(SearchTestTags.snippet(message.id)),
        )
    }
}

@Composable
private fun highlighted(message: MessageResultUi): AnnotatedString {
    val colors = AetherTheme.colors
    val body = message.text.ifBlank { kindLabel(message.kind) }
    val prefix = message.sender?.let { "$it: " }.orEmpty()
    val match = SpanStyle(fontWeight = FontWeight.SemiBold, color = colors.ink, background = colors.accent.copy(alpha = MATCH_ALPHA))
    return buildAnnotatedString {
        if (prefix.isNotEmpty()) {
            pushStyle(SpanStyle(color = colors.ink))
            append(prefix)
            pop()
        }
        append(body)
        if (message.text.isNotBlank()) {
            message.matches.forEach { range ->
                if (range.first >= 0 && range.last < body.length) {
                    addStyle(match, prefix.length + range.first, prefix.length + range.last + 1)
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String, tag: String) {
    Text(
        text,
        style = AetherTheme.typography.body,
        color = AetherTheme.colors.inkSecondary,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(32.dp).testTag(tag),
    )
}

@Composable
private fun filterLabel(filter: SearchFilter): String = stringResource(
    when (filter) {
        SearchFilter.Photos -> R.string.search_filter_photos
        SearchFilter.Videos -> R.string.search_filter_videos
        SearchFilter.Links -> R.string.search_filter_links
        SearchFilter.Documents -> R.string.search_filter_documents
        SearchFilter.Audio -> R.string.search_filter_audio
        SearchFilter.Unread -> R.string.search_filter_unread
    },
)

private val BAR_HEIGHT = 128.dp
private const val MATCH_ALPHA = 0.22f
