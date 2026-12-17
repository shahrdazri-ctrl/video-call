package com.aether.feature.settings.diagnostics

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aether.core.common.diagnostics.CrashReportStore
import com.aether.core.common.diagnostics.StoredCrashReport
import com.aether.core.common.dispatchers.AetherDispatchers
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One stored report as listed on the screen; [json] is the exact text that would be shared. */
@Immutable
data class CrashReportItem(val id: String, val exceptionType: String, val occurredAtEpochMillis: Long, val json: String)

@Immutable
data class DiagnosticsUiState(
    val loaded: Boolean = false,
    val optedIn: Boolean = false,
    val reports: ImmutableList<CrashReportItem> = persistentListOf(),
    /** Report open for inspection, or null for the list. */
    val inspecting: CrashReportItem? = null,
)

/**
 * Phase 193 — opt-in switch, local report list, verbatim JSON inspection, delete and share. The file-backed
 * [CrashReportStore] is the source of truth: every action writes to it on the I/O dispatcher and the state is
 * re-read from disk afterwards.
 */
@HiltViewModel
class DiagnosticsViewModel @Inject constructor(
    private val store: CrashReportStore,
    private val dispatchers: AetherDispatchers,
) : ViewModel() {
    private val _state = MutableStateFlow(DiagnosticsUiState())
    val state: StateFlow<DiagnosticsUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun setOptedIn(enabled: Boolean) = mutate { store.setOptedIn(enabled) }

    fun inspect(id: String) = _state.update { s -> s.copy(inspecting = s.reports.firstOrNull { it.id == id }) }

    fun closeInspection() = _state.update { it.copy(inspecting = null) }

    fun delete(id: String) = mutate { store.delete(id) }

    fun deleteAll() = mutate { store.clear() }

    fun refresh() = mutate {}

    private fun mutate(action: () -> Unit) {
        viewModelScope.launch {
            val (optedIn, reports) = withContext(dispatchers.io) {
                action()
                store.isOptedIn() to store.list().map(::toItem).toImmutableList()
            }
            _state.update { s ->
                s.copy(
                    loaded = true,
                    optedIn = optedIn,
                    reports = reports,
                    inspecting = s.inspecting?.let { open -> reports.firstOrNull { it.id == open.id } },
                )
            }
        }
    }

    private fun toItem(stored: StoredCrashReport) = CrashReportItem(
        id = stored.report.id,
        exceptionType = stored.report.exception.type.substringAfterLast('.'),
        occurredAtEpochMillis = stored.report.occurredAtEpochMinute * MILLIS_PER_MINUTE,
        json = stored.json,
    )

    private companion object {
        const val MILLIS_PER_MINUTE = 60_000L
    }
}
