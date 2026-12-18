package com.aether.core.sync.stories

import com.aether.core.database.model.StoryAudience
import com.aether.core.database.model.StoryMediaType
import java.io.File
import java.io.IOException

/** Phase 161 lifetime rules shared by the sender, the receiver and the sweeper. */
object StoryRules {
    /** Every story disappears 24 hours after it was posted (on every device and, via `expires_at`, on the relay). */
    const val TTL_SECONDS: Int = 24 * 60 * 60
    const val TTL_MILLIS: Long = TTL_SECONDS * 1_000L

    /** Longest caption or text card the studio accepts. */
    const val MAX_TEXT_LENGTH = 700

    /** Received `created_at` may lead our clock by at most this much (clock skew); later stamps are clamped. */
    const val MAX_CLOCK_SKEW_MILLIS = 5 * 60_000L
}

/** Media of a story as prepared by the studio: the rendered main image and its ~8 KB micro-preview. */
class StoryDraftMedia(
    val file: File,
    val previewFile: File?,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val thumbHash: ByteArray?,
    val durationMs: Long? = null,
)

/** A story to post: a photo/video ([media] set) or a text card ([media] null, [text] required). */
class StoryDraft(
    val audience: StoryAudience,
    val text: String? = null,
    val media: StoryDraftMedia? = null,
    /** Text-card styling produced by the studio ([StoryStyle.encode]). */
    val styleSpec: String? = null,
) {
    val mediaType: StoryMediaType get() = when {
        media == null -> StoryMediaType.TEXT_CARD
        media.mimeType.startsWith("video/") -> StoryMediaType.VIDEO
        media.mimeType.startsWith("audio/") -> StoryMediaType.AUDIO
        else -> StoryMediaType.IMAGE
    }

    init {
        require(audience != StoryAudience.UNKNOWN) { "a story needs an audience" }
        require((text?.length ?: 0) <= StoryRules.MAX_TEXT_LENGTH) { "story text too long" }
        require(media != null || !text.isNullOrBlank()) { "a text card needs text" }
    }
}

/** Where an encrypted media object lives and how to open it. [mediaKey] is secret: never log it. */
class StoryMediaPointer(val mediaId: String, val mediaKey: ByteArray, val sizeBytes: Long, val sha256: ByteArray?) {
    override fun toString(): String = "StoryMediaPointer(size=$sizeBytes, key=[REDACTED])"
}

/**
 * End-to-end encrypted media transport for stories, bound in `:feature:stories` to the `:core:media` tus uploader and
 * chunk reader (the server only ever stores AES-GCM ciphertext).
 */
interface StoryMediaTransfer {
    /** Encrypts [file] under a fresh key and uploads it. @throws IOException on a network failure (retried later). */
    suspend fun upload(file: File): StoryMediaPointer

    /** Downloads, decrypts and verifies [pointer] into [target]. @throws IOException when it cannot be fetched. */
    suspend fun download(pointer: StoryMediaPointer, target: File)
}

/** Whether our read-receipt privacy rule lets [userId] learn that we viewed their story. */
fun interface StoryViewPrivacy {
    suspend fun allowsViewReceiptTo(userId: String, isContact: Boolean): Boolean
}

/** Local files of stories: the main media and the micro-preview, named by story id. */
class StoryFiles(private val root: File) {
    fun main(id: String): File = File(root, "$id.media")

    fun preview(id: String): File = File(root, "$id.preview")

    fun ensureRoot(): File = root.apply { if (!isDirectory && !mkdirs()) throw IOException("cannot create story directory") }
}

/**
 * Text-card styling carried in `StoryContent.style_spec`: `v1;<font>;<argb>,<argb>[,…]` — a font key and the
 * gradient stops (hex ARGB). Compact and versioned; unknown or corrupt specs decode to `null` (default style).
 */
data class StoryStyle(val font: String, val gradient: List<Int>) {
    init {
        require(font.isNotEmpty() && font.none { it == ';' || it == ',' }) { "invalid font key" }
        require(gradient.size in 1..MAX_STOPS) { "a gradient has 1..$MAX_STOPS stops" }
    }

    fun encode(): String = "$VERSION;$font;" + gradient.joinToString(",") { Integer.toHexString(it).padStart(HEX_DIGITS, '0') }

    companion object {
        private const val VERSION = "v1"
        private const val MAX_STOPS = 4
        private const val HEX_DIGITS = 8
        private const val RADIX = 16
        private const val PARTS = 3

        fun decode(spec: String?): StoryStyle? {
            val parts = spec?.split(';') ?: return null
            if (parts.size != PARTS || parts[0] != VERSION) return null
            val stops = parts[2].split(',').map { it.toLongOrNull(RADIX)?.toInt() ?: return null }
            return runCatching { StoryStyle(parts[1], stops) }.getOrNull()
        }

        /** First gradient stop, sent as `background_argb` for clients that ignore the spec. */
        fun backgroundOf(spec: String): Int? = decode(spec)?.gradient?.first()
    }
}
