package com.aether.feature.calls.active

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/** Runtime permissions a call needs before media starts: the microphone always, the camera for video. */
object CallPermissions {
    fun required(video: Boolean): List<String> =
        if (video) listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA) else listOf(Manifest.permission.RECORD_AUDIO)

    fun missing(context: Context, video: Boolean): List<String> =
        required(video).filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }

    /** Video degrades to voice when only the camera was refused; nothing starts without the microphone. */
    fun outcome(video: Boolean, granted: Map<String, Boolean>, alreadyGranted: Set<String>): Boolean? {
        fun ok(permission: String) = permission in alreadyGranted || granted[permission] == true
        if (!ok(Manifest.permission.RECORD_AUDIO)) return null
        return video && ok(Manifest.permission.CAMERA)
    }
}

/** Asks for the call permissions, then runs the action with the video flag the grants allow (or not at all). */
class CallPermissionGate internal constructor(private val run: (video: Boolean, action: (Boolean) -> Unit) -> Unit) {
    fun withPermissions(video: Boolean, action: (videoAllowed: Boolean) -> Unit) = run(video, action)
}

@Composable
fun rememberCallPermissionGate(): CallPermissionGate {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<Pair<Boolean, (Boolean) -> Unit>?>(null) }
    var alreadyGranted by remember { mutableStateOf(emptySet<String>()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        val (video, action) = pending ?: return@rememberLauncherForActivityResult
        pending = null
        CallPermissions.outcome(video, granted, alreadyGranted)?.let(action)
    }
    return remember(launcher, context) {
        CallPermissionGate { video, action ->
            val missing = CallPermissions.missing(context, video)
            if (missing.isEmpty()) {
                action(video)
            } else {
                alreadyGranted = CallPermissions.required(video).toSet() - missing.toSet()
                pending = video to action
                launcher.launch(missing.toTypedArray())
            }
        }
    }
}
