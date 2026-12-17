package com.aether.core.webrtc.group.layout

import com.aether.core.webrtc.group.GroupParticipant

/**
 * Orders group call members for layouts (Phase 154): pinned first, then by recent speech, then by join order. A member
 * becomes the active speaker only after talking for [promoteAfterMs] and stays for at least [holdMs], so coughs and
 * cross-talk do not make the spotlight flicker. Not thread-safe; feed it from one coroutine.
 */
class SpeakerRanker(
    private val promoteAfterMs: Long = PROMOTE_AFTER_MS,
    private val holdMs: Long = HOLD_MS,
) {
    private val speakingSince = HashMap<String, Long>()
    private val lastSpokeAt = HashMap<String, Long>()
    var activeSpeakerId: String? = null
        private set
    private var activeSince = 0L

    /** Returns the ordered ids for this tick. The local member is never promoted to spotlight. */
    fun update(participants: List<GroupParticipant>, pinnedId: String?, nowMs: Long): List<String> {
        val present = participants.mapTo(HashSet()) { it.id }
        speakingSince.keys.retainAll(present)
        lastSpokeAt.keys.retainAll(present)
        for (p in participants) {
            if (p.speaking) {
                speakingSince.putIfAbsent(p.id, nowMs)
                lastSpokeAt[p.id] = nowMs
            } else {
                speakingSince.remove(p.id)
            }
        }
        if (activeSpeakerId !in present) activeSpeakerId = null
        val candidate = participants
            .filter { !it.isLocal && it.speaking }
            .filter { nowMs - (speakingSince[it.id] ?: nowMs) >= promoteAfterMs }
            .maxByOrNull { it.audioLevel }
        val holdExpired = nowMs - activeSince >= holdMs
        if (candidate != null && candidate.id != activeSpeakerId && (activeSpeakerId == null || holdExpired)) {
            activeSpeakerId = candidate.id
            activeSince = nowMs
        }
        return participants
            .sortedWith(
                compareByDescending<GroupParticipant> { it.id == pinnedId }
                    .thenByDescending { it.id == activeSpeakerId }
                    .thenByDescending { it.screenSharing }
                    .thenByDescending { lastSpokeAt[it.id] ?: Long.MIN_VALUE }
                    .thenBy { it.joinOrder },
            )
            .map { it.id }
    }

    companion object {
        const val PROMOTE_AFTER_MS = 400L
        const val HOLD_MS = 1_500L
    }
}
