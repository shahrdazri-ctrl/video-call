package com.aether.core.crypto.testing

import com.aether.core.crypto.backup.BackupRestoreSink
import com.aether.core.crypto.backup.MediaManifestEntry
import com.aether.core.crypto.backup.RestoreInfo
import java.io.ByteArrayOutputStream

/** Restore sink double that stages data like a DB importer and records the lifecycle. */
class RecordingRestoreSink : BackupRestoreSink {
    val staged = linkedMapOf<String, ByteArrayOutputStream>()
    val committed = mutableMapOf<String, ByteArray>()
    var info: RestoreInfo? = null
    var media: List<MediaManifestEntry> = emptyList()
    var writes = 0
    var aborted = false
    var didCommit = false

    override suspend fun begin(info: RestoreInfo) {
        this.info = info
    }

    override suspend fun writeChunk(stream: String, data: ByteArray) {
        writes++
        staged.getOrPut(stream) { ByteArrayOutputStream() }.write(data)
    }

    override suspend fun endStream(stream: String, totalLength: Long) = Unit

    override suspend fun restoreMedia(entries: List<MediaManifestEntry>) {
        media = entries
    }

    override suspend fun commit() {
        didCommit = true
        staged.forEach { (k, v) -> committed[k] = v.toByteArray() }
    }

    override suspend fun abort() {
        aborted = true
        staged.clear()
    }
}
