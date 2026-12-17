package com.aether.app.calls

import android.app.Activity
import com.aether.app.MainActivity
import com.aether.core.webrtc.notification.CallActivityContract
import javax.inject.Inject

/**
 * Call notifications (full-screen intent, answer, ongoing) open [MainActivity], which shows over the lock screen for
 * call intents and routes to the call destination.
 */
class AetherCallActivityContract @Inject constructor() : CallActivityContract {
    override val callActivity: Class<out Activity> = MainActivity::class.java
}
