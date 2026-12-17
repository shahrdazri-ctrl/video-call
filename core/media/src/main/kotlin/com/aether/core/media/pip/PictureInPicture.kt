package com.aether.core.media.pip

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import androidx.core.content.ContextCompat
import com.aether.core.common.log.SafeLogger
import com.aether.core.media.R

/**
 * OS Picture-in-Picture glue for the host activity: params with a legal aspect ratio, source-rect hint for the
 * enter animation, auto-enter on API 31+, and a play/pause [RemoteAction] delivered through a non-exported receiver.
 */
object PictureInPicture {
    const val ACTION_TOGGLE = "com.aether.core.media.PIP_TOGGLE"
    private const val TAG = "PiP"
    private const val REQUEST_TOGGLE = 0x6170

    fun isSupported(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    fun params(
        context: Context,
        state: FloatingPlayerState,
        videoWidth: Int,
        videoHeight: Int,
        sourceRect: Rect?,
    ): PictureInPictureParams {
        val (w, h) = FloatingWindowMath.pipAspect(videoWidth, videoHeight)
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(w, h))
            .setActions(listOf(toggleAction(context, state.isPlaying)))
        sourceRect?.let(builder::setSourceRectHint)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(state.isVisible && state.isPlaying)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    /** Enters PiP now (e.g. from `onUserLeaveHint` below API 31); returns false if unsupported or refused. */
    fun enter(activity: Activity, params: PictureInPictureParams): Boolean {
        if (!isSupported(activity)) return false
        return try {
            activity.enterPictureInPictureMode(params)
        } catch (e: IllegalStateException) {
            SafeLogger.w(TAG, e) { "PiP refused" }
            false
        }
    }

    /** Registers the play/pause receiver; call `unregisterReceiver` with the result when the activity stops. */
    fun registerToggleReceiver(context: Context, controller: FloatingPlayerController): BroadcastReceiver {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == ACTION_TOGGLE) controller.togglePlay()
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(ACTION_TOGGLE), ContextCompat.RECEIVER_NOT_EXPORTED)
        return receiver
    }

    private fun toggleAction(context: Context, playing: Boolean): RemoteAction {
        val intent = Intent(ACTION_TOGGLE).setPackage(context.packageName)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val pending = PendingIntent.getBroadcast(context, REQUEST_TOGGLE, intent, flags)
        val icon = Icon.createWithResource(context, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
        val label = context.getString(if (playing) R.string.media_pip_pause else R.string.media_pip_play)
        return RemoteAction(icon, label, label, pending)
    }
}
