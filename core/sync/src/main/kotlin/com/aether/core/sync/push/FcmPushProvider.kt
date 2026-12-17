package com.aether.core.sync.push

import android.content.Context
import android.content.pm.PackageManager
import com.aether.core.common.log.SafeLogger
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.tasks.await

/**
 * Firebase Cloud Messaging transport.
 *
 * Configuration: the `:app` module either applies the `com.google.gms.google-services` plugin with a
 * `google-services.json`, or calls `FirebaseApp.initializeApp(context, FirebaseOptions)` itself. Without either,
 * Firebase is simply not initialised: [isAvailable] returns false, no Firebase API is touched, and [PushManager]
 * falls back to UnifiedPush. The build never requires the JSON file.
 */
class FcmPushProvider(private val context: Context) : PushProvider {
    override val kind = PushKind.FCM

    override fun isAvailable(): Boolean {
        val configured = try {
            FirebaseApp.getApps(context).isNotEmpty()
        } catch (e: IllegalStateException) {
            SafeLogger.w(TAG, e) { "firebase not configured" }
            false
        }
        return configured && hasPlayServices()
    }

    /** Play services delivers FCM; without it (de-Googled ROMs) tokens can never be minted. */
    private fun hasPlayServices(): Boolean = try {
        context.packageManager.getPackageInfo(PLAY_SERVICES_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    override suspend fun register(): PushRegistration? {
        if (!isAvailable()) return null
        val token = FirebaseMessaging.getInstance().token.await()
        return PushRegistration(PushKind.FCM, token)
    }

    override fun unregister() {
        if (isAvailable()) FirebaseMessaging.getInstance().deleteToken()
    }

    private companion object {
        const val TAG = "FcmPush"
        const val PLAY_SERVICES_PACKAGE = "com.google.android.gms"
    }
}
