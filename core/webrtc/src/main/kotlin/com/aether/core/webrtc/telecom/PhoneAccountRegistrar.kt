package com.aether.core.webrtc.telecom

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import com.aether.core.common.log.SafeLogger
import com.aether.core.webrtc.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Registers Aether's self-managed [PhoneAccount] (voice + video) with Telecom. */
@Singleton
class PhoneAccountRegistrar @Inject constructor(@ApplicationContext private val context: Context) {
    private val telecom: TelecomManager? get() = context.getSystemService(TelecomManager::class.java)

    val handle: PhoneAccountHandle by lazy {
        PhoneAccountHandle(ComponentName(context, AetherConnectionService::class.java), ACCOUNT_ID)
    }

    /** Idempotent; call at app start and before placing/reporting calls. Returns `false` without Telecom. */
    fun ensureRegistered(label: CharSequence): Boolean {
        val manager = telecom ?: return false
        return try {
            val account = PhoneAccount.builder(handle, label)
                .setCapabilities(
                    PhoneAccount.CAPABILITY_SELF_MANAGED or
                        PhoneAccount.CAPABILITY_VIDEO_CALLING or
                        PhoneAccount.CAPABILITY_SUPPORTS_VIDEO_CALLING,
                )
                .setIcon(Icon.createWithResource(context, R.drawable.ic_call_aether))
                .setShortDescription(label)
                .addSupportedUriScheme(URI_SCHEME)
                .build()
            manager.registerPhoneAccount(account)
            true
        } catch (e: SecurityException) {
            SafeLogger.w(TAG, e) { "phone account registration refused" }
            false
        }
    }

    companion object {
        const val ACCOUNT_ID = "aether-self-managed"
        const val URI_SCHEME = "aether"
        private const val TAG = "PhoneAccount"
    }
}
