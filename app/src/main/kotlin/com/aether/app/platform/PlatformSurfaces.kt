package com.aether.app.platform

import com.aether.app.notifications.NotificationReadReconciler
import com.aether.app.platform.share.PendingShareStore
import com.aether.app.platform.shortcuts.ConversationShortcuts
import com.aether.app.platform.widget.WidgetRefresher
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Phases 178–179 — Android surfaces outside the app window (share-sheet and launcher shortcuts, home-screen widgets,
 * message notifications dismissed once read anywhere), kept in step with the database for the lifetime of a
 * registered session and cleared when that session ends.
 */
@Singleton
class PlatformSurfaces @Inject constructor(
    private val shortcuts: ConversationShortcuts,
    private val widgets: WidgetRefresher,
    private val pendingShare: PendingShareStore,
    private val notificationReads: NotificationReadReconciler,
) {
    fun start(scope: CoroutineScope) {
        scope.launch { notificationReads.run() }
        scope.launch { shortcuts.run() }
        scope.launch { widgets.run() }
        scope.launch {
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) {
                    pendingShare.clear()
                    shortcuts.clear()
                    widgets.refresh()
                }
            }
        }
    }
}
