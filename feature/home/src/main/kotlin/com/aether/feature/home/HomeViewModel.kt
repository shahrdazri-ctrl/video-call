package com.aether.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aether.feature.home.data.HomeRepository
import com.aether.feature.home.model.HomeUiState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Phase 085 — the Home hub: pinned section, chat list and story strip, all observed from Room. */
@HiltViewModel
class HomeViewModel @Inject constructor(repository: HomeRepository) : ViewModel() {
    val state: StateFlow<HomeUiState> = repository.observeHome().map { data ->
        HomeUiState(
            loading = false,
            pinned = data.rows.filter { it.pinned }.toImmutableList(),
            chats = data.rows.filterNot { it.pinned }.toImmutableList(),
            stories = data.stories.toImmutableList(),
            archivedCount = data.archivedCount,
            totalUnread = data.totalUnread,
            self = data.self,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), HomeUiState())

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
