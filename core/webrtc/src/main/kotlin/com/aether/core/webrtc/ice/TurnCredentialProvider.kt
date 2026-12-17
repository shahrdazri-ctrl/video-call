package com.aether.core.webrtc.ice

import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.proto.wire.CallSignal
import com.aether.core.proto.wire.callSignal
import com.aether.core.webrtc.signaling.CallSignalingTransport
import com.google.protobuf.ByteString
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Fetches TURN credentials from the gateway's broker through the call signaling channel
 * (`CallSignal.turn_request` → `CallSignal.turn_credentials`) and caches them until shortly before expiry.
 */
@Singleton
class TurnCredentialProvider @Inject constructor(
    private val transport: CallSignalingTransport,
    private val clock: Clock,
) {
    private val mutex = Mutex()
    private var cached: TurnCredentialSet? = null
    private var cachedUntilMillis: Long = 0

    /** Returns valid credentials, or `null` when the broker did not answer within [timeoutMs] (STUN-only fallback). */
    suspend fun get(callId: ByteArray, timeoutMs: Long = DEFAULT_TIMEOUT_MS): TurnCredentialSet? = mutex.withLock {
        val now = clock.nowMillis()
        cached?.takeIf { now < cachedUntilMillis }?.let { return it }
        val request = callSignal {
            this.callId = ByteString.copyFrom(callId)
            turnRequest = CallSignal.TurnCredentialsRequest.getDefaultInstance()
        }
        val response = withTimeoutOrNull(timeoutMs) {
            coroutineScope {
                // Subscribe before sending so a fast broker reply cannot be missed.
                val reply = async(start = CoroutineStart.UNDISPATCHED) { transport.incoming.first { it.hasTurnCredentials() } }
                transport.send(request)
                reply.await()
            }
        }
        if (response == null) {
            SafeLogger.w(TAG) { "TURN broker did not answer within $timeoutMs ms" }
            return null
        }
        val creds = response.turnCredentials.let { TurnCredentialSet(it.username, it.password, it.ttlS, it.urisList) }
        cached = creds
        cachedUntilMillis = cacheDeadline(creds, now)
        creds
    }

    fun invalidate() {
        cached = null
        cachedUntilMillis = 0
    }

    private fun cacheDeadline(creds: TurnCredentialSet, now: Long): Long {
        val expiry = creds.expiresAtEpochSeconds?.times(MILLIS) ?: (now + creds.ttlSeconds * MILLIS)
        return expiry - REFRESH_MARGIN_MS
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 4_000L

        /** Credentials are refreshed this long before they expire so a call never starts with stale ones. */
        const val REFRESH_MARGIN_MS = 5 * 60_000L
        private const val MILLIS = 1_000L
        private const val TAG = "TurnCreds"
    }
}
