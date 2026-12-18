package com.aether.app.platform.widget

import android.content.Context
import androidx.glance.appwidget.updateAll
import com.aether.core.common.log.SafeLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce

/**
 * Re-renders placed widgets when their data changes. A widget whose Glance session is alive already follows the flow
 * itself; this restarts sessions that the system has ended, batching bursts of database writes.
 */
@Singleton
class WidgetRefresher @Inject constructor(
    @ApplicationContext private val context: Context,
    private val data: ChatsWidgetData,
) {
    @OptIn(FlowPreview::class)
    suspend fun run() {
        data.observe().debounce(DEBOUNCE_MS).collect { refresh() }
    }

    suspend fun refresh() {
        try {
            ChatsWidget().updateAll(context)
            QuickVoiceNoteWidget().updateAll(context)
        } catch (e: IllegalStateException) {
            SafeLogger.w(TAG, e) { "widget refresh skipped" }
        }
    }

    private companion object {
        const val TAG = "WidgetRefresher"
        const val DEBOUNCE_MS = 750L
    }
}
