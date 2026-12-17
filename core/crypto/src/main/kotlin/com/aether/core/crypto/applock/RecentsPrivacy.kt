package com.aether.core.crypto.applock

import android.app.Activity
import android.os.Build
import android.view.WindowManager

/** How to keep the Recents thumbnail blank on a given API level. */
data class RecentsPlan(val useRecentsScreenshotApi: Boolean, val requiresFlagSecure: Boolean)

/**
 * Phase 053 — Recents-thumbnail privacy. API 33+ uses `Activity.setRecentsScreenshotEnabled(false)`
 * (screenshots inside the app remain possible); older releases fall back to `FLAG_SECURE`.
 */
object RecentsPrivacy {
    fun plan(hideThumbnail: Boolean, sdkInt: Int = Build.VERSION.SDK_INT): RecentsPlan = when {
        !hideThumbnail -> RecentsPlan(useRecentsScreenshotApi = sdkInt >= Build.VERSION_CODES.TIRAMISU, requiresFlagSecure = false)
        sdkInt >= Build.VERSION_CODES.TIRAMISU -> RecentsPlan(useRecentsScreenshotApi = true, requiresFlagSecure = false)
        else -> RecentsPlan(useRecentsScreenshotApi = false, requiresFlagSecure = true)
    }

    /**
     * Applies the plan. When [otherSecureReasons] is true (e.g. a secure chat is open, Phase 055) the
     * FLAG_SECURE fallback is never cleared here.
     */
    fun apply(activity: Activity, hideThumbnail: Boolean, otherSecureReasons: Boolean = false) {
        val plan = plan(hideThumbnail)
        if (plan.useRecentsScreenshotApi && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.setRecentsScreenshotEnabled(!hideThumbnail)
        }
        if (plan.requiresFlagSecure || otherSecureReasons) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
