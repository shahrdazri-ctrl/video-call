package com.aether.core.common.log

/**
 * The only sanctioned logging entry point (law 5; Detekt forbids android.util.Log elsewhere).
 *
 * Two layers of protection:
 * 1. Compile-time: callers pass [Redacted] wrappers for anything sensitive; `toString()` of a [Redacted]
 *    never contains the value, so string templates cannot leak it.
 * 2. Runtime: every rendered message passes through [Redactor] which masks phone numbers, emails,
 *    JWT/bearer tokens, long hex/base64 blobs (keys, ciphertexts) before it reaches any [LogSink].
 */
object SafeLogger {
    enum class Level { VERBOSE, DEBUG, INFO, WARN, ERROR }

    @Volatile
    private var sinks: List<LogSink> = emptyList()

    @Volatile
    var minLevel: Level = Level.INFO

    fun install(sink: LogSink) {
        sinks = sinks + sink
    }

    fun uninstallAll() {
        sinks = emptyList()
    }

    fun v(tag: String, message: () -> String) = log(Level.VERBOSE, tag, null, message)
    fun d(tag: String, message: () -> String) = log(Level.DEBUG, tag, null, message)
    fun i(tag: String, message: () -> String) = log(Level.INFO, tag, null, message)
    fun w(tag: String, throwable: Throwable? = null, message: () -> String) = log(Level.WARN, tag, throwable, message)
    fun e(tag: String, throwable: Throwable? = null, message: () -> String) = log(Level.ERROR, tag, throwable, message)

    private fun log(level: Level, tag: String, throwable: Throwable?, message: () -> String) {
        val current = sinks
        if (current.isEmpty() || level < minLevel) return
        val safe = Redactor.redact(message())
        val safeThrowable = throwable?.let { RedactedThrowable.from(it) }
        current.forEach { it.write(level, tag, safe, safeThrowable) }
    }
}

fun interface LogSink {
    fun write(level: SafeLogger.Level, tag: String, message: String, throwable: Throwable?)
}

/** Wraps a sensitive value. Its string form is a fixed mask plus a short non-reversible length hint. */
@JvmInline
value class Redacted<T>(private val value: T) {
    fun reveal(): T = value
    override fun toString(): String = "[REDACTED]"
}

fun <T> T.redacted(): Redacted<T> = Redacted(this)

/** Pattern-based scrubber applied to every log line and crash report (also used by Phase 193). */
object Redactor {
    private val rules: List<Pair<Regex, String>> = listOf(
        Regex("""(?i)bearer\s+[a-z0-9._\-]+""") to "Bearer [TOKEN]",
        Regex("""eyJ[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]*""") to "[JWT]",
        Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""") to "[EMAIL]",
        Regex("""\+?\d[\d\s().\-]{7,}\d""") to "[PHONE]",
        Regex("""\b[0-9a-fA-F]{32,}\b""") to "[HEX]",
        Regex("""[A-Za-z0-9+/]{40,}={0,2}""") to "[B64]",
        Regex("""(?i)(password|passphrase|secret|token|otp|pin|key)\s*[=:]\s*\S+""") to "$1=[REDACTED]",
    )

    fun redact(input: String): String = rules.fold(input) { acc, (regex, replacement) -> regex.replace(acc, replacement) }
}

/** Throwable copy whose messages are redacted while preserving class names and stack frames. */
class RedactedThrowable private constructor(
    val originalClassName: String,
    message: String?,
    cause: RedactedThrowable?,
) : Throwable(message, cause) {
    override fun toString(): String = if (message == null) originalClassName else "$originalClassName: $message"

    companion object {
        fun from(t: Throwable, depth: Int = 0): RedactedThrowable {
            val cause = t.cause?.takeIf { depth < MAX_CAUSE_DEPTH && it !== t }?.let { from(it, depth + 1) }
            return RedactedThrowable(t.javaClass.name, t.message?.let(Redactor::redact), cause).also {
                it.stackTrace = t.stackTrace
            }
        }

        private const val MAX_CAUSE_DEPTH = 8
    }
}
