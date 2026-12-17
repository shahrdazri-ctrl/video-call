package com.aether.core.webrtc.group

import com.aether.core.common.time.Clock
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Raise-hand and floating reactions for one group call (Phase 154). [incoming] is the call's decrypted data stream;
 * [publish] sends sealed messages; [onHand] applies hand state to the participant list.
 */
class GroupCallInteractions(
    private val scope: CoroutineScope,
    private val clock: Clock,
    private val localParticipantId: String,
    incoming: Flow<GroupDataMessage>,
    private val publish: (topic: String, payload: ByteArray) -> Unit,
    private val onHand: (participantId: String, raised: Boolean) -> Unit,
) {
    private val throttle = ReactionThrottle()
    private val _reactions = MutableStateFlow<ImmutableList<FloatingReaction>>(persistentListOf())
    val reactions: StateFlow<ImmutableList<FloatingReaction>> = _reactions.asStateFlow()
    private val _handRaised = MutableStateFlow(false)
    val handRaised: StateFlow<Boolean> = _handRaised.asStateFlow()
    private var nextId = 0L
    private val job: Job = scope.launch {
        incoming.collect { message ->
            if (message.topic != CallInteraction.TOPIC) return@collect
            when (val decoded = CallInteraction.decode(message.payload)) {
                is CallInteraction.Reaction -> show(message.fromParticipantId, decoded.emoji)
                is CallInteraction.HandRaise -> onHand(message.fromParticipantId, decoded.raised)
                null -> Unit
            }
        }
    }

    fun react(emoji: String) {
        if (emoji !in CallInteraction.ALLOWED) return
        if (!show(localParticipantId, emoji)) return
        publish(CallInteraction.TOPIC, CallInteraction.encode(CallInteraction.Reaction(emoji)))
    }

    fun setHandRaised(raised: Boolean) {
        _handRaised.value = raised
        onHand(localParticipantId, raised)
        publish(CallInteraction.TOPIC, CallInteraction.encode(CallInteraction.HandRaise(raised)))
    }

    fun close() = job.cancel()

    private fun show(participantId: String, emoji: String): Boolean {
        val now = clock.nowMillis()
        if (!throttle.allow(participantId, now)) return false
        val reaction = FloatingReaction(nextId++, participantId, emoji, now)
        _reactions.update { (it + reaction).toImmutableList() }
        scope.launch {
            delay(FloatingReaction.LIFETIME_MS)
            _reactions.update { list -> list.filterNot { it.id == reaction.id }.toImmutableList() }
        }
        return true
    }
}
