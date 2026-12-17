package com.aether.core.sync.chat

/**
 * A mention inside an outgoing text: UTF-16 [start]/[length] of the `@name` span in the (untrimmed) body and the user
 * it points at, or [Mentions.EVERYONE].
 */
data class OutgoingMention(val start: Int, val length: Int, val userId: String) {
    init {
        require(start >= 0 && length > 0) { "invalid mention span" }
    }

    val isEveryone: Boolean get() = userId == Mentions.EVERYONE
}

/** Someone who can be mentioned in the current chat. */
data class MentionCandidate(val userId: String, val displayName: String, val username: String?)

/** The `@query` being typed: [start] is the index of `@`, [query] what follows it up to the cursor. */
data class MentionQuery(val start: Int, val query: String)

/** The text after a suggestion was picked, the cursor to place and the mention that was inserted. */
data class MentionInsertion(val text: String, val cursor: Int, val mention: OutgoingMention)

/**
 * `@mention` autocomplete (Phase 112), pure so composers in any feature can use it. `@everyone` notifies every group
 * member and is offered (and accepted by peers) only for group admins.
 */
object Mentions {
    /** Stored `MentionEntity.userId` for `@everyone`; travels as an empty `Mention.user_id`. */
    const val EVERYONE = "everyone"
    const val EVERYONE_LABEL = "everyone"
    const val MAX_SUGGESTIONS = 8
    private const val MAX_QUERY_LENGTH = 32

    /** The mention being typed at [cursor], if any: `@` at the start of the text or after whitespace, no spaces after. */
    fun queryAt(text: String, cursor: Int): MentionQuery? {
        if (cursor !in 0..text.length) return null
        var i = cursor - 1
        while (i >= 0 && cursor - i <= MAX_QUERY_LENGTH + 1) {
            val c = text[i]
            if (c == '@') {
                val boundary = i == 0 || text[i - 1].isWhitespace()
                return if (boundary) MentionQuery(i, text.substring(i + 1, cursor)) else null
            }
            if (c.isWhitespace()) return null
            i--
        }
        return null
    }

    /**
     * Candidates matching [query] by display-name word prefix or username prefix (case-insensitive), `@everyone` first
     * when allowed. The local user is never suggested.
     */
    fun suggestions(
        query: MentionQuery,
        members: List<MentionCandidate>,
        selfId: String?,
        allowEveryone: Boolean,
    ): List<MentionCandidate> {
        val q = query.query.lowercase()
        val everyone = MentionCandidate(EVERYONE, EVERYONE_LABEL, EVERYONE_LABEL)
        val people = members.asSequence()
            .filter { it.userId != selfId }
            .filter { member ->
                q.isEmpty() ||
                    member.username?.lowercase()?.startsWith(q) == true ||
                    member.displayName.lowercase().split(' ').any { it.startsWith(q) }
            }
            .sortedBy { it.displayName.lowercase() }
            .toList()
        val head = if (allowEveryone && EVERYONE_LABEL.startsWith(q)) listOf(everyone) else emptyList()
        return (head + people).take(MAX_SUGGESTIONS)
    }

    /** Replaces the typed `@query` with `@Display Name ` and returns the mention covering `@Display Name`. */
    fun insert(text: String, query: MentionQuery, cursor: Int, candidate: MentionCandidate): MentionInsertion {
        val label = "@" + candidate.displayName
        val end = cursor.coerceIn(query.start, text.length)
        val updated = text.substring(0, query.start) + label + " " + text.substring(end)
        return MentionInsertion(updated, query.start + label.length + 1, OutgoingMention(query.start, label.length, candidate.userId))
    }

    /**
     * [mentions] (offsets into the text as typed) shifted onto the trimmed body that is stored and sent; spans that no
     * longer start with `@` or fall outside the body are dropped.
     */
    fun forBody(text: String, mentions: List<OutgoingMention>): List<OutgoingMention> {
        val lead = text.length - text.trimStart().length
        val bodyLength = text.trim().length
        return mentions
            .filter { it.start + it.length <= text.length && text[it.start] == '@' }
            .map { it.copy(start = it.start - lead) }
            .filter { it.start >= 0 && it.start + it.length <= bodyLength }
            .distinctBy { it.start }
            .sortedBy { it.start }
    }
}
