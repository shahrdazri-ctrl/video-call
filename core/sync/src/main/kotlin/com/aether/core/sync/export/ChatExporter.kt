package com.aether.core.sync.export

import android.content.ContentResolver
import android.net.Uri
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.database.dao.ChatDao
import com.aether.core.database.dao.MessageDao
import com.aether.core.database.dao.UserDao
import com.aether.core.database.model.AttachmentKind
import com.aether.core.database.model.MessageType
import com.aether.core.database.relation.MessageWithRelations
import com.aether.core.sync.chat.MessageText
import com.aether.core.sync.chat.VCard
import com.aether.core.sync.share.Ics
import java.io.File
import java.io.OutputStream
import java.io.Writer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What an export produces (Phase 118). */
enum class ExportFormat(val mimeType: String, val extension: String) {
    MARKDOWN("text/markdown", "md"),
    HTML("text/html", "html"),

    /** `chat.md` + `chat.html` + portable `chat.json`, plus `media/` when media is included. */
    ZIP("application/zip", "zip"),
}

data class ExportOptions(val format: ExportFormat, val includeMedia: Boolean = false, val zone: ZoneId = ZoneId.systemDefault())

data class ExportResult(val messages: Int, val mediaFiles: Int, val skippedMedia: Int)

/** One message in the portable `chat.json` (stable field names; additive changes only). */
@Serializable
data class PortableMessage(
    val id: String,
    val timestamp: String,
    val sender: String?,
    val senderName: String,
    val outgoing: Boolean,
    val type: String,
    val text: String? = null,
    val replyTo: String? = null,
    val threadRoot: String? = null,
    val media: List<String> = emptyList(),
    val latitude: Double? = null,
    val longitude: Double? = null,
    val vcard: String? = null,
    val ics: String? = null,
    val pollQuestion: String? = null,
    val pollOptions: List<String> = emptyList(),
    val deleted: Boolean = false,
)

@Serializable
data class PortableChat(
    val format: String = "aether-chat-export",
    val version: Int = 1,
    val chatId: String,
    val title: String,
    val exportedAt: String,
    val messages: List<PortableMessage>,
)

/**
 * Exports a chat into a document the user picked with the Storage Access Framework (`ACTION_CREATE_DOCUMENT`): clean,
 * timestamped Markdown or HTML, or a ZIP that also carries a portable JSON transcript and, optionally, the media files.
 *
 * Messages are read page by page (keyset pagination) on the IO dispatcher. View-once media is never
 * exported (only a marker), and deleted messages appear as tombstones. Nothing about the content is logged.
 */
class ChatExporter(
    private val chats: ChatDao,
    private val messages: MessageDao,
    private val users: UserDao,
    private val resolver: () -> ContentResolver,
    private val clock: Clock,
    private val dispatchers: AetherDispatchers,
) {
    suspend fun exportTo(uri: Uri, chatId: Ulid, options: ExportOptions): ExportResult = withContext(dispatchers.io) {
        val out = resolver().openOutputStream(uri, "wt") ?: error("document not writable")
        out.use { export(chatId, options, it) }
    }

    suspend fun export(chatId: Ulid, options: ExportOptions, out: OutputStream): ExportResult = withContext(dispatchers.io) {
        val title = chatTitle(chatId)
        val rows = collect(chatId)
        val exportedAt = Instant.ofEpochMilli(clock.nowMillis())
        val render = Renderer(title, exportedAt, options.zone, names(rows))
        when (options.format) {
            ExportFormat.MARKDOWN -> out.bufferedWriter().let { w -> render.markdown(rows, w, mediaNames = emptyMap()); w.flush() }
            ExportFormat.HTML -> out.bufferedWriter().let { w -> render.html(rows, w, mediaNames = emptyMap()); w.flush() }
            ExportFormat.ZIP -> return@withContext zip(chatId, rows, render, options, out)
        }
        ExportResult(rows.size, 0, 0)
    }

    /** Suggested document name, e.g. `Aether chat - Book club - 2026-12-17.zip`. */
    suspend fun suggestedName(chatId: Ulid, format: ExportFormat): String {
        val date = DateTimeFormatter.ISO_LOCAL_DATE.format(Instant.ofEpochMilli(clock.nowMillis()).atZone(ZoneId.systemDefault()))
        val safe = chatTitle(chatId).replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(MAX_TITLE_IN_NAME).trim()
        return "Aether chat - $safe - $date.${format.extension}"
    }

    private suspend fun zip(
        chatId: Ulid,
        rows: List<MessageWithRelations>,
        render: Renderer,
        options: ExportOptions,
        out: OutputStream,
    ): ExportResult {
        var copied = 0
        var skipped = 0
        val mediaNames = LinkedHashMap<String, String>()
        ZipOutputStream(out.buffered()).use { zip ->
            if (options.includeMedia) {
                rows.filterNot { it.message.isViewOnce || it.message.isRevoked }.forEach { row ->
                    row.attachments.sortedBy { it.position }.forEach { attachment ->
                        coroutineContext.ensureActive()
                        val file = attachment.localPath?.let(::File)?.takeIf { it.isFile && it.canRead() }
                        if (file == null) {
                            skipped++
                            return@forEach
                        }
                        val name = "media/${row.message.id}-${attachment.position}.${extensionOf(attachment.fileName, attachment.mimeType)}"
                        zip.putNextEntry(ZipEntry(name))
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                        mediaNames[attachment.id.toString()] = name
                        copied++
                    }
                }
            }
            val writer = zip.writer()
            zip.putNextEntry(ZipEntry("chat.md"))
            render.markdown(rows, writer, mediaNames)
            writer.flush()
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("chat.html"))
            render.html(rows, writer, mediaNames)
            writer.flush()
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("chat.json"))
            writer.write(JSON.encodeToString(PortableChat.serializer(), render.portable(chatId, rows, mediaNames)))
            writer.flush()
            zip.closeEntry()
        }
        SafeLogger.i(TAG) { "chat exported: ${rows.size} messages, $copied media, $skipped media unavailable" }
        return ExportResult(rows.size, copied, skipped)
    }

    private suspend fun collect(chatId: Ulid): List<MessageWithRelations> {
        val all = ArrayList<MessageWithRelations>()
        var after = Instant.EPOCH
        var afterLocalId = -1L
        while (true) {
            coroutineContext.ensureActive()
            val page = messages.exportPage(chatId, after, afterLocalId, PAGE)
            all += page.filterNot { it.message.type == MessageType.SYSTEM && it.message.body.isNullOrBlank() }
            if (page.size < PAGE) return all
            after = page.last().message.timestamp
            afterLocalId = page.last().message.localId
        }
    }

    private suspend fun names(rows: List<MessageWithRelations>): Map<String, String> {
        val ids = rows.mapNotNull { it.message.senderUserId }.distinct()
        return ids.chunked(SQL_VARIABLES).flatMap { users.getAll(it) }.associate { it.id to it.displayName }
    }

    private suspend fun chatTitle(chatId: Ulid): String {
        val chat = chats.get(chatId) ?: return chatId.toString()
        return chat.title?.takeIf { it.isNotBlank() }
            ?: chat.peerUserId?.let { users.get(it)?.displayName }
            ?: chatId.toString()
    }

    private fun extensionOf(fileName: String?, mime: String): String =
        fileName?.substringAfterLast('.', "")?.takeIf { it.isNotEmpty() && it.length <= MAX_EXTENSION && it.all(Char::isLetterOrDigit) }
            ?: when {
                mime == "image/jpeg" -> "jpg"
                mime.startsWith("image/") -> mime.substringAfter('/').substringBefore('+')
                mime.startsWith("video/") -> "mp4"
                mime.startsWith("audio/") -> "m4a"
                else -> "bin"
            }

    private companion object {
        const val TAG = "ChatExporter"
        const val PAGE = 500
        const val SQL_VARIABLES = 900
        const val MAX_TITLE_IN_NAME = 60
        const val MAX_EXTENSION = 5
        val JSON = Json { prettyPrint = true }
    }
}

/** Formats rows as Markdown, HTML and the portable JSON transcript. Pure (no I/O beyond the given writer). */
internal class Renderer(
    private val title: String,
    private val exportedAt: Instant,
    private val zone: ZoneId,
    private val names: Map<String, String>,
) {
    private val day = DateTimeFormatter.ofPattern("yyyy-MM-dd (EEEE)")
    private val time = DateTimeFormatter.ofPattern("HH:mm")
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm xxx")

    fun markdown(rows: List<MessageWithRelations>, out: Writer, mediaNames: Map<String, String>) {
        out.write("# ${md(title)}\n\n")
        out.write("_Exported from Aether on ${stamp.format(exportedAt.atZone(zone))} · ${rows.size} messages_\n")
        var currentDay: String? = null
        rows.forEach { row ->
            val at = row.message.timestamp.atZone(zone)
            val d = day.format(at)
            if (d != currentDay) {
                out.write("\n## $d\n\n")
                currentDay = d
            }
            row.replyTo?.let { reply ->
                val quoted = MessageText.of(reply.type, reply.body)?.lineSequence()?.firstOrNull().orEmpty().take(QUOTE)
                out.write("> ${md(quoted)}\n")
            }
            out.write("**${time.format(at)} · ${md(sender(row))}:** ${markdownBody(row, mediaNames)}\n\n")
        }
    }

    fun html(rows: List<MessageWithRelations>, out: Writer, mediaNames: Map<String, String>) {
        out.write("<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\">")
        out.write("<title>${h(title)}</title><style>$CSS</style></head><body>\n")
        val exported = h(stamp.format(exportedAt.atZone(zone)))
        out.write("<h1>${h(title)}</h1><p class=\"meta\">Exported from Aether on $exported · ${rows.size} messages</p>\n")
        var currentDay: String? = null
        rows.forEach { row ->
            val at = row.message.timestamp.atZone(zone)
            val d = day.format(at)
            if (d != currentDay) {
                out.write("<h2>${h(d)}</h2>\n")
                currentDay = d
            }
            val cls = if (row.message.isOutgoing) "msg out" else "msg"
            out.write("<div class=\"$cls\"><div class=\"who\">${h(sender(row))} <span>${time.format(at)}</span></div>")
            row.replyTo?.let { reply ->
                val quoted = MessageText.of(reply.type, reply.body)?.lineSequence()?.firstOrNull().orEmpty().take(QUOTE)
                out.write("<blockquote>${h(quoted)}</blockquote>")
            }
            out.write("<div class=\"body\">${htmlBody(row, mediaNames)}</div></div>\n")
        }
        out.write("</body></html>\n")
    }

    fun portable(chatId: Ulid, rows: List<MessageWithRelations>, mediaNames: Map<String, String>) = PortableChat(
        chatId = chatId.toString(),
        title = title,
        exportedAt = exportedAt.toString(),
        messages = rows.map { row ->
            val m = row.message
            val hidden = m.isRevoked || m.isViewOnce
            PortableMessage(
                id = m.id.toString(),
                timestamp = m.timestamp.toString(),
                sender = m.senderUserId,
                senderName = sender(row),
                outgoing = m.isOutgoing,
                type = m.type.name,
                text = if (hidden || m.type == MessageType.CALENDAR_EVENT) null else m.body,
                replyTo = m.replyToMessageId?.toString(),
                threadRoot = m.threadRootId?.toString(),
                media = if (hidden) emptyList() else row.attachments.mapNotNull { mediaNames[it.id.toString()] },
                latitude = row.location?.latitude.takeUnless { hidden },
                longitude = row.location?.longitude.takeUnless { hidden },
                vcard = row.contactCards.firstOrNull()?.vcard.takeUnless { hidden },
                ics = m.body.takeIf { !hidden && m.type == MessageType.CALENDAR_EVENT },
                pollQuestion = row.poll?.poll?.question.takeUnless { hidden },
                pollOptions = if (hidden) emptyList() else row.poll?.orderedOptions?.map { it.text }.orEmpty(),
                deleted = m.isRevoked,
            )
        },
    )

    private fun sender(row: MessageWithRelations): String =
        if (row.message.isOutgoing) "You" else row.message.senderUserId?.let { names[it] ?: row.sender?.displayName ?: it } ?: "Aether"

    private fun markdownBody(row: MessageWithRelations, media: Map<String, String>): String {
        val m = row.message
        return when {
            m.isRevoked -> "_This message was deleted_"
            m.isViewOnce -> "_View-once message (not exported)_"
            else -> parts(row).joinToString("  \n") { part ->
                when (part) {
                    is Part.Text -> md(part.text)
                    is Part.Media -> media[part.id]?.let { "📎 [${md(part.label)}](${it.replace(" ", "%20")})" } ?: "📎 ${md(part.label)}"
                    is Part.Line -> part.prefix + " " + md(part.text) + (part.link?.let { " ($it)" } ?: "")
                }
            }
        }
    }

    private fun htmlBody(row: MessageWithRelations, media: Map<String, String>): String {
        val m = row.message
        return when {
            m.isRevoked -> "<em>This message was deleted</em>"
            m.isViewOnce -> "<em>View-once message (not exported)</em>"
            else -> parts(row).joinToString("<br>") { part ->
                when (part) {
                    is Part.Text -> h(part.text).replace("\n", "<br>")
                    is Part.Media -> media[part.id]?.let { path ->
                        if (part.image) {
                            "<img src=\"${h(path)}\" alt=\"${h(part.label)}\">"
                        } else {
                            "📎 <a href=\"${h(path)}\">${h(part.label)}</a>"
                        }
                    } ?: "📎 ${h(part.label)}"
                    is Part.Line -> part.prefix + " " + (part.link?.let { "<a href=\"${h(it)}\">${h(part.text)}</a>" } ?: h(part.text))
                }
            }
        }
    }

    private sealed interface Part {
        data class Text(val text: String) : Part
        data class Media(val id: String, val label: String, val image: Boolean) : Part
        data class Line(val prefix: String, val text: String, val link: String? = null) : Part
    }

    private fun parts(row: MessageWithRelations): List<Part> = buildList {
        val m = row.message
        row.attachments.sortedBy { it.position }.forEach { a ->
            val image = a.kind == AttachmentKind.IMAGE || a.kind == AttachmentKind.GIF
            add(Part.Media(a.id.toString(), a.fileName ?: kindLabel(a.kind), image))
        }
        row.location?.let { loc ->
            val label = loc.label ?: String.format(java.util.Locale.ROOT, "%.5f, %.5f", loc.latitude, loc.longitude)
            val link = "https://www.openstreetmap.org/?mlat=${loc.latitude}&mlon=${loc.longitude}"
            add(Part.Line(if (loc.isLive) "📍 Live location:" else "📍", label, link))
        }
        row.contactCards.forEach { card ->
            val phones = VCard.phoneNumbers(card.vcard).joinToString(", ")
            add(Part.Line("👤", if (phones.isEmpty()) card.displayName else "${card.displayName} ($phones)"))
        }
        row.poll?.let { poll -> add(Part.Line("📊", poll.poll.question + " — " + poll.orderedOptions.joinToString(" / ") { it.text })) }
        when (m.type) {
            MessageType.CALENDAR_EVENT -> m.body?.let(Ics::parse)?.let { e ->
                val whenText = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(e.start.atZone(zone))
                add(Part.Line("📅", listOfNotNull(e.title, whenText, e.location).joinToString(" · ")))
            }
            MessageType.POLL, MessageType.CHECKLIST -> if (row.poll == null) m.body?.let { add(Part.Line("☑️", it)) }
            else -> m.body?.takeIf { it.isNotBlank() }?.let { add(Part.Text(it)) }
        }
    }

    private fun kindLabel(kind: AttachmentKind): String = kind.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }

    /** Escapes Markdown control characters so exported text renders literally. */
    private fun md(text: String): String = text.replace(Regex("([\\\\`*_{}\\[\\]()#+!|<>])"), "\\\\$1")

    private fun h(text: String): String =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    private companion object {
        const val QUOTE = 120
        const val CSS = "body{font-family:system-ui,sans-serif;max-width:760px;margin:24px auto;padding:0 16px;color:#1b1f24}" +
            "h2{font-size:14px;color:#6b7280;margin-top:28px}.meta{color:#6b7280;font-size:13px}" +
            ".msg{background:#f3f5f7;border-radius:14px;padding:8px 12px;margin:6px 0;max-width:85%}" +
            ".out{background:#dcf2e6;margin-left:auto}.who{font-size:12px;font-weight:600;color:#0e7a55}" +
            ".who span{font-weight:400;color:#6b7280}blockquote{margin:4px 0;padding-left:8px;border-left:3px solid #9ca3af;" +
            "color:#4b5563}img{max-width:100%;border-radius:8px}"
    }
}
