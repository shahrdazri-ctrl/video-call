package com.aether.core.webrtc.sdp

/** Read-only SDP queries used by the call state machine (pure, unit-tested). */
object SdpInspector {
    enum class Direction { SENDRECV, SENDONLY, RECVONLY, INACTIVE }

    /** Direction of the first active `m=<kind>` section as written by its author, `null` if absent or rejected. */
    fun direction(sdp: String, kind: String): Direction? {
        val lines = sdp.lines().map { it.trimEnd('\r') }
        val start = lines.indexOfFirst { it.startsWith("m=$kind ") && it.split(' ').getOrNull(1) != "0" }
        if (start < 0) return null
        val section = lines.drop(start + 1).takeWhile { !it.startsWith("m=") }
        return when {
            "a=sendonly" in section -> Direction.SENDONLY
            "a=recvonly" in section -> Direction.RECVONLY
            "a=inactive" in section -> Direction.INACTIVE
            else -> Direction.SENDRECV
        }
    }

    /** Whether the SDP's author will send media of [kind] (e.g. the peer accepted a video upgrade). */
    fun authorSends(sdp: String, kind: String): Boolean =
        direction(sdp, kind).let { it == Direction.SENDRECV || it == Direction.SENDONLY }
}
