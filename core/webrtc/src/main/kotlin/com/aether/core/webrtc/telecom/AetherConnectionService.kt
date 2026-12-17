package com.aether.core.webrtc.telecom

import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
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
        connectionFor(registry, request, incoming = true)

    override fun onCreateOutgoingConnection(account: PhoneAccountHandle?, request: ConnectionRequest?): Connection =
        connectionFor(registry, request, incoming = false)

    override fun onCreateIncomingConnectionFailed(account: PhoneAccountHandle?, request: ConnectionRequest?) {
        reportFailure(registry, request, incoming = true)
    }

    override fun onCreateOutgoingConnectionFailed(account: PhoneAccountHandle?, request: ConnectionRequest?) {
        reportFailure(registry, request, incoming = false)
    }

    internal companion object {
        private const val TAG = "AetherConnSvc"

        /**
         * The [Connection] Telecom gets for [request]: a ringing (incoming) or dialing (outgoing) [AetherConnection] for
         * a call prepared in [registry], or a failed connection when the request carries no known call id.
         */
        fun connectionFor(registry: TelecomCallRegistry, request: ConnectionRequest?, incoming: Boolean): Connection {
            val callId = callIdOf(request) ?: return failed()
            val info = registry.info(callId) ?: run {
                SafeLogger.w(TAG) { "no call info for telecom request" }
                return failed()
            }
            return AetherConnection(info.copy(incoming = incoming), registry).apply {
                if (incoming) setRinging() else markDialing()
            }
        }

        fun reportFailure(registry: TelecomCallRegistry, request: ConnectionRequest?, incoming: Boolean) {
            callIdOf(request)?.let { registry.events?.onTelecomFailure(it, incoming) }
        }

        private fun failed(): Connection = Connection.createFailedConnection(DisconnectCause(DisconnectCause.ERROR))

        private fun callIdOf(request: ConnectionRequest?): String? {
            val extras = request?.extras ?: return null
            return extras.getString(TelecomCallPlacer.EXTRA_CALL_ID)
                ?: extras.getBundle(TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS)?.getString(TelecomCallPlacer.EXTRA_CALL_ID)
                ?: extras.getBundle(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS)?.getString(TelecomCallPlacer.EXTRA_CALL_ID)
        }
    }
}
