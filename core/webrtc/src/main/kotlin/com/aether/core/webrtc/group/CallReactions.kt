package com.aether.core.webrtc.group

/**
 * In-call interaction messages (Phase 154), carried as E2EE group data messages. Wire format: `[version][type][...]`.
 * - [Reaction]: one emoji from [ALLOWED] (a closed set keeps the payload tiny and avoids arbitrary text on video).
 * - [HandRaise]: raised / lowered.
 */
sealed interface CallInteraction {
    data class Reaction(val emoji: String) : CallInteraction
    data class HandRaise(val raised: Boolean) : CallInteraction

    companion object {
        const val TOPIC = "aether.interaction"
        private const val VERSION: Byte = 1
        private const val TYPE_REACTION: Byte = 1
        private const val TYPE_HAND: Byte = 2

        val ALLOWED: List<String> = listOf("👍", "❤️", "😂", "😮", "😢", "👏", "🎉", "🔥")

        fun encode(message: CallInteraction): ByteArray = when (message) {
            is Reaction -> {
                val index = ALLOWED.indexOf(message.emoji)
                require(index >= 0) { "unsupported reaction" }
                byteArrayOf(VERSION, TYPE_REACTION, index.toByte())
            }
            is HandRaise -> byteArrayOf(VERSION, TYPE_HAND, if (message.raised) 1 else 0)
        }

        fun decode(bytes: ByteArray): CallInteraction? {
            if (bytes.size != WIRE_SIZE || bytes[0] != VERSION) return null
            val arg = bytes[2].toInt()
            return when (bytes[1]) {
                TYPE_REACTION -> ALLOWED.getOrNull(arg)?.let(::Reaction)
                TYPE_HAND -> when (arg) {
                    0 -> HandRaise(false)
                    1 -> HandRaise(true)
                    else -> null
                }
                else -> null
            }
        }

        private const val WIRE_SIZE = 3
    }
}

/** A reaction floating up over a tile; the UI drops it after [FloatingReaction.LIFETIME_MS]. */
data class FloatingReaction(val id: Long, val participantId: String, val emoji: String, val atMillis: Long) {
    companion object {
        const val LIFETIME_MS = 3_000L
    }
}

/** Per-sender token bucket so one member cannot flood the room with reactions (5 per 2 s by default). */
class ReactionThrottle(private val burst: Int = BURST, private val windowMs: Long = WINDOW_MS) {
    private val history = HashMap<String, ArrayDeque<Long>>()

    fun allow(participantId: String, nowMs: Long): Boolean {
        val times = history.getOrPut(participantId) { ArrayDeque() }
        while (times.isNotEmpty() && nowMs - times.first() >= windowMs) times.removeFirst()
        if (times.size >= burst) return false
        times.addLast(nowMs)
        return true
    }

    private companion object {
        const val BURST = 5
        const val WINDOW_MS = 2_000L
    }
}
