package com.aether.core.crypto.keystore

import com.aether.core.common.dispatchers.AetherDispatchers
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Named, encrypted-at-rest blob storage for crypto state (identity, prekeys, sessions, sender keys).
 * Writes are atomic: a reader sees either the previous or the new blob, never a torn one.
 */
interface SecureBlobStore {
    suspend fun read(name: String): ByteArray?

    suspend fun write(name: String, data: ByteArray)

    suspend fun delete(name: String)

    suspend fun list(prefix: String): List<String>
}

/** Volatile store for tests and for state that must never touch disk. */
class InMemorySecureBlobStore : SecureBlobStore {
    private val map = ConcurrentHashMap<String, ByteArray>()

    override suspend fun read(name: String): ByteArray? = map[name]?.copyOf()

    override suspend fun write(name: String, data: ByteArray) {
        map[name] = data.copyOf()
    }

    override suspend fun delete(name: String) {
        map.remove(name)
    }

    override suspend fun list(prefix: String): List<String> = map.keys.filter { it.startsWith(prefix) }.sorted()

    /** Raw stored bytes (for leakage tests). */
    fun snapshot(): Map<String, ByteArray> = map.mapValues { it.value.copyOf() }
}

/**
 * File-backed store where every blob is sealed with a [KeyWrapper] (the Keystore master key in
 * production). The file name is used as associated data, so moving/swapping files is detected.
 * Atomicity: write to `name.tmp`, fsync, then rename over the target.
 */
class EncryptedFileBlobStore(
    private val directory: File,
    private val wrapper: KeyWrapper,
    private val dispatchers: AetherDispatchers,
) : SecureBlobStore {
    private val mutex = Mutex()

    override suspend fun read(name: String): ByteArray? = withContext(dispatchers.io) {
        val file = fileFor(name)
        if (!file.exists()) return@withContext null
        wrapper.unwrap(file.readBytes(), aad(name))
    }

    override suspend fun write(name: String, data: ByteArray) = withContext(dispatchers.io) {
        val sealed = wrapper.wrap(data, aad(name))
        mutex.withLock {
            if (!directory.exists() && !directory.mkdirs()) throw IOException("cannot create store directory")
            val target = fileFor(name)
            val tmp = File(directory, "$name$TMP_SUFFIX")
            FileOutputStream(tmp).use { out ->
                out.write(sealed)
                out.flush()
                out.fd.sync()
            }
            if (!tmp.renameTo(target)) {
                tmp.delete()
                throw IOException("atomic rename failed")
            }
        }
    }

    override suspend fun delete(name: String) = withContext(dispatchers.io) {
        mutex.withLock {
            val file = fileFor(name)
            if (file.exists() && !file.delete()) throw IOException("cannot delete blob")
        }
    }

    override suspend fun list(prefix: String): List<String> = withContext(dispatchers.io) {
        directory.listFiles().orEmpty()
            .map { it.name }
            .filter { it.startsWith(prefix) && !it.endsWith(TMP_SUFFIX) }
            .sorted()
    }

    private fun fileFor(name: String): File {
        require(NAME_PATTERN.matches(name)) { "invalid blob name" }
        return File(directory, name)
    }

    private fun aad(name: String): ByteArray = "aether.blob.v1:$name".toByteArray(Charsets.UTF_8)

    private companion object {
        val NAME_PATTERN = Regex("[A-Za-z0-9._-]{1,200}")
        const val TMP_SUFFIX = ".tmp"
    }
}
