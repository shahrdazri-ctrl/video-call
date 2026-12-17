package com.aether.core.webrtc.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/** Actions from notifications and PiP RemoteActions; implemented by the call manager. */
interface CallActionHandler {
    fun decline(callId: String)
    fun hangUp(callId: String)
    fun toggleMute(callId: String)
}

/** Receives Decline / Hang up / Mute from call notifications and Picture-in-Picture controls. */
class CallActionReceiver : BroadcastReceiver() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ReceiverEntryPoint {
        fun callActionHandler(): CallActionHandler
    }

    override fun onReceive(context: Context, intent: Intent) {
        val callId = intent.getStringExtra(CallIntents.EXTRA_CALL_ID) ?: return
        val handler = EntryPointAccessors.fromApplication(context.applicationContext, ReceiverEntryPoint::class.java).callActionHandler()
        when (intent.action) {
            CallIntents.ACTION_DECLINE -> handler.decline(callId)
            CallIntents.ACTION_HANG_UP -> handler.hangUp(callId)
            CallIntents.ACTION_TOGGLE_MUTE -> handler.toggleMute(callId)
        }
    }
}
