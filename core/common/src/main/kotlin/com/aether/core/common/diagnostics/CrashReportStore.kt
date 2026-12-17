package com.aether.core.common.diagnostics

import java.io.File
import java.io.IOException

/** A stored report together with the exact JSON text on disk (shown to and shared by the user verbatim). */
data class StoredCrashReport(val report: CrashReport, val json: String)

/**
 * Phase 193 — local-first, opt-in crash report storage in an app-private, non-backed-up directory. Nothing is
 * written unless the user opted in; opting out deletes every stored report. All methods do blocking file I/O:
 * call them from an I/O dispatcher, except from the crash handler, where the process is about to die anyway.
 */
class CrashReportStore(directoryProvider: () -> File, private val maxReports: Int = DEFAULT_MAX_REPORTS) {
    constructor(directory: File, maxReports: Int = DEFAULT_MAX_REPORTS) : this({ directory }, maxReports)

    /** Resolved on first use, so constructing the store (e.g. during app start-up) touches no disk. */
    private val directory: File by lazy(directoryProvider)

    private val optInMarker get() = File(directory, OPT_IN_MARKER)

    fun isOptedIn(): Boolean = optInMarker.isFile

    @Synchronized
    fun setOptedIn(enabled: Boolean) {
        if (enabled) {
            directory.mkdirs()
            optInMarker.writeText(OPT_IN_MARKER)
        } else {
            clear()
            optInMarker.delete()
        }
    }

    /** Persists [report] atomically if the user opted in; returns false when it was not stored. */
    @Synchronized
    fun save(report: CrashReport): Boolean {
        if (!isOptedIn()) return false
        val target = File(directory, "${fileStem(report.id)}$SUFFIX")
        val temp = File(directory, "${target.name}.tmp")
        return try {
            temp.writeText(CrashReportJson.encode(report))
            if (!temp.renameTo(target)) throw IOException("rename failed")
            prune()
            true
        } catch (_: IOException) {
            temp.delete()
            false
        }
    }

    /** Newest first. Unreadable or foreign files are skipped. */
    @Synchronized
    fun list(): List<StoredCrashReport> = reportFiles()
        .mapNotNull { file -> runCatching { file.readText().let { StoredCrashReport(CrashReportJson.decode(it), it) } }.getOrNull() }
        .sortedWith(compareByDescending<StoredCrashReport> { it.report.occurredAtEpochMinute }.thenByDescending { it.report.id })

    @Synchronized
    fun delete(id: String): Boolean = File(directory, "${fileStem(id)}$SUFFIX").delete()

    @Synchronized
    fun clear() {
        reportFiles().forEach(File::delete)
    }

    private fun reportFiles(): List<File> = directory.listFiles { f -> f.isFile && f.name.endsWith(SUFFIX) }?.toList().orEmpty()

    private fun prune() {
        val files = reportFiles().sortedByDescending(File::lastModified)
        files.drop(maxReports).forEach(File::delete)
    }

    private fun fileStem(id: String): String {
        require(id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' }) { "invalid report id" }
        return id
    }

    companion object {
        /** Sub-directory of `Context.noBackupFilesDir` shared by the crash handler and the diagnostics screen. */
        const val DIRECTORY_NAME = "crash-reports"
        const val DEFAULT_MAX_REPORTS = 10
        private const val OPT_IN_MARKER = "opted-in"
        private const val SUFFIX = ".json"
    }
}
