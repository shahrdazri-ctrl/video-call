package com.aether.feature.chat.conversation

import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import com.aether.core.crypto.secure.SecureWindowHost

/**
 * Phase 180 — registers [chatId] with the activity's SecureWindowController while this screen is composed, so the
 * window carries FLAG_SECURE whenever the chat has screen security on (including when another device turns it on).
 */
@Composable
internal fun SecureChatWindow(chatId: String) {
    val host = LocalContext.current.findActivity() as? SecureWindowHost ?: return
    DisposableEffect(host, chatId) {
        val release = host.secureWindow.openChat(chatId)
        onDispose(release)
    }
}

/**
 * Forces FLAG_SECURE while composed. Through the activity's controller when it owns the flag, so closing this
 * surface never clears a flag another reason still needs; otherwise directly on the window.
 */
@Composable
internal fun SecureSurface() {
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity) {
        val host = activity as? SecureWindowHost
        if (host != null && activity != null) {
            val release = host.secureWindow.holdSecure()
            host.secureWindow.apply(activity)
            onDispose {
                release()
                host.secureWindow.apply(activity)
            }
        } else {
            val window = activity?.window
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
        }
    }
}
