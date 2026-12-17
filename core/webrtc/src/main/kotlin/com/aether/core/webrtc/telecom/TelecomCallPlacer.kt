package com.aether.core.webrtc.telecom

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import androidx.core.content.ContextCompat
import com.aether.core.common.log.SafeLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Hands Aether calls to Telecom so they participate in system call arbitration, audio focus and DND rules. */
@Singleton
class TelecomCallPlacer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val registrar: PhoneAccountRegistrar,
    private val registry: TelecomCallRegistry,
) {
    private val telecom: TelecomManager? get() = context.getSystemService(TelecomManager::class.java)

    /** Reports a ringing call. Returns `false` when Telecom forbids it right now (emergency call, too many calls). */
    fun reportIncoming(info: TelecomCallInfo): Boolean {
        val manager = telecom ?: return false
        return guarded {
            if (!manager.isIncomingCallPermitted(registrar.handle)) return@guarded false
            registry.prepare(info.copy(incoming = true))
            val extras = Bundle().apply {
                putString(EXTRA_CALL_ID, info.callId)
                putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS, uriOf(info))
                putInt(TelecomManager.EXTRA_INCOMING_VIDEO_STATE, videoState(info.video))
            }
            manager.addNewIncomingCall(registrar.handle, extras)
            true
        }
    }

    fun placeOutgoing(info: TelecomCallInfo): Boolean {
        val manager = telecom ?: return false
        return guarded {
            val permitted = Build.VERSION.SDK_INT < Build.VERSION_CODES.P || manager.isOutgoingCallPermitted(registrar.handle)
            if (!permitted) return@guarded false
            registry.prepare(info.copy(incoming = false))
            val callExtras = Bundle().apply { putString(EXTRA_CALL_ID, info.callId) }
            val extras = Bundle().apply {
                putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, registrar.handle)
                putInt(TelecomManager.EXTRA_START_CALL_WITH_VIDEO_STATE, videoState(info.video))
                putBundle(TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS, callExtras)
            }
            // Self-managed calls are placed under MANAGE_OWN_CALLS (a normal permission, granted at install).
            val ownCalls = ContextCompat.checkSelfPermission(context, Manifest.permission.MANAGE_OWN_CALLS)
            if (ownCalls != PackageManager.PERMISSION_GRANTED) return@guarded false
            manager.placeCall(uriOf(info), extras)
            true
        }
    }

    private fun uriOf(info: TelecomCallInfo): Uri = Uri.fromParts(PhoneAccountRegistrar.URI_SCHEME, info.peerId, null)

    private fun videoState(video: Boolean) = if (video) VideoProfile.STATE_BIDIRECTIONAL else VideoProfile.STATE_AUDIO_ONLY

    private inline fun guarded(block: () -> Boolean): Boolean = try {
        block()
    } catch (e: SecurityException) {
        SafeLogger.w(TAG, e) { "telecom refused (MANAGE_OWN_CALLS missing or account disabled)" }
        false
    }

    companion object {
        const val EXTRA_CALL_ID = "com.aether.call.EXTRA_CALL_ID"
        private const val TAG = "TelecomPlacer"
    }
}
