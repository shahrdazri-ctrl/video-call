package com.aether.core.sync.chat

import com.aether.core.common.id.Ulid
import java.time.Instant

/**
 * Consulted by [MessageRepository.send] before a message is queued (Phase 111): group permissions and Slow Mode live
 * in `:core:sync`'s groups package, chat sends stay unaware of them. The verdict is always persisted — a denied send
 * is stored as FAILED and a throttled one is scheduled for the moment Slow Mode allows it — so the UI keeps observing
 * the database and never needs an error path.
 */
fun interface OutgoingGuard {
    suspend fun check(chatId: Ulid, content: OutgoingContent, at: Instant): Verdict

    sealed interface Verdict {
        data object Allowed : Verdict

        /** Slow Mode: the message may leave the device at [notBefore]. */
        data class Delayed(val notBefore: Instant) : Verdict

        /** The sender may not post this kind of content here; [reason] is machine-readable. */
        data class Denied(val reason: String) : Verdict
    }

    companion object {
        val ALLOW_ALL = OutgoingGuard { _, _, _ -> Verdict.Allowed }
    }
}
