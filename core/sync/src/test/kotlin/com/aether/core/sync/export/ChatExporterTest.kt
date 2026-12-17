package com.aether.core.sync.export

import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.FakeClock
import com.aether.core.database.entity.AttachmentEntity
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.entity.MessageLocationEntity
import com.aether.core.database.entity.UserEntity
import com.aether.core.database.model.AttachmentKind
import com.aether.core.database.model.ChatType
import com.aether.core.database.model.MessageStatus
import com.aether.core.database.model.MessageType
import com.aether.core.database.model.TransferState
import com.aether.core.database.relation.MessageBundle
import com.aether.core.sync.share.CalendarEvent
import com.aether.core.sync.share.Ics
import com.aether.core.sync.testing.inMemoryDatabase
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Phase 118 — chat export as Markdown, HTML and a portable ZIP. */
@RunWith(RobolectricTestRunner::class)
class ChatExporterTest {
    private val clock = FakeClock(Instant.parse("2026-12-17T10:00:00Z").toEpochMilli())
    private val db = inMemoryDatabase(clock)
    private val ulids = UlidGenerator(clock)
    private val chat = ulids.next()
    private val exporter = ChatExporter(
        db.chatDao(),
        db.messageDao(),
        db.userDao(),
        { RuntimeEnvironment.getApplication().contentResolver },
        clock,
        SingleAetherDispatchers(Dispatchers.Unconfined),
    )
    private val options = { format: ExportFormat, media: Boolean -> ExportOptions(format, media, ZoneOffset.UTC) }
    private val dir: File = Files.createTempDirectory("export").toFile()
    private val photo = File(dir, "IMG_1.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    private val secret = File(dir, "once.jpg").apply { writeBytes(byteArrayOf(9, 9)) }
    private val textId: Ulid = ulids.next()
    private val photoId: Ulid = ulids.next()

    private fun message(type: MessageType, body: String?, at: String, outgoing: Boolean = false) = MessageEntity(
        id = ulids.next(),
        chatId = chat,
        senderUserId = if (outgoing) "me" else "ana",
        isOutgoing = outgoing,
        type = type,
        body = body,
        status = if (outgoing) MessageStatus.SENT else MessageStatus.RECEIVED,
        timestamp = Instant.parse(at),
    )

    private fun attachment(messageId: Ulid, file: File) = AttachmentEntity(
        id = ulids.next(),
        messageId = messageId,
        kind = AttachmentKind.IMAGE,
        mimeType = "image/jpeg",
        fileName = file.name,
        sizeBytes = file.length(),
        localPath = file.absolutePath,
        transferState = TransferState.DOWNLOADED,
        createdAt = Instant.ofEpochMilli(clock.nowMillis()),
        updatedAt = Instant.ofEpochMilli(clock.nowMillis()),
    )

    private suspend fun seed() {
        val now = Instant.ofEpochMilli(clock.nowMillis())
        db.userDao().upsert(UserEntity(id = "ana", displayName = "Ana *Silva*", createdAt = now, updatedAt = now))
        db.chatDao().insert(
            ChatEntity(id = chat, type = ChatType.GROUP, title = "Book club", createdAt = now, updatedAt = now),
        )
        val dao = db.messageDao()
        val text = message(MessageType.TEXT, "Hello <script>alert(1)</script> & *bold*", "2026-12-16T09:00:00Z").copy(id = textId)
        dao.insertBundle(MessageBundle(text))
        val reply = message(MessageType.TEXT, "Reply line", "2026-12-16T09:05:00Z", outgoing = true)
        dao.insertBundle(MessageBundle(reply.copy(replyToMessageId = text.id)))
        val pic = message(MessageType.IMAGE, "Cover", "2026-12-17T08:00:00Z").copy(id = photoId)
        dao.insertBundle(MessageBundle(pic, attachments = listOf(attachment(pic.id, photo))))
        val once = message(MessageType.IMAGE, null, "2026-12-17T08:01:00Z").copy(isViewOnce = true)
        dao.insertBundle(MessageBundle(once, attachments = listOf(attachment(once.id, secret))))
        dao.insertBundle(MessageBundle(message(MessageType.TEXT, "gone", "2026-12-17T08:02:00Z").copy(isRevoked = true)))
        val loc = message(MessageType.LOCATION, null, "2026-12-17T08:03:00Z")
        val place = MessageLocationEntity(loc.id, 38.7, -9.1, label = "Café", updatedAt = now)
        dao.insertBundle(MessageBundle(loc, location = place))
        val event = CalendarEvent(
            uid = "e@aether",
            title = "Meetup",
            start = Instant.parse("2026-12-20T18:00:00Z"),
            end = Instant.parse("2026-12-20T20:00:00Z"),
        )
        dao.insertBundle(MessageBundle(message(MessageType.CALENDAR_EVENT, Ics.build(event, now), "2026-12-17T08:04:00Z")))
    }

    private fun export(format: ExportFormat, media: Boolean = false): Pair<ExportResult, ByteArray> = runBlocking {
        val out = ByteArrayOutputStream()
        exporter.export(chat, options(format, media), out) to out.toByteArray()
    }

    @Test
    fun `markdown is grouped by day, escaped and hides view-once and deleted content`() = runBlocking<Unit> {
        seed()
        val (result, bytes) = export(ExportFormat.MARKDOWN)
        val md = bytes.decodeToString()
        assertEquals(7, result.messages)
        assertTrue(md.startsWith("# Book club\n"))
        assertTrue(md.contains("## 2026-12-16 (Wednesday)"))
        assertTrue(md.contains("**09:00 · Ana \\*Silva\\*:** Hello \\<script\\>alert\\(1\\)\\</script\\> & \\*bold\\*"))
        assertTrue(md.contains("> Hello \\<script\\>alert\\(1\\)\\</script\\> & \\*bold\\*\n**09:05 · You:** Reply line"))
        assertTrue(md.contains("_View-once message (not exported)_"))
        assertTrue(md.contains("_This message was deleted_"))
        assertFalse(md.contains("gone"))
        assertTrue(md.contains("📍 Café (https://www.openstreetmap.org/?mlat=38.7&mlon=-9.1)"))
        assertTrue(md.contains("📅 Meetup · 2026-12-20 18:00"))
        assertFalse(md.contains("BEGIN:VCALENDAR"))
    }

    @Test
    fun `html escapes message text`() = runBlocking<Unit> {
        seed()
        val html = export(ExportFormat.HTML).second.decodeToString()
        assertTrue(html.contains("Hello &lt;script&gt;alert(1)&lt;/script&gt; &amp; *bold*"))
        assertFalse(html.contains("<script>"))
    }

    @Test
    fun `zip carries transcripts, portable json and media except view-once`() = runBlocking<Unit> {
        seed()
        val (result, bytes) = export(ExportFormat.ZIP, media = true)
        assertEquals(1, result.mediaFiles)
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entries[it.name] = zip.readBytes() }
        }
        val mediaName = "media/$photoId-0.jpg"
        assertEquals(setOf(mediaName, "chat.md", "chat.html", "chat.json"), entries.keys)
        assertTrue(entries.getValue(mediaName).contentEquals(byteArrayOf(1, 2, 3, 4)))
        assertTrue(entries.getValue("chat.html").decodeToString().contains("<img src=\"$mediaName\""))
        val portable = Json.decodeFromString(PortableChat.serializer(), entries.getValue("chat.json").decodeToString())
        assertEquals(7, portable.messages.size)
        assertEquals(listOf(mediaName), portable.messages.single { it.id == photoId.toString() }.media)
        assertTrue(portable.messages.single { it.type == "CALENDAR_EVENT" }.ics!!.contains("SUMMARY:Meetup"))
        assertTrue(portable.messages.single { it.deleted }.text == null)
        assertEquals(textId.toString(), portable.messages[1].replyTo)
    }

    @Test
    fun `suggested names are file-system safe`() = runBlocking<Unit> {
        val now = Instant.ofEpochMilli(clock.nowMillis())
        db.chatDao().insert(
            ChatEntity(id = chat, type = ChatType.GROUP, title = "Trip: A/B?", createdAt = now, updatedAt = now),
        )
        val name = exporter.suggestedName(chat, ExportFormat.ZIP)
        assertTrue(name.startsWith("Aether chat - Trip_ A_B_ - "))
        assertTrue(name.endsWith(".zip"))
    }
}
