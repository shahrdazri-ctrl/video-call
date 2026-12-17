package com.aether.core.media.transfer.upload

import com.aether.core.common.id.Ulid
import com.aether.core.media.storage.MediaWorkspace
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persists the tus upload URL of each unfinished upload. Kept outside the attachments table on purpose: `remote_id`
 * is only written once every chunk is acknowledged, so SHA-256 dedup (`findUploadedBySha256`) can never pick up a
 * half-uploaded object. Writes are atomic (temp file + rename).
 */
@Singleton
class UploadSessionStore @Inject constructor(private val workspace: MediaWorkspace) {
    fun get(attachmentId: Ulid): String? = file(attachmentId).takeIf { it.exists() }?.readText()?.trim()?.ifEmpty { null }

    fun put(attachmentId: Ulid, uploadUrl: String) {
        val target = file(attachmentId)
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(uploadUrl)
        if (!tmp.renameTo(target)) {
            target.writeText(uploadUrl)
            tmp.delete()
        }
    }

    fun clear(attachmentId: Ulid) {
        file(attachmentId).delete()
    }

    private fun file(attachmentId: Ulid) = File(workspace.uploadSessionsDir, attachmentId.toString())
}
