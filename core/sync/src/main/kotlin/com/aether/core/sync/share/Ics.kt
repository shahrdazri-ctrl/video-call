package com.aether.core.sync.share

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** One calendar event as shared in a chat (Phase 116). [end] is exclusive; all-day events span whole local days. */
data class CalendarEvent(
    val uid: String,
    val title: String,
    val start: Instant,
    val end: Instant,
    val allDay: Boolean = false,
    val location: String? = null,
    val description: String? = null,
    /** Zone the organizer planned in, for displaying all-day and floating times; UTC when unknown. */
    val zone: ZoneId = ZoneOffset.UTC,
) {
    init {
        require(title.isNotBlank()) { "event without a title" }
        require(!end.isBefore(start)) { "event ends before it starts" }
    }
}

/**
 * Minimal RFC 5545 support for one `VEVENT`: what other calendar apps put in `.ics` invites (UTC, `TZID=` and floating
 * date-times, `VALUE=DATE` all-day events, line folding and text escaping). Unknown properties are ignored.
 */
object Ics {
    private const val MAX_LINE_OCTETS = 75
    private const val MAX_TEXT = 4_000
    private val UTC_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
    private val LOCAL_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val DATE_FORMAT = DateTimeFormatter.BASIC_ISO_DATE

    fun build(event: CalendarEvent, stamp: Instant): String {
        val lines = buildList {
            add("BEGIN:VCALENDAR")
            add("VERSION:2.0")
            add("PRODID:-//Aether//Chat//EN")
            add("BEGIN:VEVENT")
            add("UID:${escape(event.uid)}")
            add("DTSTAMP:${UTC_FORMAT.format(stamp)}")
            if (event.allDay) {
                add("DTSTART;VALUE=DATE:${DATE_FORMAT.format(event.start.atZone(event.zone).toLocalDate())}")
                add("DTEND;VALUE=DATE:${DATE_FORMAT.format(event.end.atZone(event.zone).toLocalDate())}")
            } else {
                add("DTSTART:${UTC_FORMAT.format(event.start)}")
                add("DTEND:${UTC_FORMAT.format(event.end)}")
            }
            add("SUMMARY:${escape(event.title)}")
            event.location?.let { add("LOCATION:${escape(it)}") }
            event.description?.let { add("DESCRIPTION:${escape(it)}") }
            add("END:VEVENT")
            add("END:VCALENDAR")
        }
        return lines.joinToString("") { fold(it) + "\r\n" }
    }

    /** The first `VEVENT` in [text], or null when it has no usable UID, summary or start. */
    fun parse(text: String, fallbackZone: ZoneId = ZoneOffset.UTC): CalendarEvent? {
        val props = unfold(text).let(::eventProperties) ?: return null
        val uid = props["UID"]?.value?.let(::unescape)?.takeIf { it.isNotBlank() } ?: return null
        val title = props["SUMMARY"]?.value?.let(::unescape)?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_TEXT) ?: return null
        val startProp = props["DTSTART"] ?: return null
        val allDay = startProp.params["VALUE"].equals("DATE", ignoreCase = true) || startProp.value.length == DATE_LENGTH
        val zone = startProp.params["TZID"]?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: fallbackZone
        val start = time(startProp, zone) ?: return null
        val end = props["DTEND"]?.let { time(it, zone) }
            ?: if (allDay) start.atZone(zone).plusDays(1).toInstant() else start
        return runCatching {
            CalendarEvent(
                uid = uid,
                title = title,
                start = start,
                end = if (end.isBefore(start)) start else end,
                allDay = allDay,
                location = props["LOCATION"]?.value?.let(::unescape)?.takeIf { it.isNotBlank() }?.take(MAX_TEXT),
                description = props["DESCRIPTION"]?.value?.let(::unescape)?.takeIf { it.isNotBlank() }?.take(MAX_TEXT),
                zone = zone,
            )
        }.getOrNull()
    }

    private data class Property(val value: String, val params: Map<String, String>)

    private fun eventProperties(lines: List<String>): Map<String, Property>? {
        val begin = lines.indexOfFirst { it.equals("BEGIN:VEVENT", ignoreCase = true) }
        if (begin < 0) return null
        val props = LinkedHashMap<String, Property>()
        for (line in lines.drop(begin + 1)) {
            if (line.equals("END:VEVENT", ignoreCase = true)) break
            val colon = line.indexOf(':').takeIf { it > 0 } ?: continue
            val head = line.substring(0, colon).split(';')
            val name = head.first().uppercase()
            val params = head.drop(1).mapNotNull { p ->
                p.split('=', limit = 2).takeIf { it.size == 2 }?.let { (k, v) -> k.uppercase() to v.trim('"') }
            }.toMap()
            props.putIfAbsent(name, Property(line.substring(colon + 1), params))
        }
        return props
    }

    private fun time(prop: Property, zone: ZoneId): Instant? = try {
        val value = prop.value.trim()
        when {
            value.length == DATE_LENGTH -> LocalDate.parse(value, DATE_FORMAT).atStartOfDay(zone).toInstant()
            value.endsWith("Z") -> Instant.from(UTC_FORMAT.parse(value))
            else -> LocalDateTime.parse(value, LOCAL_FORMAT).atZone(zone).toInstant()
        }
    } catch (_: DateTimeParseException) {
        null
    }

    /** RFC 5545 §3.1: a CRLF followed by a space or tab continues the previous line. */
    private fun unfold(text: String): List<String> {
        val out = mutableListOf<StringBuilder>()
        text.replace("\r\n", "\n").split('\n').forEach { raw ->
            val continuation = (raw.startsWith(" ") || raw.startsWith("\t")) && out.isNotEmpty()
            if (continuation) out.last().append(raw.substring(1)) else out += StringBuilder(raw)
        }
        return out.map { it.toString() }.filter { it.isNotBlank() }
    }

    /** Folds at 75 octets without splitting a UTF-8 sequence. */
    private fun fold(line: String): String {
        if (line.toByteArray().size <= MAX_LINE_OCTETS) return line
        val out = StringBuilder()
        var octets = 0
        var i = 0
        while (i < line.length) {
            val cp = line.codePointAt(i)
            val chars = Character.charCount(cp)
            val size = String(Character.toChars(cp)).toByteArray().size
            if (octets + size > MAX_LINE_OCTETS) {
                out.append("\r\n ")
                octets = 1
            }
            out.appendCodePoint(cp)
            octets += size
            i += chars
        }
        return out.toString()
    }

    private fun escape(value: String): String =
        value.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r\n", "\\n").replace("\n", "\\n")

    private fun unescape(value: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                val next = value[i + 1]
                out.append(if (next == 'n' || next == 'N') '\n' else next)
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    private const val DATE_LENGTH = 8
}
