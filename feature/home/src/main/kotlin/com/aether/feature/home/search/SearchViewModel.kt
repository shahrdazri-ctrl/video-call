package com.aether.feature.home.search

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Phase 088 — instant search. Keystrokes are coalesced for one frame ([DEBOUNCE_MS]) and a newer request cancels
 * the one in flight, so results always match the field. The route's `chatId` scopes the search to one chat.
 */
@OptIn(FlowPreview::class)
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val search: GlobalSearch,
    savedState: SavedStateHandle,
) : ViewModel() {
    private val chatId: String? = savedState.get<String>(KEY_CHAT)
    private val query = MutableStateFlow(savedState.get<String>(KEY_QUERY).orEmpty())
    private val filter = MutableStateFlow<SearchFilter?>(null)
    private val _state = MutableStateFlow(SearchUiState(query = query.value))
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    init {
        chatId?.let { id -> viewModelScope.launch { _state.update { it.copy(scopedTitle = search.scopeTitle(id)) } } }
        viewModelScope.launch {
            combine(query.debounce(DEBOUNCE_MS), filter) { text, chip -> SearchRequest(text, chip, chatId) }
                .distinctUntilChanged()
                .collectLatest { request ->
                    if (request.text.isBlank() && request.filter == null) {
                        _state.update {
                            it.copy(
                                searching = false,
                                people = persistentListOf(),
                                chats = persistentListOf(),
                                messages = persistentListOf(),
                            )
                        }
                        return@collectLatest
                    }
                    _state.update { it.copy(searching = true) }
                    val results = search.search(request)
                    _state.update {
                        it.copy(
                            searching = false,
                            people = results.people.toImmutableList(),
                            chats = results.chats.toImmutableList(),
                            messages = results.messages.toImmutableList(),
                        )
                    }
                }
        }
        viewModelScope.launch { query.collect { savedState[KEY_QUERY] = it } }
    }

    fun onQuery(text: String) {
        query.value = text
        _state.update { it.copy(query = text) }
    }

    /** Selecting the active chip clears it. */
    fun onFilter(chip: SearchFilter) {
        val next = chip.takeUnless { filter.value == it }
        filter.value = next
        _state.update { it.copy(filter = next) }
    }

    companion object {
        const val DEBOUNCE_MS = 16L
        private const val KEY_CHAT = "chatId"
        private const val KEY_QUERY = "search.query"
    }
}
