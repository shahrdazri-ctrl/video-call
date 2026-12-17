package com.aether.feature.chat.conversation

import com.aether.core.designsystem.bubble.BubbleClusterer
import com.aether.core.designsystem.bubble.ClusterInput
import com.aether.core.designsystem.bubble.ClusterPosition
import com.aether.feature.chat.model.MessageKind
import com.aether.feature.chat.model.MessageUiModel
import com.aether.feature.chat.model.TimelineItem
import java.time.Instant
import java.time.ZoneId

/**
 * Pure timeline geometry for the reverse-layout conversation list (Phases 090–091), unit-tested. Index 0 is the
 * newest row; "older" neighbours have higher indices.
 */
object TimelineMath {
    /** Rows from the bottom within which the list counts as "at the live edge" (no jump FAB, read marking on). */
    const val LIVE_EDGE_ROWS = 2

    private const val SELF_KEY = "self"

    private fun MessageUiModel.clusterKey(): String = if (isOutgoing) SELF_KEY else senderId.orEmpty()

    private fun MessageUiModel.clusters(): Boolean = kind != MessageKind.SYSTEM && kind != MessageKind.CALL_EVENT

    private fun TimelineItem?.asMessage(): MessageUiModel? = (this as? TimelineItem.Message)?.message?.takeIf { it.clusters() }

    private fun input(message: MessageUiModel) = ClusterInput(message.clusterKey(), message.timestampMillis)

    /**
     * Position of [current] inside its 90-second same-sender cluster. Dividers between two rows break a cluster
     * because they are the row's neighbour instead of a message.
     */
    fun clusterPosition(newer: TimelineItem?, current: MessageUiModel, older: TimelineItem?): ClusterPosition {
        if (!current.clusters()) return ClusterPosition.Single
        val joinsOlder = older.asMessage()?.let { BubbleClusterer.joins(input(it), input(current)) } == true
        val joinsNewer = newer.asMessage()?.let { BubbleClusterer.joins(input(current), input(it)) } == true
        return when {
            joinsOlder && joinsNewer -> ClusterPosition.Middle
            joinsOlder -> ClusterPosition.Bottom
            joinsNewer -> ClusterPosition.Top
            else -> ClusterPosition.Single
        }
    }

    /** Group chats name the sender on the first bubble of each incoming cluster. */
    fun showsSender(isGroup: Boolean, current: MessageUiModel, position: ClusterPosition): Boolean =
        isGroup && !current.isOutgoing && !position.joinsPrevious

    fun indexOfMessage(items: List<TimelineItem?>, messageId: String): Int =
        items.indexOfFirst { it is TimelineItem.Message && it.message.id == messageId }

    fun indexOfUnreadDivider(items: List<TimelineItem?>): Int = items.indexOfFirst { it is TimelineItem.UnreadDivider }

    /**
     * Day shown by the floating date pill: the day of the top-most visible row ([topIndex] is the highest visible
     * index in reverse layout), looking further up past dividers when needed.
     */
    fun pillDay(items: List<TimelineItem?>, topIndex: Int, zone: ZoneId): Long? {
        if (topIndex !in items.indices) return null
        for (i in topIndex downTo 0) {
            when (val item = items[i]) {
                is TimelineItem.Message -> return Instant.ofEpochMilli(item.message.timestampMillis).atZone(zone).toLocalDate().toEpochDay()
                is TimelineItem.DayDivider -> return item.epochDay
                else -> Unit
            }
        }
        return null
    }

    /** The jump-to-bottom FAB appears once the user scrolled away from the live edge. */
    fun showJumpFab(firstVisibleIndex: Int): Boolean = firstVisibleIndex > LIVE_EDGE_ROWS

    /** Newest message plus the incoming ones in view, used for read marking while at the live edge. */
    fun readCandidates(items: List<TimelineItem?>, visible: IntRange): Pair<MessageUiModel?, List<MessageUiModel>> {
        val newest = items.firstNotNullOfOrNull { (it as? TimelineItem.Message)?.message }
        val incoming = visible.mapNotNull { items.getOrNull(it) as? TimelineItem.Message }
            .map { it.message }
            .filter { !it.isOutgoing }
        return newest to incoming
    }
}
