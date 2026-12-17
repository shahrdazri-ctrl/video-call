package com.aether.core.webrtc.notification

import android.graphics.Bitmap

enum class CallNotificationKind { INCOMING, OUTGOING, ONGOING }

/** What the call notification shows. [avatar] is a pre-decoded circular bitmap (decoded off the main thread). */
data class CallNotificationModel(
    val callId: String,
    val peerName: String,
    val kind: CallNotificationKind,
    val video: Boolean,
    val connectedAtMillis: Long? = null,
    val muted: Boolean = false,
    /** Adds the mediaProjection foreground-service type while the screen is shared. */
    val screenSharing: Boolean = false,
    val avatar: Bitmap? = null,
)
