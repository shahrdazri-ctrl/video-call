package com.aether.feature.chat.data

import com.aether.core.common.id.Ulid

/** Starts uploads of attachments created by a send (backed by `MediaUploadScheduler`; faked in tests). */
fun interface MediaUploads {
    fun enqueue(attachmentIds: List<Ulid>)
}
