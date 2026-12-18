package com.aether.core.webrtc.captions

import com.aether.core.common.time.FakeClock
import com.aether.core.common.toHex
import com.aether.core.webrtc.engine.CallAudioTaps
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CaptionsTest {
    private fun pcm(frames: Int, channels: Int, value: (Int) -> Int): ByteArray {
        val out = ByteArray(frames * channels * 2)
        for (f in 0 until frames) {
            for (c in 0 until channels) {
                val v = value(f)
                val i = (f * channels + c) * 2
                out[i] = v.toByte()
                out[i + 1] = (v shr 8).toByte()
            }
        }
        return out
    }

    @Test
    fun `playout audio is downmixed and resampled to 16 kHz`() {
        val down = PcmDownsampler()
        var total = 0
        repeat(10) { total += down.convert(48_000, 2, pcm(480, 2) { 1000 }).size }
        assertTrue(total in 1598..1602, "10 x 10 ms at 48 kHz -> ~1600 samples, got $total")
        val same = PcmDownsampler().convert(16_000, 1, pcm(160, 1) { -1234 })
        assertEquals(160, same.size)
        assertEquals(-1234, same[0].toInt())
    }

    @Test
    fun `transcript shows partial, commits finals, wraps and expires`() {
        val t = CaptionTranscript()
        t.onSegment(CaptionSegment("hello the", final = false), 0)
        assertEquals(listOf("hello the"), t.lines(0))
        t.onSegment(CaptionSegment("hello there how are you doing today my old friend", final = true), 100)
        val lines = t.lines(100)
        assertEquals(2, lines.size)
        assertTrue(lines.all { it.length <= CaptionTranscript.MAX_CHARS })
        assertEquals("hello there how are you doing today my old friend", lines.joinToString(" "))
        t.onSegment(CaptionSegment("fine", final = false), 200)
        assertEquals("fine", t.lines(200).last())
        t.onSegment(CaptionSegment("", final = true), 300)
        assertTrue(t.lines(10_000).isEmpty(), "committed lines fade after silence")
    }

    @Test
    fun `vosk json fields are extracted`() {
        assertEquals("good morning", VoskJson.field("{\n  \"partial\" : \"good morning\"\n}", "partial"))
        assertEquals("say \"hi\"", VoskJson.field("{\"text\" : \"say \\\"hi\\\"\"}", "text"))
        assertEquals("é", VoskJson.field("{\"text\":\"\\u00e9\"}", "text"))
        assertNull(VoskJson.field("{\"text\" : \"\"}", "text"))
        assertNull(VoskJson.field(null, "text"))
    }

    private fun zip(entries: Map<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    @Test
    fun `model install verifies the checksum and extracts safely`() {
        val root = Files.createTempDirectory("vosk").toFile()
        val archive = zip(mapOf("vosk-small/am/final.mdl" to "model", "vosk-small/conf/model.conf" to "conf"))
        val store = VoskModelStore(root) { archive.inputStream() }
        val spec = VoskModelSpec("en", "vosk-small", "https://models.example/vosk-small.zip", sha(archive), archive.size.toLong())
        var progress = 0f
        val dir = store.install(spec) { progress = it }
        assertEquals(1f, progress)
        assertTrue(store.isInstalled(spec))
        assertEquals("model", File(dir, "am/final.mdl").readText())

        val bad = spec.copy(name = "tampered", sha256Hex = sha(byteArrayOf(1)))
        assertThrows(IOException::class.java) { store.install(bad) }
        assertFalse(store.isInstalled(bad))

        val evil = zip(mapOf("../../escape.txt" to "x"))
        val evilStore = VoskModelStore(root) { evil.inputStream() }
        val evilSpec = VoskModelSpec("en", "evil", "https://e", sha(evil), evil.size.toLong())
        assertThrows(IOException::class.java) { evilStore.install(evilSpec) }
        assertFalse(File(root.parentFile, "escape.txt").exists())
        root.deleteRecursively()
    }

    private class FakeEngine(override val kind: CaptionEngineKind = CaptionEngineKind.VOSK) : CaptionEngine {
        override val segments = MutableSharedFlow<CaptionSegment>(extraBufferCapacity = 8)
        var fed = 0
        var stopped = false
        override suspend fun start() = true
        override fun feed(pcm: ShortArray, length: Int) {
            fed += length
        }
        override fun stop() {
            stopped = true
        }
    }

    @Test
    fun `controller taps playout audio and publishes caption lines`() = runTest {
        val taps = CallAudioTaps()
        val engine = FakeEngine()
        val clock = FakeClock(startMillis = 0)
        val controller = LiveCaptionController(
            taps,
            clock,
            StandardTestDispatcher(testScheduler),
            VoskModelStore(Files.createTempDirectory("vosk").toFile()),
        ) { CaptionEngineSelector { engine } }
        controller.enable()
        runCurrent()
        assertEquals(CaptionStatus.RUNNING, controller.state.value.status)
        assertTrue(taps.hasListeners)
        taps.onPlayback(48_000, 1, pcm(480, 1) { 0 })
        runCurrent()
        assertTrue(engine.fed in 159..161)
        engine.segments.emit(CaptionSegment("see you soon", final = true))
        runCurrent()
        assertEquals(listOf("see you soon"), controller.state.value.lines)
        clock.advanceBy(7_000)
        advanceTimeBy(1_001)
        assertTrue(controller.state.value.lines.isEmpty())
        controller.disable()
        runCurrent()
        assertFalse(taps.hasListeners)
        assertTrue(engine.stopped)
        assertEquals(CaptionStatus.OFF, controller.state.value.status)
    }

    @Test
    fun `an unsupported system language stops the audio tap and offers the offline model`() = runTest {
        val taps = CallAudioTaps()
        val engine = FakeEngine(CaptionEngineKind.PLATFORM_ON_DEVICE)
        val controller = LiveCaptionController(
            taps,
            FakeClock(),
            StandardTestDispatcher(testScheduler),
            VoskModelStore(Files.createTempDirectory("vosk").toFile()),
        ) { CaptionEngineSelector { engine } }
        controller.voskModel = VoskModelSpec("fa", "model", "https://example.org/model", "00", 1)
        controller.enable()
        runCurrent()
        controller.platformUnavailable()
        runCurrent()
        assertFalse(taps.hasListeners)
        assertTrue(engine.stopped)
        assertEquals(CaptionStatus.NEEDS_MODEL, controller.state.value.status)
        controller.disable()
        controller.platformUnavailable()
        runCurrent()
        assertEquals(CaptionStatus.OFF, controller.state.value.status)
    }

    @Test
    fun `without an engine the controller asks for a model download`() = runTest {
        val controller = LiveCaptionController(
            CallAudioTaps(),
            FakeClock(),
            StandardTestDispatcher(testScheduler),
            VoskModelStore(Files.createTempDirectory("vosk").toFile()),
        ) { CaptionEngineSelector { null } }
        controller.enable()
        runCurrent()
        assertEquals(CaptionStatus.UNAVAILABLE, controller.state.value.status)
        controller.voskModel = VoskModelSpec("en", "m", "https://m", "00", 1)
        controller.enable()
        runCurrent()
        assertEquals(CaptionStatus.NEEDS_MODEL, controller.state.value.status)
    }
}
