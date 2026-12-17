package com.aether.core.webrtc.telecom

import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccountHandle
import com.aether.core.common.log.SafeLogger
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/**
 * Telecom entry point for Aether's self-managed calls (Phase 147). Telecom binds it after
 * [TelecomCallPlacer.placeOutgoing] / [TelecomCallPlacer.reportIncoming]; the call id travels in the request extras.
 */
class AetherConnectionService : ConnectionService() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ServiceEntryPoint {
        fun telecomCallRegistry(): TelecomCallRegistry
    }

    private val registry: TelecomCallRegistry by lazy {
        EntryPointAccessors.fromApplication(applicationContext, ServiceEntryPoint::class.java).telecomCallRegistry()
    }

    override fun onCreateIncomingConnection(account: PhoneAccountHandle?, request: ConnectionRequest?): Connection =
        create(request, incoming = true)?.apply { setRinging() } ?: failed()

    override fun onCreateOutgoingConnection(account: PhoneAccountHandle?, request: ConnectionRequest?): Connection =
        create(request, incoming = false)?.apply { markDialing() } ?: failed()

    override fun onCreateIncomingConnectionFailed(account: PhoneAccountHandle?, request: ConnectionRequest?) {
        callIdOf(request)?.let { registry.events?.onTelecomFailure(it, incoming = true) }
    }

    override fun onCreateOutgoingConnectionFailed(account: PhoneAccountHandle?, request: ConnectionRequest?) {
        callIdOf(request)?.let { registry.events?.onTelecomFailure(it, incoming = false) }
    }

    private fun create(request: ConnectionRequest?, incoming: Boolean): AetherConnection? {
        val callId = callIdOf(request) ?: return null
        val info = registry.info(callId) ?: run {
            SafeLogger.w(TAG) { "no call info for telecom request" }
            return null
        }
        return AetherConnection(info.copy(incoming = incoming), registry)
    }

    private fun failed(): Connection = Connection.createFailedConnection(DisconnectCause(DisconnectCause.ERROR))

    private fun callIdOf(request: ConnectionRequest?): String? {
        val extras = request?.extras ?: return null
        return extras.getString(TelecomCallPlacer.EXTRA_CALL_ID)
            ?: extras.getBundle(android.telecom.TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS)?.getString(TelecomCallPlacer.EXTRA_CALL_ID)
            ?: extras.getBundle(android.telecom.TelecomManager.EXTRA_INCOMING_CALL_EXTRAS)?.getString(TelecomCallPlacer.EXTRA_CALL_ID)
    }

    private companion object {
        const val TAG = "AetherConnSvc"
    }
}
