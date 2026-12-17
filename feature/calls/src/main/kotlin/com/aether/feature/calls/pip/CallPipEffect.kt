package com.aether.feature.calls.pip

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import com.aether.core.webrtc.pip.CallPipController
import com.aether.core.webrtc.pip.CallPipSpec

/**
 * Phase 152 glue between the call screen and the hosting Activity: keeps the Activity's PiP params in step with
 * [spec] (Android 12+ then auto-enters PiP on Home), enters PiP explicitly from `onUserLeaveHint` on Android 8–11, and
 * clears the params when the screen leaves. Returns whether the window is currently in PiP.
 */
@Composable
fun rememberCallPip(spec: CallPipSpec?, controller: CallPipController): Boolean {
    val activity = LocalActivity.current as? ComponentActivity ?: return false
    val currentSpec by rememberUpdatedState(spec)
    var inPip by remember { mutableStateOf(activity.isInPictureInPictureMode) }
    LaunchedEffect(spec) { controller.update(activity, spec) }
    DisposableEffect(activity) {
        val pipListener = Consumer<PictureInPictureModeChangedInfo> { inPip = it.isInPictureInPictureMode }
        val leaveHint = Runnable {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) controller.enter(activity, currentSpec)
        }
        activity.addOnPictureInPictureModeChangedListener(pipListener)
        activity.addOnUserLeaveHintListener(leaveHint)
        onDispose {
            activity.removeOnPictureInPictureModeChangedListener(pipListener)
            activity.removeOnUserLeaveHintListener(leaveHint)
            controller.update(activity, null)
        }
    }
    return inPip
}
