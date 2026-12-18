package com.aether.core.crypto.secure

import android.app.Activity
import android.os.Build
import android.view.Window
import android.view.WindowManager
import com.aether.core.crypto.applock.RecentsPrivacy
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Inputs that decide whether the window must carry FLAG_SECURE. */
data class SecureWindowPolicy(
    val globalScreenSecurity: Boolean = false,
    val secureChatIds: Set<String> = emptySet(),
    val visibleChatId: String? = null,
    /** Chat screens currently on the back stack's visible entries (a multiset: a chat and its thread both count). */
    val openChatIds: List<String> = emptyList(),
    /** Number of open view-once viewers and other sensitive surfaces (always secure while > 0). */
    val viewOnceViewers: Int = 0,
    val hideInRecents: Boolean = true,
) {
    fun requiresFlagSecure(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        globalScreenSecurity ||
            (visibleChatId != null && visibleChatId in secureChatIds) ||
            openChatIds.any { it in secureChatIds } ||
            viewOnceViewers > 0 ||
            RecentsPrivacy.plan(hideInRecents, sdkInt).requiresFlagSecure
}

/**
 * Phase 055 — single owner of FLAG_SECURE: per-chat and global screenshot/recording blocking, forced
 * while a view-once viewer is open, and combined with the Recents-thumbnail policy (Phase 053) so no
 * component ever clears a flag another one still needs.
 */
@Singleton
class SecureWindowController @Inject constructor() {
    private val _policy = MutableStateFlow(SecureWindowPolicy())
    val policy: StateFlow<SecureWindowPolicy> = _policy.asStateFlow()

    fun setGlobal(enabled: Boolean) = _policy.update { it.copy(globalScreenSecurity = enabled) }

    fun setChatSecure(chatId: String, enabled: Boolean) =
        _policy.update { it.copy(secureChatIds = if (enabled) it.secureChatIds + chatId else it.secureChatIds - chatId) }

    /** Replaces the per-chat set with the database's `is_screen_secure` chats (synced across devices). */
    fun setSecureChats(chatIds: Set<String>) = _policy.update { it.copy(secureChatIds = chatIds) }

    /** Marks [chatId] open until the returned release runs (idempotent); the window is secure while it is a secure chat. */
    fun openChat(chatId: String): () -> Unit {
        _policy.update { it.copy(openChatIds = it.openChatIds + chatId) }
        return once { _policy.update { it.copy(openChatIds = it.openChatIds - chatId) } }
    }

    /** Forces FLAG_SECURE until the returned release runs (idempotent): view-once viewers, recovery-key reveal. */
    fun holdSecure(): () -> Unit {
        viewOnceOpened()
        return once { viewOnceClosed() }
    }

    fun setVisibleChat(chatId: String?) = _policy.update { it.copy(visibleChatId = chatId) }

    fun setHideInRecents(enabled: Boolean) = _policy.update { it.copy(hideInRecents = enabled) }

    fun viewOnceOpened() = _policy.update { it.copy(viewOnceViewers = it.viewOnceViewers + 1) }

    fun viewOnceClosed() = _policy.update { it.copy(viewOnceViewers = (it.viewOnceViewers - 1).coerceAtLeast(0)) }

    /** Applies the current policy to [activity] (call from the main thread on every policy emission). */
    fun apply(activity: Activity) {
        val p = _policy.value
        val secure = p.requiresFlagSecure()
        RecentsPrivacy.apply(activity, p.hideInRecents, otherSecureReasons = secure)
        applyFlag(activity.window, secure)
    }

    companion object {
        private fun once(block: () -> Unit): () -> Unit {
            val done = AtomicBoolean(false)
            return { if (done.compareAndSet(false, true)) block() }
        }

        fun applyFlag(window: Window, secure: Boolean) {
            if (secure) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
}

/**
 * Implemented by the activity that owns the [SecureWindowController]. Screens reach it through their context so
 * no component adds or clears FLAG_SECURE behind the controller's back.
 */
interface SecureWindowHost {
    val secureWindow: SecureWindowController
}
