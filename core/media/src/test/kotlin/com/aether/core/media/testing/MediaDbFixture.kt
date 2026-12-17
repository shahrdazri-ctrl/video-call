package com.aether.core.media.testing

import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.aether.core.common.id.Ulid
import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.FakeClock
import com.aether.core.database.AetherDatabase
import com.aether.core.database.AetherDatabaseBuilder
import com.aether.core.database.entity.AttachmentEntity
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.model.AttachmentKind
import com.aether.core.database.model.ChatType
import com.aether.core.database.model.MessageStatus
import com.aether.core.database.model.MessageType
import com.aether.core.database.model.TransferState
import java.io.File
import java.time.Instant

/** In-memory Room database (framework SQLite on the JVM) with chat/message/attachment builders. */
class MediaDbFixture(val clock: FakeClock = FakeClock()) {
    val db: AetherDatabase = AetherDatabaseBuilder.build(
        ApplicationProvider.getApplicationContext(),
        FrameworkSQLiteOpenHelperFactory(),
        name = null,
        clock = clock,
    ) { allowMainThreadQueries() }
    private val ids = UlidGenerator(clock)

    private fun now() = Instant.ofEpochMilli(clock.nowMillis())

    suspend fun newOutgoingAttachment(file: File, kind: AttachmentKind = AttachmentKind.DOCUMENT): Ulid {
        val chat = ChatEntity(id = ids.next(), type = ChatType.GROUP, createdAt = now(), updatedAt = now())
        db.chatDao().insert(chat)
        val message = MessageEntity(
            id = ids.next(), chatId = chat.id, isOutgoing = true, type = MessageType.TEXT,
            status = MessageStatus.QUEUED, timestamp = now(),
        )
        db.messageDao().insert(message)
        val id = ids.next()
        db.attachmentDao().upsert(
            AttachmentEntity(
                id = id, messageId = message.id, kind = kind, mimeType = "application/octet-stream", sizeBytes = file.length(),
                localPath = file.absolutePath, transferState = TransferState.PENDING_UPLOAD, createdAt = now(), updatedAt = now(),
            ),
        )
        return id
    }

    fun close() = db.close()
}
