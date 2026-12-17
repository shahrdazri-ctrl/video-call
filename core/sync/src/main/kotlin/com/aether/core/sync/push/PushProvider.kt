package com.aether.core.sync.push

/** Push transports. Payloads never carry message content: a push only says "connect and fetch". */
enum class PushKind { FCM, UNIFIED_PUSH }

/** A device's push address: an FCM registration token or a UnifiedPush endpoint URL. */
data class PushRegistration(val kind: PushKind, val address: String)

interface PushProvider {
    val kind: PushKind

    /** Whether this transport can work on this device/build right now. */
    fun isAvailable(): Boolean

    /**
     * Starts or refreshes registration. FCM returns its token directly; UnifiedPush delivers the endpoint
     * asynchronously (via [PushTokens]) and returns null here.
     */
    suspend fun register(): PushRegistration?

    fun unregister()
}

/**
 * Hands the push address to the account backend so the relay can wake this device. Bound by the account feature
 * (which owns device registration).
 */
fun interface PushEndpointRegistry {
    suspend fun publish(registration: PushRegistration?)
}

/** Fresh tokens/endpoints reported by the push services, observed by [PushManager]. */
class PushTokens {
    private val _updates = kotlinx.coroutines.flow.MutableSharedFlow<PushRegistration?>(
        replay = 1,
        extraBufferCapacity = 4,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )

    val updates: kotlinx.coroutines.flow.SharedFlow<PushRegistration?> = _updates

    fun report(registration: PushRegistration?) {
        _updates.tryEmit(registration)
    }
}
