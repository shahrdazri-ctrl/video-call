package com.aether.app.calls

import com.aether.core.common.hexToBytes
import com.aether.core.common.id.Ulid
import com.aether.core.common.toHex

/**
 * Conversion between the call engine's participant ids (`<userIdHex>:<deviceId>`, also the LiveKit identity minted by
 * `backend/internal/calls/rooms.go`) and the account ids (26-char ULID strings) used by the outbox and inbound path.
 */
internal object CallParticipants {
    private const val ULID_BYTES = 16

    fun participantId(userUlid: String, deviceId: Int): String? {
        val user = Ulid.parseOrNull(userUlid) ?: return null
        return "${user.toBytes().toHex()}:$deviceId"
    }

    /** Account id of a participant, or `null` for anything that is not a well-formed participant id. */
    fun userOf(participantId: String): String? {
        val hex = participantId.substringBefore(':', missingDelimiterValue = "")
        if (hex.length != ULID_BYTES * 2) return null
        val bytes = runCatching { hex.hexToBytes() }.getOrNull() ?: return null
        return Ulid.fromBytes(bytes).toString()
    }
}
