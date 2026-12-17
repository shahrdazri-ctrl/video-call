package com.aether.core.common.id

import com.aether.core.common.time.Clock
import java.security.SecureRandom
import java.util.UUID

/** RFC 9562 UUIDv7 (time-ordered) for protocols that require UUID syntax (e.g. tus upload ids). */
object UuidV7 {
    private val random = SecureRandom()

    fun generate(clock: Clock): UUID {
        val ts = clock.nowMillis() and 0xFFFFFFFFFFFFL
        val randA = random.nextInt() and 0x0FFF
        val msb = (ts shl 16) or (0x7L shl 12) or randA.toLong()
        val lsb = (random.nextLong() and 0x3FFFFFFFFFFFFFFFL) or Long.MIN_VALUE // variant 10
        return UUID(msb, lsb)
    }

    fun timestampOf(uuid: UUID): Long {
        require(uuid.version() == 7) { "not a UUIDv7" }
        return uuid.mostSignificantBits ushr 16
    }
}
