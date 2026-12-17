package com.aether.core.database.search

import androidx.room.ColumnInfo
import com.aether.core.common.id.Ulid
import com.aether.core.database.model.MessageType
import java.time.Instant

/** One full-text search result row: a lightweight projection, the UI loads the full message on tap. */
data class MessageSearchHit(
    @ColumnInfo(name = "message_id") val messageId: Ulid,
    @ColumnInfo(name = "chat_id") val chatId: Ulid,
    @ColumnInfo(name = "local_id") val localId: Long,
    @ColumnInfo(name = "sender_user_id") val senderUserId: String?,
    @ColumnInfo(name = "type") val type: MessageType,
    @ColumnInfo(name = "timestamp") val timestamp: Instant,
    /** Short excerpt around the best match; matches wrapped in [SearchHighlight.START]/[SearchHighlight.END]. */
    @ColumnInfo(name = "snippet") val snippet: String,
    /** Whole body with every match wrapped in the same markers (FTS4 fallback: up to 64 tokens). */
    @ColumnInfo(name = "highlighted") val highlighted: String,
)

enum class SearchOrder {
    /**
     * Most recently stored first (`rowid DESC` = `local_id DESC`). The FTS index streams matches in this order, so
     * the query stops after `limit` rows instead of sorting every match — this keeps very common prefixes fast.
     * It equals chronological order except for back-filled history (linked-device transfer, restore), which ranks
     * by arrival time.
     */
    NEWEST_FIRST,

    /** Best BM25 match first (FTS5); the FTS4 fallback has no BM25 and degrades to [NEWEST_FIRST]. */
    RELEVANCE,
}

data class MessageSearchQuery(
    val text: String,
    val chatId: Ulid? = null,
    val order: SearchOrder = SearchOrder.NEWEST_FIRST,
    val limit: Int = DEFAULT_LIMIT,
) {
    companion object {
        const val DEFAULT_LIMIT = 50
    }
}

enum class SearchEngineKind { FTS5, FTS4 }

/** A string with highlight markers resolved into plain text plus match ranges (for `AnnotatedString` spans). */
data class HighlightedText(val text: String, val matches: List<IntRange>)

object SearchHighlight {
    /** Control characters never present in user text, so markers are unambiguous. */
    const val START = "\u0002"
    const val END = "\u0003"
    const val ELLIPSIS = "…"
    const val SNIPPET_TOKENS = 12

    fun parse(marked: String): HighlightedText {
        val out = StringBuilder(marked.length)
        val matches = ArrayList<IntRange>()
        var openAt = -1
        for (ch in marked) {
            when (ch.toString()) {
                START -> openAt = out.length
                END -> if (openAt >= 0) {
                    if (out.length > openAt) matches += openAt until out.length
                    openAt = -1
                }
                else -> out.append(ch)
            }
        }
        return HighlightedText(out.toString(), matches)
    }
}
