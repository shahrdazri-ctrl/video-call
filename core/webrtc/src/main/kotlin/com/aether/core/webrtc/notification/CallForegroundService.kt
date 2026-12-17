package com.aether.core.webrtc.notification

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.aether.core.common.log.SafeLogger
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Foreground service types for a call (Phase 148). Pure so the API-level rules are unit-tested. */
object CallServiceTypes {
    const val PHONE_CALL = 0x04 // ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
    const val CAMERA = 0x40 // ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
    const val MICROPHONE = 0x80 // ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE

    /**
     * phoneCall is always declared; microphone/camera only once the permission is granted and the call is connected
     * (API 34 rejects types whose runtime permission is missing; API 29 only knows phoneCall).
     */
    fun forCall(sdk: Int, ringing: Boolean, video: Boolean, micGranted: Boolean, cameraGranted: Boolean): Int {
        if (sdk < Build.VERSION_CODES.Q) return 0
        var types = PHONE_CALL
        if (sdk >= Build.VERSION_CODES.R && !ringing) {
            if (micGranted) types = types or MICROPHONE
            if (video && cameraGranted) types = types or CAMERA
        }
        return types
    }
}

/** Holds the notification shown by [CallForegroundService] and starts/stops the service. */
@Singleton
class CallForegroundController @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: Context,
    private val factory: CallNotificationFactory,
) {
    private val _current = MutableStateFlow<CallNotificationModel?>(null)
    val current: StateFlow<CallNotificationModel?> = _current.asStateFlow()

    fun show(model: CallNotificationModel) {
        factory.ensureChannels()
        val wasRunning = _current.value != null
        _current.value = model
        val intent = Intent(context, CallForegroundService::class.java)
        if (wasRunning) context.startService(intent) else ContextCompat.startForegroundService(context, intent)
    }

    fun stop() {
        _current.value = null
        context.stopService(Intent(context, CallForegroundService::class.java))
    }

    internal fun notificationFor(model: CallNotificationModel) = factory.build(model)
}

/**
 * Keeps the process alive and the microphone/camera accessible for the duration of a call
 * (`foregroundServiceType="phoneCall|microphone|camera"`).
 */
class CallForegroundService : Service() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ServiceEntryPoint {
        fun callForegroundController(): CallForegroundController
    }

    private val controller by lazy {
        EntryPointAccessors.fromApplication(applicationContext, ServiceEntryPoint::class.java).callForegroundController()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val model = controller.current.value
        if (model == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val types = CallServiceTypes.forCall(
            sdk = Build.VERSION.SDK_INT,
            ringing = model.kind == CallNotificationKind.INCOMING,
            video = model.video,
            micGranted = granted(android.Manifest.permission.RECORD_AUDIO),
            cameraGranted = granted(android.Manifest.permission.CAMERA),
        )
        try {
            ServiceCompat.startForeground(this, CallNotificationFactory.NOTIFICATION_ID, controller.notificationFor(model), types)
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException / missing-permission types: fall back to phoneCall only.
            SafeLogger.w(TAG, e) { "startForeground with types=$types refused; retrying phoneCall only" }
            val fallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL else 0
            ServiceCompat.startForeground(this, CallNotificationFactory.NOTIFICATION_ID, controller.notificationFor(model), fallback)
        }
        return START_NOT_STICKY
    }

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val TAG = "CallFgs"
    }
}
