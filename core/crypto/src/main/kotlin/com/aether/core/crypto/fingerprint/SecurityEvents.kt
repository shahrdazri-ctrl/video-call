package com.aether.core.crypto.fingerprint

import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.identity.IdentityStore
import com.aether.core.crypto.identity.ProtocolAddress
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Inline chat audit banners ("Your security code with X changed", "You marked X as verified"). */
sealed interface ChatSecurityEvent {
    val address: ProtocolAddress
    val atMillis: Long

    /** Shown as an inline banner; [wasVerified] escalates it to a blocking "approve new key" prompt. */
    data class SecurityCodeChanged(
        override val address: ProtocolAddress,
        override val atMillis: Long,
        val newSafetyNumber: SafetyNumber,
        val wasVerified: Boolean,
    ) : ChatSecurityEvent

    data class MarkedVerified(override val address: ProtocolAddress, override val atMillis: Long) : ChatSecurityEvent

    data class MarkedUnverified(override val address: ProtocolAddress, override val atMillis: Long) : ChatSecurityEvent
}

/** Outcome of comparing a scanned QR code. */
enum class VerificationResult { VERIFIED, MISMATCH, NOT_A_SAFETY_NUMBER }

/**
 * Phase 049 — maps identity-store changes to chat security events and verifies scanned codes.
 * Identifiers are the opaque account service ids (never phone numbers).
 */
class SafetyNumberService(
    private val identityStore: IdentityStore,
    private val localIdentifier: String,
    private val clock: com.aether.core.common.time.Clock,
) {
    /** Hot stream of "security code changed" events for the UI layer to persist as banners. */
    val securityCodeChanges: Flow<ChatSecurityEvent.SecurityCodeChanged> = identityStore.identityChanges.map { change ->
        val local = identityStore.getIdentityKeyPair().publicKey
        ChatSecurityEvent.SecurityCodeChanged(
            address = change.address,
            atMillis = change.atMillis,
            newSafetyNumber = SafetyNumber.create(localIdentifier, local, change.address.name, change.current),
            wasVerified = change.wasVerified,
        )
    }

    suspend fun safetyNumberFor(address: ProtocolAddress): SafetyNumber? {
        val remote = identityStore.getIdentity(address)?.identityKey ?: return null
        return SafetyNumber.create(localIdentifier, identityStore.getIdentityKeyPair().publicKey, address.name, remote)
    }

    /** Verifies a scanned payload; on success the identity is marked VERIFIED. */
    suspend fun verifyScanned(address: ProtocolAddress, scanned: ByteArray): Pair<VerificationResult, ChatSecurityEvent?> {
        val remote = identityStore.getIdentity(address)?.identityKey ?: return VerificationResult.MISMATCH to null
        val number = SafetyNumber.create(localIdentifier, identityStore.getIdentityKeyPair().publicKey, address.name, remote)
        val matches = try {
            number.matchesScanned(scanned)
        } catch (expected: MalformedDataException) {
            return VerificationResult.NOT_A_SAFETY_NUMBER to null
        }
        if (!matches) return VerificationResult.MISMATCH to null
        identityStore.setVerified(address, remote, verified = true)
        return VerificationResult.VERIFIED to ChatSecurityEvent.MarkedVerified(address, clock.nowMillis())
    }

    /** Manual toggle from the contact screen (after comparing the 60 digits out of band). */
    suspend fun setVerified(address: ProtocolAddress, verified: Boolean): ChatSecurityEvent? {
        val remote = identityStore.getIdentity(address)?.identityKey ?: return null
        identityStore.setVerified(address, remote, verified)
        return if (verified) {
            ChatSecurityEvent.MarkedVerified(address, clock.nowMillis())
        } else {
            ChatSecurityEvent.MarkedUnverified(address, clock.nowMillis())
        }
    }
}
