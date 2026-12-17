package com.aether.core.network.nqe

/** How typing indicators are emitted. */
sealed interface TypingIndicatorMode {
    /** Not sent at all (SURVIVAL_2G, OFFLINE). */
    data object Suppressed : TypingIndicatorMode

    /** At most one indicator per [intervalMillis] per chat. */
    data class Throttled(val intervalMillis: Long) : TypingIndicatorMode

    /** Sent on every state change. */
    data object RealTime : TypingIndicatorMode
}

/** How read/delivery receipts and presence leave the device. */
sealed interface ReceiptMode {
    /** Sent as soon as they are produced. */
    data object Immediate : ReceiptMode

    /** Merged into one `AckBatch` per chat/sender and flushed every [intervalMillis]. */
    data class Batched(val intervalMillis: Long) : ReceiptMode

    /** Held in the outbox until the link returns. */
    data object Deferred : ReceiptMode
}

enum class LinkPreviewMode {
    /** Never fetched (no network). */
    NONE,

    /** Only fetched when the user taps the link chip (SURVIVAL_2G). */
    ON_TAP,

    /** Fetched automatically, title/description only (no thumbnail bytes beyond the inline ThumbHash). */
    AUTO_COMPACT,

    /** Fetched automatically with the rich card. */
    AUTO_RICH,
}

data class MessagingPolicy(
    /** P1 text frames wait this long to coalesce into one radio burst (0 = send immediately). */
    val coalesceWindowMillis: Long,
    val typing: TypingIndicatorMode,
    val receipts: ReceiptMode,
    /** Online/last-seen presence updates are exchanged in real time. */
    val realTimePresence: Boolean,
    val linkPreviews: LinkPreviewMode,
    /** Messages are only queued locally (outbox), shown with the queued clock icon. */
    val queueOnly: Boolean,
    /** Background multi-device history sync is allowed. */
    val multiDeviceHistorySync: Boolean,
)

/** Media classes with distinct auto-download rules. */
enum class MediaClass { VOICE_NOTE, IMAGE, VIDEO, DOCUMENT, STORY }

data class MediaPolicy(
    /** Uploads and downloads are paused (OFFLINE); cached media and ThumbHashes still render. */
    val holdTransfers: Boolean,
    /** Largest auto-downloaded size per class; a missing class is tap-to-load only. */
    val autoDownloadMaxBytes: Map<MediaClass, Long>,
    /** Tap-to-load fetches the ~8 KB micro-preview before the full object. */
    val microPreviewFirst: Boolean,
    /** Videos may stream on tap instead of downloading fully first. */
    val tapToStreamVideo: Boolean,
    /** Auto-downloads fetch the HD rendition. */
    val hdMedia: Boolean,
    /** Stories are preloaded progressively in the background. */
    val preloadStories: Boolean,
    /** Encrypted cloud backup may run. */
    val backgroundBackup: Boolean,
) {
    fun shouldAutoDownload(mediaClass: MediaClass, sizeBytes: Long): Boolean =
        !holdTransfers && autoDownloadMaxBytes[mediaClass]?.let { sizeBytes <= it } == true
}

data class OpusPolicy(
    val minBitrateKbps: Int,
    val maxBitrateKbps: Int,
    val ptimeMillis: Int,
    val dtx: Boolean,
    val fec: Boolean,
    val red: Boolean,
    val stereo: Boolean,
    val spatialAudio: Boolean,
) {
    val minBitrateBps: Int get() = minBitrateKbps * 1000
    val maxBitrateBps: Int get() = maxBitrateKbps * 1000
}

enum class VideoCodec { AV1, VP9, VP8, H264 }

data class VideoPolicy(
    val minHeight: Int,
    val maxHeight: Int,
    val minFps: Int,
    val maxFps: Int,
    val svc: Boolean,
    val simulcast: Boolean,
    /** Preferred codecs, best first. */
    val codecs: List<VideoCodec>,
    /** Below this estimated bandwidth the call drops to audio-only (Audio-First Graceful Degradation). */
    val audioOnlyBelowKbps: Int?,
)

data class CallPolicy(
    val wanCallsAllowed: Boolean,
    /** Offer the Nearby local mesh instead (OFFLINE). */
    val offerLocalMesh: Boolean,
    val audioOnlyForced: Boolean,
    val opus: OpusPolicy?,
    /** `null` = video disabled (show the "audio optimized" pill). */
    val video: VideoPolicy?,
)

/** Everything the app does differently on one [NetworkProfile] (master spec §4 table). */
data class ProfilePolicy(
    val profile: NetworkProfile,
    val messaging: MessagingPolicy,
    val media: MediaPolicy,
    val calls: CallPolicy,
)

/**
 * Phase 061 — the single source of truth for profile-dependent behaviour, consumed by the scheduler, outbox,
 * media manager, WebRTC engine and UI. Values are the exact §4 table.
 */
object NetworkPolicy {
    const val KB = 1024L
    const val SURVIVAL_COALESCE_MILLIS = 250L
    const val CONSTRAINED_TYPING_THROTTLE_MILLIS = 4_000L
    const val SURVIVAL_RECEIPT_BATCH_MILLIS = 5_000L
    const val CONSTRAINED_RECEIPT_BATCH_MILLIS = 3_000L
    const val MICRO_PREVIEW_BYTES = 8 * KB

    private val offline = ProfilePolicy(
        profile = NetworkProfile.OFFLINE,
        messaging = MessagingPolicy(
            coalesceWindowMillis = 0,
            typing = TypingIndicatorMode.Suppressed,
            receipts = ReceiptMode.Deferred,
            realTimePresence = false,
            linkPreviews = LinkPreviewMode.NONE,
            queueOnly = true,
            multiDeviceHistorySync = false,
        ),
        media = MediaPolicy(
            holdTransfers = true,
            autoDownloadMaxBytes = emptyMap(),
            microPreviewFirst = true,
            tapToStreamVideo = false,
            hdMedia = false,
            preloadStories = false,
            backgroundBackup = false,
        ),
        calls = CallPolicy(wanCallsAllowed = false, offerLocalMesh = true, audioOnlyForced = true, opus = null, video = null),
    )

    private val survival = ProfilePolicy(
        profile = NetworkProfile.SURVIVAL_2G,
        messaging = MessagingPolicy(
            coalesceWindowMillis = SURVIVAL_COALESCE_MILLIS,
            typing = TypingIndicatorMode.Suppressed,
            receipts = ReceiptMode.Batched(SURVIVAL_RECEIPT_BATCH_MILLIS),
            realTimePresence = false,
            linkPreviews = LinkPreviewMode.ON_TAP,
            queueOnly = false,
            multiDeviceHistorySync = false,
        ),
        media = MediaPolicy(
            holdTransfers = false,
            autoDownloadMaxBytes = emptyMap(),
            microPreviewFirst = true,
            tapToStreamVideo = false,
            hdMedia = false,
            preloadStories = false,
            backgroundBackup = false,
        ),
        calls = CallPolicy(
            wanCallsAllowed = true,
            offerLocalMesh = false,
            audioOnlyForced = true,
            opus = OpusPolicy(6, 8, ptimeMillis = 60, dtx = true, fec = true, red = true, stereo = false, spatialAudio = false),
            video = null,
        ),
    )

    private val constrained = ProfilePolicy(
        profile = NetworkProfile.CONSTRAINED_3G,
        messaging = MessagingPolicy(
            coalesceWindowMillis = 0,
            typing = TypingIndicatorMode.Throttled(CONSTRAINED_TYPING_THROTTLE_MILLIS),
            receipts = ReceiptMode.Batched(CONSTRAINED_RECEIPT_BATCH_MILLIS),
            realTimePresence = false,
            linkPreviews = LinkPreviewMode.AUTO_COMPACT,
            queueOnly = false,
            multiDeviceHistorySync = false,
        ),
        media = MediaPolicy(
            holdTransfers = false,
            autoDownloadMaxBytes = mapOf(MediaClass.VOICE_NOTE to Long.MAX_VALUE, MediaClass.IMAGE to 30 * KB),
            microPreviewFirst = true,
            tapToStreamVideo = false,
            hdMedia = false,
            preloadStories = false,
            backgroundBackup = false,
        ),
        calls = CallPolicy(
            wanCallsAllowed = true,
            offerLocalMesh = false,
            audioOnlyForced = false,
            opus = OpusPolicy(12, 16, ptimeMillis = 40, dtx = true, fec = true, red = false, stereo = false, spatialAudio = false),
            video = VideoPolicy(
                minHeight = 144,
                maxHeight = 240,
                minFps = 10,
                maxFps = 15,
                svc = true,
                simulcast = false,
                codecs = listOf(VideoCodec.VP9, VideoCodec.VP8, VideoCodec.H264),
                audioOnlyBelowKbps = 80,
            ),
        ),
    )

    private val standard = ProfilePolicy(
        profile = NetworkProfile.STANDARD_4G,
        messaging = MessagingPolicy(
            coalesceWindowMillis = 0,
            typing = TypingIndicatorMode.RealTime,
            receipts = ReceiptMode.Immediate,
            realTimePresence = true,
            linkPreviews = LinkPreviewMode.AUTO_RICH,
            queueOnly = false,
            multiDeviceHistorySync = false,
        ),
        media = MediaPolicy(
            holdTransfers = false,
            autoDownloadMaxBytes = mapOf(MediaClass.VOICE_NOTE to Long.MAX_VALUE, MediaClass.IMAGE to 120 * KB),
            microPreviewFirst = false,
            tapToStreamVideo = true,
            hdMedia = false,
            preloadStories = false,
            backgroundBackup = false,
        ),
        calls = CallPolicy(
            wanCallsAllowed = true,
            offerLocalMesh = false,
            audioOnlyForced = false,
            opus = OpusPolicy(24, 32, ptimeMillis = 20, dtx = false, fec = true, red = false, stereo = false, spatialAudio = false),
            video = VideoPolicy(
                minHeight = 480,
                maxHeight = 720,
                minFps = 24,
                maxFps = 30,
                svc = false,
                simulcast = true,
                codecs = listOf(VideoCodec.VP9, VideoCodec.H264, VideoCodec.VP8),
                audioOnlyBelowKbps = 80,
            ),
        ),
    )

    private val unlimited = ProfilePolicy(
        profile = NetworkProfile.UNLIMITED_WIFI,
        messaging = MessagingPolicy(
            coalesceWindowMillis = 0,
            typing = TypingIndicatorMode.RealTime,
            receipts = ReceiptMode.Immediate,
            realTimePresence = true,
            linkPreviews = LinkPreviewMode.AUTO_RICH,
            queueOnly = false,
            multiDeviceHistorySync = true,
        ),
        media = MediaPolicy(
            holdTransfers = false,
            autoDownloadMaxBytes = MediaClass.entries.associateWith { Long.MAX_VALUE },
            microPreviewFirst = false,
            tapToStreamVideo = true,
            hdMedia = true,
            preloadStories = true,
            backgroundBackup = true,
        ),
        calls = CallPolicy(
            wanCallsAllowed = true,
            offerLocalMesh = false,
            audioOnlyForced = false,
            opus = OpusPolicy(48, 64, ptimeMillis = 20, dtx = false, fec = true, red = false, stereo = true, spatialAudio = true),
            video = VideoPolicy(
                minHeight = 1080,
                maxHeight = 1080,
                minFps = 30,
                maxFps = 60,
                svc = true,
                simulcast = true,
                codecs = listOf(VideoCodec.AV1, VideoCodec.VP9, VideoCodec.H264),
                audioOnlyBelowKbps = 80,
            ),
        ),
    )

    private val byProfile = mapOf(
        NetworkProfile.OFFLINE to offline,
        NetworkProfile.SURVIVAL_2G to survival,
        NetworkProfile.CONSTRAINED_3G to constrained,
        NetworkProfile.STANDARD_4G to standard,
        NetworkProfile.UNLIMITED_WIFI to unlimited,
    )

    fun of(profile: NetworkProfile): ProfilePolicy = byProfile.getValue(profile)
}
