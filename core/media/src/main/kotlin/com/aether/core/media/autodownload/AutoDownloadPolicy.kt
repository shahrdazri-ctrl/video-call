package com.aether.core.media.autodownload

import androidx.compose.runtime.Immutable
import com.aether.core.database.model.AttachmentKind
import com.aether.core.media.network.MediaNetworkProfile
import com.aether.core.media.network.MediaNetworkState

/** Rows of the user-facing auto-download matrix. */
enum class AutoDownloadNetwork { ROAMING_2G, CELLULAR, WIFI }

/** Columns of the matrix. */
enum class AutoDownloadCategory { PHOTOS, VOICE_NOTES, VIDEOS, DOCUMENTS }

enum class AutoDownloadDecision {
    /** Show the ThumbHash only; the user taps to load. */
    NONE,

    /** Fetch just the < 10 KB micro-preview. */
    MICRO_PREVIEW_ONLY,

    /** Download the full attachment now. */
    FULL,
}

/** The 3×4 toggle matrix plus a document size ceiling. */
@Immutable
data class AutoDownloadMatrix(
    val enabled: Map<AutoDownloadNetwork, Set<AutoDownloadCategory>>,
    val maxDocumentBytes: Long = DEFAULT_MAX_DOCUMENT_BYTES,
) {
    fun isEnabled(network: AutoDownloadNetwork, category: AutoDownloadCategory): Boolean = category in enabled[network].orEmpty()

    fun with(network: AutoDownloadNetwork, category: AutoDownloadCategory, on: Boolean): AutoDownloadMatrix {
        val current = enabled[network].orEmpty()
        return copy(enabled = enabled + (network to if (on) current + category else current - category))
    }

    companion object {
        const val DEFAULT_MAX_DOCUMENT_BYTES = 100L * 1024 * 1024

        /**
         * §4 defaults: zero auto-download on 2G/roaming; photos and voice notes on cellular (videos stream on tap);
         * everything on Wi-Fi.
         */
        val DEFAULT = AutoDownloadMatrix(
            mapOf(
                AutoDownloadNetwork.ROAMING_2G to emptySet(),
                AutoDownloadNetwork.CELLULAR to setOf(AutoDownloadCategory.PHOTOS, AutoDownloadCategory.VOICE_NOTES),
                AutoDownloadNetwork.WIFI to AutoDownloadCategory.entries.toSet(),
            ),
        )
    }
}

/** Pure decision logic: matrix toggle × live network profile × attachment kind/size. */
object AutoDownloadPolicy {
    /** Micro-images on CONSTRAINED_3G are allowed below this size (§4: "< 30KB micro-images only"). */
    const val CONSTRAINED_IMAGE_LIMIT = 30 * 1024L

    fun bucket(state: MediaNetworkState): AutoDownloadNetwork? = when {
        state.profile == MediaNetworkProfile.OFFLINE -> null
        state.isRoaming || state.profile == MediaNetworkProfile.SURVIVAL_2G -> AutoDownloadNetwork.ROAMING_2G
        !state.isMetered || state.profile == MediaNetworkProfile.UNLIMITED_WIFI -> AutoDownloadNetwork.WIFI
        else -> AutoDownloadNetwork.CELLULAR
    }

    fun category(kind: AttachmentKind): AutoDownloadCategory = when (kind) {
        AttachmentKind.IMAGE, AttachmentKind.STICKER, AttachmentKind.GIF -> AutoDownloadCategory.PHOTOS
        AttachmentKind.VOICE_NOTE, AttachmentKind.AUDIO -> AutoDownloadCategory.VOICE_NOTES
        AttachmentKind.VIDEO, AttachmentKind.VIDEO_CIRCLE -> AutoDownloadCategory.VIDEOS
        AttachmentKind.DOCUMENT, AttachmentKind.UNKNOWN -> AutoDownloadCategory.DOCUMENTS
    }

    fun decide(matrix: AutoDownloadMatrix, state: MediaNetworkState, kind: AttachmentKind, sizeBytes: Long): AutoDownloadDecision {
        val network = bucket(state) ?: return AutoDownloadDecision.NONE
        val category = category(kind)
        val photo = category == AutoDownloadCategory.PHOTOS
        if (!matrix.isEnabled(network, category)) {
            // Photos still get their tiny preview on any non-2G link so the bubble sharpens without a tap.
            val preview = photo && network != AutoDownloadNetwork.ROAMING_2G
            return if (preview) AutoDownloadDecision.MICRO_PREVIEW_ONLY else AutoDownloadDecision.NONE
        }
        if (category == AutoDownloadCategory.DOCUMENTS && sizeBytes > matrix.maxDocumentBytes) return AutoDownloadDecision.NONE
        return when (state.profile) {
            MediaNetworkProfile.OFFLINE -> AutoDownloadDecision.NONE
            // The user opted in for 2G/roaming: still only previews for images, full voice notes (≈1 KB/s).
            MediaNetworkProfile.SURVIVAL_2G -> when (category) {
                AutoDownloadCategory.PHOTOS -> AutoDownloadDecision.MICRO_PREVIEW_ONLY
                AutoDownloadCategory.VOICE_NOTES -> AutoDownloadDecision.FULL
                else -> AutoDownloadDecision.NONE
            }
            MediaNetworkProfile.CONSTRAINED_3G -> when (category) {
                AutoDownloadCategory.PHOTOS ->
                    if (sizeBytes <= CONSTRAINED_IMAGE_LIMIT) AutoDownloadDecision.FULL else AutoDownloadDecision.MICRO_PREVIEW_ONLY
                AutoDownloadCategory.VOICE_NOTES -> AutoDownloadDecision.FULL
                else -> AutoDownloadDecision.NONE
            }
            MediaNetworkProfile.STANDARD_4G, MediaNetworkProfile.UNLIMITED_WIFI -> AutoDownloadDecision.FULL
        }
    }
}
