package com.aether.feature.calls.testing

import com.aether.core.common.id.Ulid
import com.aether.core.database.entity.CallLogEntity
import com.aether.core.database.model.CallDirection
import com.aether.core.database.model.CallOutcome
import com.aether.core.database.model.CallType
import com.aether.core.webrtc.history.CallQualityGrade
import com.aether.feature.calls.history.CallHistoryRowUi
import java.time.Instant

object HistorySamples {
    private fun entry(id: String, outcome: CallOutcome, type: CallType, peer: String?) = CallLogEntity(
        id = Ulid.parse(id),
        callId = id,
        peerUserId = peer,
        direction = CallDirection.INCOMING,
        type = type,
        outcome = outcome,
        startedAt = Instant.EPOCH,
    )

    val rows: List<CallHistoryRowUi> = listOf(
        CallHistoryRowUi(
            id = "01HX0000000000000000000001",
            name = "Alex Rivera",
            avatarSeed = "0102",
            group = false,
            video = true,
            incoming = false,
            outcome = CallOutcome.ANSWERED,
            timeLabel = "10:12",
            duration = "12:04",
            quality = CallQualityGrade.GOOD,
            entry = entry("01HX0000000000000000000001", CallOutcome.ANSWERED, CallType.VIDEO, "0102"),
        ),
        CallHistoryRowUi(
            id = "01HX0000000000000000000002",
            name = "Bea Okafor",
            avatarSeed = "0304",
            group = false,
            video = false,
            incoming = true,
            outcome = CallOutcome.MISSED,
            timeLabel = "09:40",
            duration = null,
            quality = null,
            entry = entry("01HX0000000000000000000002", CallOutcome.MISSED, CallType.VOICE, "0304"),
        ),
        CallHistoryRowUi(
            id = "01HX0000000000000000000003",
            name = null,
            avatarSeed = "room",
            group = true,
            video = false,
            incoming = true,
            outcome = CallOutcome.ANSWERED,
            timeLabel = "Nov 11",
            duration = "48:10",
            quality = CallQualityGrade.FAIR,
            entry = entry("01HX0000000000000000000003", CallOutcome.ANSWERED, CallType.GROUP_VOICE, null),
        ),
    )
}
