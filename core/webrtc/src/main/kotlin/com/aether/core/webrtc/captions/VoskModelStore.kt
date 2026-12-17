package com.aether.core.webrtc.captions

import com.aether.core.common.ConstantTime
import com.aether.core.common.log.SafeLogger
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * A downloadable Vosk model. [sha256Hex] pins the archive (the catalogue comes from Aether's remote config); nothing
 * unverified is ever extracted.
 */
data class VoskModelSpec(val language: String, val name: String, val url: String, val sha256Hex: String, val sizeBytes: Long)

/**
 * On-demand model installation for the Vosk fallback (Phase 157): download → SHA-256 verify → zip-slip-safe
 * extraction into `<root>/<name>` (atomic rename). Blocking I/O: call from the IO dispatcher.
 */
class VoskModelStore(
    private val root: File,
    private val fetch: (url: String) -> InputStream = ::httpGet,
) {
    fun modelDir(spec: VoskModelSpec): File = File(root, spec.name)

    fun isInstalled(spec: VoskModelSpec): Boolean = File(modelDir(spec), READY_MARKER).isFile

    /** Installs [spec]; [onProgress] receives 0–1. Returns the model directory. */
    fun install(spec: VoskModelSpec, onProgress: (Float) -> Unit = {}): File {
        if (isInstalled(spec)) return modelDir(spec)
        root.mkdirs()
        val archive = File(root, "${spec.name}.zip.part")
        val digest = MessageDigest.getInstance("SHA-256")
        fetch(spec.url).use { input ->
            archive.outputStream().use { out ->
                val buffer = ByteArray(BUFFER)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                    total += n
                    if (total > spec.sizeBytes * SIZE_SLACK) throw IOException("model download larger than declared")
                    if (spec.sizeBytes > 0) onProgress((total.toFloat() / spec.sizeBytes).coerceAtMost(1f))
                }
            }
        }
        val actual = digest.digest()
        val expected = spec.sha256Hex.chunked(2).map { it.toInt(HEX).toByte() }.toByteArray()
        if (!ConstantTime.equals(actual, expected)) {
            archive.delete()
            throw IOException("model checksum mismatch")
        }
        val staging = File(root, "${spec.name}.staging").also { it.deleteRecursively() }
        try {
            unzip(archive, staging)
        } finally {
            archive.delete()
        }
        // Archives usually contain one top-level folder; use it as the model root.
        val content = staging.listFiles()?.singleOrNull()?.takeIf { it.isDirectory } ?: staging
        val target = modelDir(spec).also { it.deleteRecursively() }
        if (!content.renameTo(target)) throw IOException("could not move model into place")
        staging.deleteRecursively()
        File(target, READY_MARKER).writeText(spec.sha256Hex)
        SafeLogger.i(TAG) { "installed caption model ${spec.name}" }
        return target
    }

    fun remove(spec: VoskModelSpec) {
        modelDir(spec).deleteRecursively()
    }

    private fun unzip(archive: File, into: File) {
        val base = into.canonicalFile
        base.mkdirs()
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val out = File(base, entry.name).canonicalFile
                if (!out.path.startsWith(base.path + File.separator)) throw IOException("zip entry escapes target")
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zip.copyTo(it) }
                }
            }
        }
    }

    companion object {
        private const val TAG = "VoskModels"
        private const val READY_MARKER = ".aether-ready"
        private const val BUFFER = 64 * 1024
        private const val SIZE_SLACK = 2
        private const val HEX = 16
        private const val TIMEOUT_MS = 30_000

        private fun httpGet(url: String): InputStream {
            require(url.startsWith("https://")) { "model URL must be https" }
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
            return connection.inputStream
        }
    }
}
