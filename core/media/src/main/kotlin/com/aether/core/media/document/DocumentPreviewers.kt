package com.aether.core.media.document

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import kotlin.math.roundToInt
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Renders PDF pages on demand with the platform [PdfRenderer] (one page open at a time, serialized by a mutex since
 * the renderer is not thread-safe), off the main thread, onto white for transparent PDFs.
 */
class PdfPageRenderer(file: File, private val dispatchers: AetherDispatchers) : Closeable {
    private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try {
        PdfRenderer(fd)
    } catch (e: SecurityException) {
        fd.close()
        throw IOException("password-protected PDF", e)
    } catch (e: IOException) {
        fd.close()
        throw e
    }
    private val mutex = Mutex()

    val pageCount: Int get() = renderer.pageCount

    /** Page [index] at [widthPx] wide (aspect preserved). */
    suspend fun render(index: Int, widthPx: Int): Bitmap = withContext(dispatchers.io) {
        mutex.withLock {
            renderer.openPage(index).use { page ->
                val height = (widthPx.toFloat() * page.height / page.width).roundToInt().coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(widthPx, height, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap
            }
        }
    }

    override fun close() {
        renderer.close()
        fd.close()
    }
}

/** Loaded text for the inline previewer. */
@Immutable
data class TextPreview(val lines: ImmutableList<String>, val truncated: Boolean, val isBinary: Boolean, val charset: String)

object TextPreviewLoader {
    const val MAX_BYTES = 512 * 1024
    private const val SNIFF_BYTES = 8 * 1024
    private const val CONTROL_RATIO = 0.3
    private const val TAB = 9
    private const val LF = 10
    private const val CR = 13
    private const val SPACE = 32
    private const val MAX_UTF8_TAIL = 3
    private const val TAG = "TextPreview"

    /** Reads at most [MAX_BYTES]; UTF-8 when valid, else Windows-1252; flags binary content. */
    fun load(file: File): TextPreview {
        val bytes = file.inputStream().use { it.readNBytesCompat(MAX_BYTES) }
        val truncated = file.length() > bytes.size
        if (looksBinary(bytes)) return TextPreview(emptyList<String>().toImmutableList(), truncated, isBinary = true, charset = "")
        val (text, charset) = decode(bytes, truncated)
        return TextPreview(text.lines().toImmutableList(), truncated, isBinary = false, charset = charset)
    }

    fun looksBinary(bytes: ByteArray): Boolean {
        val n = minOf(bytes.size, SNIFF_BYTES)
        if (n == 0) return false
        var control = 0
        for (i in 0 until n) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return true
            if (b < SPACE && b != TAB && b != LF && b != CR) control++
        }
        return control > n * CONTROL_RATIO
    }

    private fun decode(bytes: ByteArray, truncated: Boolean): Pair<String, String> {
        // A truncated read may cut a multi-byte sequence: drop up to 3 trailing bytes before strict decoding.
        val maxTrim = if (truncated) MAX_UTF8_TAIL else 0
        for (trim in 0..maxTrim) {
            strictUtf8(bytes, bytes.size - trim)?.let { return it.removePrefix("\uFEFF") to "UTF-8" }
        }
        return String(bytes, charset("windows-1252")) to "windows-1252"
    }

    private fun strictUtf8(bytes: ByteArray, length: Int): String? {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes, 0, length)).toString()
        } catch (e: CharacterCodingException) {
            SafeLogger.d(TAG) { "not UTF-8 at length $length (${e.javaClass.simpleName})" }
            null
        }
    }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(SNIFF_BYTES)
        while (out.size() < max) {
            val n = read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}

/** Colours for [CodeHighlighter] (from the theme, so dark/light both read well). */
@Immutable
data class CodePalette(val keyword: ComposeColor, val string: ComposeColor, val comment: ComposeColor, val number: ComposeColor)

/**
 * Lightweight single-line syntax highlighter for the code previewer: keywords, string/char literals, line comments
 * (`//`, `#`, `--`) and numbers. Language-agnostic on purpose (covers the C/JVM/script families).
 */
object CodeHighlighter {
    private val KEYWORDS = setOf(
        "abstract", "as", "async", "await", "break", "case", "catch", "class", "const", "continue", "data", "def", "default",
        "do", "else", "enum", "export", "extends", "false", "final", "finally", "fn", "for", "fun", "func", "function", "if",
        "impl", "import", "in", "interface", "is", "let", "match", "mut", "new", "nil", "null", "object", "override",
        "package", "private", "protected", "pub", "public", "return", "self", "static", "struct", "super", "switch", "this",
        "throw", "true", "try", "type", "val", "var", "void", "when", "where", "while", "yield", "None", "True", "False",
    )

    fun highlight(line: String, palette: CodePalette, lineComments: List<String>): AnnotatedString = buildAnnotatedString {
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                lineComments.any { line.startsWith(it, i) } -> {
                    withStyle(SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic)) { append(line.substring(i)) }
                    i = line.length
                }
                c == '"' || c == '\'' || c == '`' -> {
                    val end = stringEnd(line, i)
                    withStyle(SpanStyle(color = palette.string)) { append(line.substring(i, end)) }
                    i = end
                }
                c.isDigit() -> {
                    var end = i
                    while (end < line.length && (line[end].isLetterOrDigit() || line[end] == '.' || line[end] == '_')) end++
                    withStyle(SpanStyle(color = palette.number)) { append(line.substring(i, end)) }
                    i = end
                }
                c.isLetter() || c == '_' -> {
                    var end = i
                    while (end < line.length && (line[end].isLetterOrDigit() || line[end] == '_')) end++
                    val word = line.substring(i, end)
                    if (word in KEYWORDS) {
                        withStyle(SpanStyle(color = palette.keyword, fontWeight = FontWeight.SemiBold)) { append(word) }
                    } else {
                        append(word)
                    }
                    i = end
                }
                else -> {
                    append(c)
                    i++
                }
            }
        }
    }

    private fun stringEnd(line: String, start: Int): Int {
        val quote = line[start]
        var i = start + 1
        while (i < line.length) {
            when (line[i]) {
                '\\' -> i += 2
                quote -> return i + 1
                else -> i++
            }
        }
        return line.length
    }

    private val HASH = setOf("py", "rb", "sh", "bash", "zsh", "yaml", "yml", "toml", "pl", "r", "ini", "cfg")
    private val DASH = setOf("sql", "lua")
    private val NONE = setOf("json", "xml", "html", "css", "csv")

    /** Line-comment markers for a file, by extension. */
    fun lineCommentsFor(fileName: String): List<String> = when (fileName.substringAfterLast('.', "").lowercase()) {
        in HASH -> listOf("#")
        in DASH -> listOf("--")
        in NONE -> emptyList()
        else -> listOf("//")
    }
}
