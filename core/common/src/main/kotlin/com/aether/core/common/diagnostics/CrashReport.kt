package com.aether.core.common.diagnostics

import com.aether.core.common.log.RedactedThrowable
import com.aether.core.common.log.Redactor
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Phase 193 — one zero-PII crash report. It carries code locations only: exception class names and stack frames.
 * Exception messages, thread names and every other free-form string are dropped or scrubbed by [CrashScrubber],
 * because they can quote phone numbers, chat identifiers or message text. The JSON produced by [CrashReportJson]
 * is exactly what the user inspects and exactly what is shared; nothing else leaves the device.
 */
@Serializable
data class CrashReport(
    val schema: Int = SCHEMA_VERSION,
    val id: String,
    /** Rounded down to the minute so the report cannot be correlated with a precise user action. */
    val occurredAtEpochMinute: Long,
    val app: AppInfo,
    val thread: String,
    val exception: ExceptionInfo,
) {
    companion object {
        const val SCHEMA_VERSION = 1
    }
}

@Serializable
data class AppInfo(
    val versionName: String,
    val versionCode: Long,
    val buildType: String,
    val sdkInt: Int,
    val abi: String,
)

/** A throwable reduced to its class name, a flag saying whether a message was dropped, frames and its cause. */
@Serializable
data class ExceptionInfo(
    val type: String,
    val messageRemoved: Boolean,
    val frames: List<String>,
    val omittedFrames: Int = 0,
    val cause: ExceptionInfo? = null,
)

/** Scrubs identifiers that may survive in code locations or thread names (defence in depth on top of [Redactor]). */
object CrashScrubber {
    private val rules: List<Pair<Regex, String>> = listOf(
        Regex(""""(?:[^"\\]|\\.)*"""") to "\"[STRING]\"",
        Regex("""\b[0-9A-HJKMNP-TV-Z]{26}\b""") to "[ID]",
        Regex("""\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\b""") to "[ID]",
        Regex("""(?:/data/(?:user|data)/\d+|/storage/emulated/\d+|/sdcard)[^\s)]*""") to "[PATH]",
        Regex("""\d{6,}""") to "[NUM]",
    )

    fun scrub(input: String): String = rules.fold(Redactor.redact(input)) { acc, (regex, replacement) -> regex.replace(acc, replacement) }
}

/** Builds [CrashReport]s from throwables; pure and deterministic given its inputs. */
object CrashReportFactory {
    const val MAX_FRAMES = 64
    private const val MAX_CAUSE_DEPTH = 8
    private const val MILLIS_PER_MINUTE = 60_000L

    fun create(id: String, throwable: Throwable, threadName: String, nowMillis: Long, app: AppInfo): CrashReport = CrashReport(
        id = id,
        occurredAtEpochMinute = nowMillis / MILLIS_PER_MINUTE,
        app = app,
        thread = CrashScrubber.scrub(threadName),
        exception = describe(throwable, depth = 0, seen = mutableSetOf()),
    )

    private fun describe(t: Throwable, depth: Int, seen: MutableSet<Throwable>): ExceptionInfo {
        seen += t
        val frames = t.stackTrace.take(MAX_FRAMES).map { CrashScrubber.scrub(it.toString()) }
        val cause = t.cause?.takeIf { depth < MAX_CAUSE_DEPTH && it !in seen }?.let { describe(it, depth + 1, seen) }
        return ExceptionInfo(
            type = originalType(t),
            messageRemoved = !t.message.isNullOrEmpty(),
            frames = frames,
            omittedFrames = (t.stackTrace.size - MAX_FRAMES).coerceAtLeast(0),
            cause = cause,
        )
    }

    /** [RedactedThrowable] wraps the real class; report the original class name. */
    private fun originalType(t: Throwable): String = (t as? RedactedThrowable)?.originalClassName ?: t.javaClass.name
}

/** The single JSON encoding used for storage, display and sharing (so what the user reads is what is sent). */
object CrashReportJson {
    val json: Json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encode(report: CrashReport): String = json.encodeToString(CrashReport.serializer(), report)

    fun decode(text: String): CrashReport = json.decodeFromString(CrashReport.serializer(), text)
}
