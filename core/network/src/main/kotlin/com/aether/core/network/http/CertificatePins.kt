package com.aether.core.network.http

import com.aether.core.common.log.SafeLogger
import java.util.Base64
import java.util.Date
import okhttp3.CertificatePinner
import org.chromium.net.CronetEngine

/**
 * SPKI pins for one host (`sha256/<base64 SHA-256 of SubjectPublicKeyInfo>`, the format OkHttp and Chromium use).
 *
 * Rotation rules (RFC 7469 practice):
 *  - at least two distinct pins — the live key **and** a backup key that is generated and stored offline, so a key
 *    compromise or loss never bricks installed clients;
 *  - pins carry an [expiresAtMillis]; an expired set is not enforced (the app falls back to normal WebPKI validation)
 *    so a client that missed several releases still connects and can update itself. Ship new pins well before expiry.
 */
data class PinSet(
    val host: String,
    val pins: List<String>,
    val expiresAtMillis: Long,
    val includeSubdomains: Boolean = false,
) {
    init {
        require(host.isNotBlank() && !host.contains('/')) { "pin host must be a bare host name" }
        require(pins.toSet().size >= MIN_PINS) { "a pin set needs a primary and at least one backup pin" }
        pins.forEach { require(decode(it).size == SHA256_BYTES) { "pins are sha256/<base64 of 32 bytes>" } }
    }

    fun digests(): Set<ByteArray> = pins.map(::decode).toSet()

    companion object {
        const val MIN_PINS = 2
        private const val SHA256_BYTES = 32
        private const val PREFIX = "sha256/"

        fun decode(pin: String): ByteArray {
            require(pin.startsWith(PREFIX)) { "only sha256 pins are supported" }
            return Base64.getDecoder().decode(pin.removePrefix(PREFIX))
        }
    }
}

/** Applies a list of [PinSet]s identically to OkHttp and Cronet, dropping expired sets. */
class CertificatePinningPolicy(private val pinSets: List<PinSet>, private val nowMillis: () -> Long) {
    /** Sets still enforced at this moment. */
    fun active(): List<PinSet> {
        val now = nowMillis()
        val (live, expired) = pinSets.partition { it.expiresAtMillis > now }
        expired.forEach { SafeLogger.w(TAG) { "pins for ${it.host} expired; falling back to WebPKI validation" } }
        return live
    }

    fun okHttpPinner(): CertificatePinner {
        val builder = CertificatePinner.Builder()
        active().forEach { set ->
            val pattern = if (set.includeSubdomains) "**.${set.host}" else set.host
            set.pins.forEach { pin ->
                builder.add(pattern, pin)
                if (set.includeSubdomains) builder.add(set.host, pin)
            }
        }
        return builder.build()
    }

    fun applyTo(builder: CronetEngine.Builder) {
        active().forEach { set ->
            builder.addPublicKeyPins(set.host, set.digests(), set.includeSubdomains, Date(set.expiresAtMillis))
        }
        // User-installed CAs (corporate MITM proxies) must never bypass Aether's pins.
        builder.enablePublicKeyPinningBypassForLocalTrustAnchors(false)
    }

    private companion object {
        const val TAG = "CertPinning"
    }
}
