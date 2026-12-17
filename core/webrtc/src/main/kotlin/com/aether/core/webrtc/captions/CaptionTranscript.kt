package com.aether.core.webrtc.captions

import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/**
 * Keeps the floating caption box short (Phase 157): the last [maxLines] committed lines plus the live partial, with
 * committed lines fading out after [lineTtlMs] of silence. Long finals are wrapped at word boundaries to [maxChars].
 */
class CaptionTranscript(
    private val maxLines: Int = MAX_LINES,
    private val maxChars: Int = MAX_CHARS,
    private val lineTtlMs: Long = LINE_TTL_MS,
) {
    private data class Line(val text: String, val atMillis: Long)

    private val committed = ArrayDeque<Line>()
    private var partial: String = ""

    fun onSegment(segment: CaptionSegment, nowMillis: Long) {
        val text = segment.text.trim()
        if (!segment.final) {
            partial = text
            return
        }
        partial = ""
        if (text.isEmpty()) return
        wrap(text).forEach { committed.addLast(Line(it, nowMillis)) }
        while (committed.size > maxLines) committed.removeFirst()
    }

    fun lines(nowMillis: Long): ImmutableList<String> {
        while (committed.isNotEmpty() && nowMillis - committed.first().atMillis > lineTtlMs) committed.removeFirst()
        val visible = committed.map { it.text } + listOfNotNull(partial.takeIf { it.isNotEmpty() }?.let { wrap(it).last() })
        return visible.takeLast(maxLines).toImmutableList()
    }

    fun clear() {
        committed.clear()
        partial = ""
    }

    private fun wrap(text: String): List<String> {
        val lines = ArrayList<String>()
        val current = StringBuilder()
        for (word in text.split(' ').filter { it.isNotEmpty() }) {
            if (current.isNotEmpty() && current.length + 1 + word.length > maxChars) {
                lines += current.toString()
                current.clear()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(word)
        }
        if (current.isNotEmpty()) lines += current.toString()
        return lines
    }

    companion object {
        const val MAX_LINES = 2
        const val MAX_CHARS = 42
        const val LINE_TTL_MS = 6_000L
    }
}
