package com.aether.feature.calls.group

import com.aether.core.webrtc.group.GroupCallPhase
import com.aether.core.webrtc.group.layout.GroupLayoutMode
import kotlinx.collections.immutable.persistentListOf

/** Group screen states for UI and snapshot tests (pixel geometry for an 822×1300 px surface). */
object SampleGroupModels {
    fun grid() = GroupCallUiModel(
        phase = GroupCallPhase.CONNECTED,
        title = "Design crew",
        mode = GroupLayoutMode.GRID,
        tiles = persistentListOf(
            GroupTileUi("a", "Me", isLocal = true, x = 0, y = 0, width = 407, height = 560, micOn = false),
            GroupTileUi("b", "Bea Okafor", isLocal = false, x = 415, y = 0, width = 407, height = 560, glow = 0.8f),
            GroupTileUi("c", "Chen Wei", isLocal = false, x = 0, y = 568, width = 407, height = 560, handRaised = true),
            GroupTileUi("d", "Dara Haddad", isLocal = false, x = 415, y = 568, width = 407, height = 560),
        ),
        participantCount = 4,
        reactions = persistentListOf(ReactionUi(1, "🎉", "Bea Okafor")),
    )

    fun spotlight() = GroupCallUiModel(
        phase = GroupCallPhase.CONNECTED,
        title = "Design crew",
        mode = GroupLayoutMode.SPOTLIGHT,
        tiles = persistentListOf(GroupTileUi("c", "Cleo", isLocal = false, x = 0, y = 0, width = 822, height = 1100, screenShare = true)),
        filmstrip = persistentListOf(
            GroupTileUi("a", "Me", isLocal = true),
            GroupTileUi("b", "Bea Okafor", isLocal = false, glow = 0.6f),
            GroupTileUi("d", "Dara Haddad", isLocal = false, handRaised = true),
        ),
        participantCount = 4,
        presenter = "Cleo",
        spatialAvailable = true,
        spatialAudio = true,
    )
}
