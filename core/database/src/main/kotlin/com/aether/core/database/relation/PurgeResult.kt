package com.aether.core.database.relation

import com.aether.core.database.entity.AttachmentEntity

/**
 * Outcome of a destructive message operation (revoke, view-once close, disappearing sweep, delete-for-me).
 * The database rows are gone when this is returned; [localFiles] are the decrypted/cached media files the caller
 * must now securely delete from disk (the database layer never touches files).
 */
data class PurgeResult(val deletedMessages: Int, val localFiles: List<String>) {
    companion object {
        val EMPTY = PurgeResult(0, emptyList())

        fun of(deletedMessages: Int, attachments: List<AttachmentEntity>) = PurgeResult(
            deletedMessages = deletedMessages,
            localFiles = attachments.flatMap { listOfNotNull(it.localPath, it.microPreviewPath) }.distinct(),
        )
    }
}
